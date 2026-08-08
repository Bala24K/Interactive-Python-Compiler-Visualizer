package com.compiler;

import java.util.ArrayList;
import java.util.List;

import com.compiler.AST.AssignStmtNode;
import com.compiler.AST.BinOpNode;
import com.compiler.AST.ForStmtNode;
import com.compiler.AST.IdentNode;
import com.compiler.AST.ListLitNode;
import com.compiler.AST.LiteralNode;
import com.compiler.AST.PrintStmtNode;
import com.compiler.AST.ProgramNode;
import com.compiler.CFG.CFGEdge;
import com.compiler.CFG.CFGGraph;
import com.compiler.CFG.CFGNode;
import com.compiler.Lexer.LexerError;
import com.compiler.Lexer.Token;
import com.compiler.Parser.FirstFollowComputer;
import com.compiler.Parser.FirstFollowResult;
import com.compiler.Parser.ParserError;
import com.compiler.Parser.ParsingTable;
import com.compiler.SymbolTable.SymbolEntry;

public class Main {

    public static class CompilerResult {
        public List<Token> tokens;
        public List<SymbolEntry> symbolTable;
        public ProgramNode ast;
        public CFGGraph cfg;
        public FirstFollowResult firstFollow;
        public ParsingTable parsingTable;
        public List<LexerError> lexerErrors = new ArrayList<>();
        public List<ParserError> parserErrors = new ArrayList<>();

        // TAC & Optimizer
        public List<String> tac;
        public List<String> tacOptimized;
        public List<String> optimizationLog;
        public int foldedCount;
        public int removedCount;
        public int simplifiedCount;
        public int cseCount;

        // Basic Blocks & Data-Flow Analysis (built over the optimized TAC)
        public DataFlowAnalysis.Result dataFlow;

        // Register Allocation: liveness → interference graph → graph coloring
        public RegisterAllocator.AllocationResult registerAllocation;

        // Target Code (Assembly) & Peephole Optimizer
        public List<String> targetCode;
        public List<String> regAllocLog;
        public List<String> targetCodeOptimized;
        public List<String> targetOptLog;
        public int targetRemovedCount;
        public int targetSimplifiedCount;

        // Machine Code (Hex & Disassembly)
        public List<String> machineCode;
        public int machineByteCount;
        public int machineInstrCount;

        public List<String> machineCodeOptimized;
        public int machineByteCountOptimized;
        public int machineInstrCountOptimized;

        // SSA (built over the optimized TAC's basic-block CFG)
        public SSA.Result ssa;

        // Program Output — actually assembling, linking, and running the
        // optimized assembly with gcc (see ProgramRunner)
        public ProgramRunner.RunResult programOutput;

        public boolean hasErrors() {
            return !lexerErrors.isEmpty() || !parserErrors.isEmpty();
        }

        public boolean isComplete() {
            return cfg != null;
        }
    }

    public static class Pipeline {

        private static final FirstFollowResult FF_RESULT;
        private static final ParsingTable PARSE_TABLE;
        static {
            FF_RESULT = FirstFollowComputer.compute();
            PARSE_TABLE = new ParsingTable(FF_RESULT);
        }

        public static CompilerResult compile(String source) {
            CompilerResult out = new CompilerResult();
            Lexer.Result lr = new Lexer(source).tokenize();
            out.tokens = lr.tokens;
            out.lexerErrors = lr.errors;

            out.firstFollow = FF_RESULT;
            out.parsingTable = PARSE_TABLE;

            Parser.ParserResult pr = new Parser(lr.tokens).parse();
            out.ast = pr.ast;
            out.symbolTable = pr.symbolTable;
            out.parserErrors = pr.errors;

            java.util.Set<String> presentTokens = new java.util.HashSet<>();
            presentTokens.add(Parser.Grammar.EOF);
            for (Token t : lr.tokens) {
                presentTokens.add(t.type.toString());
            }

            java.util.Map<String, java.util.Map<String, Parser.Production>> filteredTable = new java.util.LinkedHashMap<>();
            for (String nt : Parser.Grammar.NON_TERMINALS) {
                filteredTable.put(nt, new java.util.LinkedHashMap<>());
            }

            for (java.util.Map.Entry<String, java.util.Map<String, Parser.Production>> entry : PARSE_TABLE.table
                    .entrySet()) {
                for (java.util.Map.Entry<String, Parser.Production> col : entry.getValue().entrySet()) {
                    if (presentTokens.contains(col.getKey())) {
                        filteredTable.get(entry.getKey()).put(col.getKey(), col.getValue());
                    }
                }
            }

            java.util.Set<String> reachableNT = new java.util.HashSet<>();
            java.util.Queue<String> queue = new java.util.LinkedList<>();
            reachableNT.add(Parser.Grammar.START);
            queue.add(Parser.Grammar.START);

            while (!queue.isEmpty()) {
                String nt = queue.poll();
                for (Parser.Production p : filteredTable.get(nt).values()) {
                    for (String sym : p.rhs) {
                        if (Parser.Grammar.isNonTerminal(sym) && reachableNT.add(sym)) {
                            queue.add(sym);
                        }
                    }
                }
            }

            java.util.Map<String, java.util.Map<String, Parser.Production>> reachableTable = new java.util.LinkedHashMap<>();
            java.util.Map<String, java.util.Set<String>> filteredFirst = new java.util.LinkedHashMap<>();
            java.util.Map<String, java.util.Set<String>> filteredFollow = new java.util.LinkedHashMap<>();

            for (String nt : Parser.Grammar.NON_TERMINALS) {
                if (!reachableNT.contains(nt)) {
                    continue;
                }

                reachableTable.put(nt, filteredTable.get(nt));

                java.util.Set<String> fFirst = new java.util.LinkedHashSet<>();
                for (String t : FF_RESULT.first.getOrDefault(nt, java.util.Collections.emptySet())) {
                    if (presentTokens.contains(t) || t.equals(Parser.Grammar.EPSILON)) {
                        fFirst.add(t);
                    }
                }

                java.util.Set<String> fFollow = new java.util.LinkedHashSet<>();
                for (String t : FF_RESULT.follow.getOrDefault(nt, java.util.Collections.emptySet())) {
                    if (presentTokens.contains(t) || t.equals(Parser.Grammar.EPSILON)) {
                        fFollow.add(t);
                    }
                }

                filteredFirst.put(nt, fFirst);
                filteredFollow.put(nt, fFollow);
            }

            FirstFollowResult filteredFF = new FirstFollowResult(
                    java.util.Collections.unmodifiableMap(filteredFirst),
                    java.util.Collections.unmodifiableMap(filteredFollow));
            out.firstFollow = filteredFF;

            ParsingTable filteredPT = new ParsingTable(FF_RESULT);
            try {
                java.lang.reflect.Field field = ParsingTable.class.getDeclaredField("table");
                field.setAccessible(true);
                field.set(filteredPT, java.util.Collections.unmodifiableMap(reachableTable));
            } catch (Exception e) {
            }

            out.parsingTable = filteredPT;
            out.symbolTable = pr.symbolTable;
            out.parserErrors = pr.errors;

            if (pr.ast != null) {
                out.cfg = CFG.Builder.build(pr.ast);

                if (!out.hasErrors()) {
                    try {
                        // 1. ICG / TAC Generation
                        TAC.Program tacProg = TACGenerator.generate(pr.ast);
                        out.tac = new ArrayList<>();
                        for (TAC.Instr ins : tacProg.instructions()) {
                            out.tac.add(ins.toString());
                        }

                        // 2. TAC Optimizer (constant folding, algebraic simplification,
                        // constant/copy propagation, CSE, dead-code elimination — run
                        // to a fixed point)
                        Optimizer.OptResult optRes = Optimizer.optimize(tacProg);
                        out.tacOptimized = new ArrayList<>();
                        for (TAC.Instr ins : optRes.optimized.instructions()) {
                            out.tacOptimized.add(ins.toString());
                        }
                        out.optimizationLog = optRes.log;
                        out.foldedCount = optRes.foldedCount;
                        out.removedCount = optRes.removedCount;
                        out.simplifiedCount = optRes.simplifiedCount;
                        out.cseCount = optRes.cseCount;

                        // 2b. Basic Blocks + Data-Flow Analysis over the optimized TAC:
                        // use/def sets, liveness analysis, reaching definitions.
                        out.dataFlow = DataFlowAnalysis.analyze(optRes.optimized);

                        // 2c. SSA construction: dominator tree → dominance frontiers →
                        // phi insertion → renaming (see SSA.java).
                        out.ssa = SSA.build(optRes.optimized, out.dataFlow);

                        // 3. Target Code Generation (x86-64 Assembly). Register
                        // allocation inside CodeGenerator now runs liveness →
                        // interference graph → graph coloring (see RegisterAllocator).
                        CodeGenerator.CodeGenResult cgRes = CodeGenerator.generate(optRes.optimized);
                        out.targetCode = cgRes.assembly.textLines();
                        out.regAllocLog = cgRes.allocationLog;
                        out.registerAllocation = cgRes.regAlloc;

                        // 4. Target Peephole Optimizer
                        TargetOptimizer.TargetOptResult toRes = TargetOptimizer.optimize(cgRes.assembly);
                        out.targetCodeOptimized = toRes.optimized.textLines();
                        out.targetOptLog = toRes.log;
                        out.targetRemovedCount = toRes.removedCount;
                        out.targetSimplifiedCount = toRes.simplifiedCount;

                        // 5. Machine Code Encoder (Unoptimized & Resultant/Optimized)
                        MachineCode.EncodedProgram mcRaw = MachineCode.encode(cgRes.assembly);
                        out.machineCode = mcRaw.hexLines();
                        out.machineByteCount = mcRaw.byteCount();
                        out.machineInstrCount = mcRaw.instrCount();

                        MachineCode.EncodedProgram mcOpt = MachineCode.encode(toRes.optimized);
                        out.machineCodeOptimized = mcOpt.hexLines();
                        out.machineByteCountOptimized = mcOpt.byteCount();
                        out.machineInstrCountOptimized = mcOpt.instrCount();

                        // 6. Program Output — actually assemble, link (via gcc), and run
                        // the optimized assembly, time-boxed (see ProgramRunner).
                        out.programOutput = ProgramRunner.run(out.targetCodeOptimized);
                    } catch (Exception e) {
                        System.err.println("Backend compilation pipeline error: " + e.getMessage());
                        e.printStackTrace();
                    }
                }
            }

            return out;
        }
    }

    private static class Display {
        private static final String R = "\u001B[0m", BOLD = "\u001B[1m";
        private static final String CY = "\u001B[36m", YL = "\u001B[33m";
        private static final String GN = "\u001B[32m", RD = "\u001B[31m";
        private static final String BL = "\u001B[34m", DM = "\u001B[2m";

        static void show(CompilerResult r) {
            header("COMPILER OUTPUT");
            if (r.tokens != null)
                tokens(r.tokens);
            if (r.firstFollow != null)
                firstFollow(r.firstFollow);
            if (r.parsingTable != null)
                parsingTable(r.parsingTable);
            if (r.symbolTable != null)
                symbolTable(r.symbolTable);
            if (r.ast != null)
                ast(r.ast);
            if (r.cfg != null)
                cfg(r.cfg);
            if (r.tacOptimized != null)
                optimizer(r);
            if (r.dataFlow != null)
                dataFlow(r.dataFlow);
            if (r.registerAllocation != null)
                registerAllocation(r.registerAllocation);
            if (r.ssa != null)
                ssa(r.ssa);
            if (r.programOutput != null)
                programOutput(r.programOutput);
            errors(r);
        }

        static void ssa(SSA.Result s) {
            section("SSA FORM");
            for (SSA.SSABlock b : s.blocks) {
                System.out.printf("  " + CY + BOLD + "[B%d]" + R + "%n", b.id);
                for (SSA.PhiNode phi : b.phis) {
                    StringBuilder ops = new StringBuilder();
                    phi.operands.forEach((pred, name) -> ops.append("B").append(pred).append(":").append(name).append(" "));
                    System.out.println("      " + YL + phi.ssaName + " = phi(" + ops.toString().trim() + ")" + R);
                }
                for (String line : b.instrText)
                    System.out.println("      " + line);
            }
            System.out.println(DM + "  idom: " + s.idom + R);
            System.out.println(DM + "  domFrontier: " + s.domFrontier + R);
            for (String line : s.log)
                System.out.println("  " + DM + line + R);
        }

        static void programOutput(ProgramRunner.RunResult p) {
            section("PROGRAM OUTPUT");
            if (p.error != null)
                System.out.println("  " + RD + p.error + R);
            if (p.assembled && p.executed) {
                System.out.println("  " + GN + "exit code: " + p.exitCode + "  (" + p.tookMillis + "ms)" + R);
                System.out.println(DM + "  -- stdout --" + R);
                System.out.println(p.stdout);
                if (!p.stderr.isBlank()) {
                    System.out.println(DM + "  -- stderr --" + R);
                    System.out.println(p.stderr);
                }
            }
        }

        static void optimizer(CompilerResult r) {
            section("TAC — BEFORE / AFTER OPTIMIZATION");
            System.out.printf("  folded=%d  simplified=%d  cse=%d  removed=%d%n",
                    r.foldedCount, r.simplifiedCount, r.cseCount, r.removedCount);
            System.out.println(DM + "  -- optimized --" + R);
            for (String line : r.tacOptimized)
                System.out.println("  " + line);
            System.out.println(DM + "  -- optimization log --" + R);
            for (String line : r.optimizationLog)
                System.out.println("  " + YL + line + R);
        }

        static void dataFlow(DataFlowAnalysis.Result df) {
            section("BASIC BLOCKS & DATA-FLOW ANALYSIS");
            for (DataFlowAnalysis.BasicBlock b : df.blocks) {
                System.out.printf("  " + CY + BOLD + "[B%d]" + R + " succ=%s pred=%s%n",
                        b.id, b.successors, b.predecessors);
                for (String line : b.instrText)
                    System.out.println("      " + line);
                System.out.println("      use=" + b.use + "  def=" + b.def);
                System.out.println("      liveIn=" + GN + b.liveIn + R + "  liveOut=" + GN + b.liveOut + R);
                System.out.println("      rdIn=" + b.rdIn + "  rdOut=" + b.rdOut);
            }
            for (String line : df.log)
                System.out.println("  " + DM + line + R);
        }

        static void registerAllocation(RegisterAllocator.AllocationResult ra) {
            section("LIVENESS → INTERFERENCE GRAPH → GRAPH COLORING");
            System.out.println("  Interference graph: " + ra.graph.nodes.size() + " nodes, "
                    + ra.graph.edges.size() + " edges");
            for (RegisterAllocator.InterferenceEdge e : ra.graph.edges)
                System.out.println("    " + e.a + " -- " + e.b);
            System.out.println(DM + "  -- coloring --" + R);
            ra.registerOf.forEach((v, reg) -> System.out.println("    " + GN + v + " → " + reg + R));
            for (String v : ra.spilled)
                System.out.println("    " + RD + v + " → SPILL" + R);
            System.out.println(DM + "  -- allocator log --" + R);
            for (String line : ra.log)
                System.out.println("  " + DM + line + R);
        }

        static void tokens(List<Token> tokens) {
            section("TOKENS");
            String f = "%-5s %-20s %-22s %s%n";
            System.out.printf(BOLD + f + R, "#", "TYPE", "VALUE", "LINE");
            sep(55);
            int i = 1;
            for (Token t : tokens) {
                String c = switch (t.type) {
                    case IDENT -> CY;
                    case INT_LIT, FLOAT_LIT, BOOL_LIT, STRING_LIT -> YL;
                    case FOR, IN, PRINT -> BL;
                    case INDENT, DEDENT, NEWLINE, EOF -> DM;
                    default -> R;
                };
                System.out.printf(c + f + R, i++, t.type, "\"" + t.value + "\"", t.line);
            }
        }

        static void firstFollow(FirstFollowResult ff) {
            section("FIRST SETS");
            ff.first.forEach((nt, s) -> System.out.printf("  FIRST(%-20s) = { %s }%n", nt, String.join(", ", s)));
            section("FOLLOW SETS");
            ff.follow.forEach((nt, s) -> System.out.printf("  FOLLOW(%-20s) = { %s }%n", nt, String.join(", ", s)));
        }

        static void parsingTable(ParsingTable pt) {
            section("LL(1) PARSING TABLE");
            if (pt.hasConflicts()) {
                System.out.println(RD + "  CONFLICTS:" + R);
                pt.conflicts.forEach(c -> System.out.println("  " + RD + c + R));
            }
            pt.table.forEach((nt, row) -> {
                if (row.isEmpty())
                    return;
                System.out.println("  " + CY + BOLD + nt + R);
                System.out.printf("    %-20s | %s%n", "Token", "Production");
                System.out.println(DM + "    ---------------------+----------------------------------" + R);
                row.forEach((term, p) -> {
                    String pStr = p.toString().replace("→", "->").replace("ε", "EPSILON");
                    System.out.printf("    %-20s | %s%n", term, pStr);
                });
                System.out.println();
            });
        }

        static void symbolTable(List<SymbolEntry> entries) {
            section("SYMBOL TABLE");
            String f = "%-20s %-10s %-8s %s%n";
            System.out.printf(BOLD + f + R, "NAME", "TYPE", "SCOPE", "LINE");
            sep(50);
            for (SymbolEntry e : entries)
                System.out.printf(GN + f + R, e.name, e.type, e.scopeLevel, e.declarationLine);
        }

        static void ast(AST.Node node) {
            section("ABSTRACT SYNTAX TREE");
            astNode(node, "", true);
        }

        static void astNode(AST.Node node, String pre, boolean last) {
            String conn = last ? "\\-- " : "+-- ";
            String child = pre + (last ? "    " : "|   ");

            if (node instanceof ProgramNode p) {
                System.out.println(pre + conn + BOLD + "Program" + R);
                for (int i = 0; i < p.statements.size(); i++)
                    astNode(p.statements.get(i), child, i == p.statements.size() - 1);
            } else if (node instanceof AssignStmtNode a) {
                System.out.println(pre + conn + CY + "Assign" + R + "  " + DM + a.ident + " " + a.op + R + " [line "
                        + a.line + "]");
                astNode(a.expr, child, true);
            } else if (node instanceof PrintStmtNode p) {
                System.out.println(pre + conn + CY + "Print" + R + " [line " + p.line + "]");
                for (int i = 0; i < p.args.size(); i++)
                    astNode(p.args.get(i), child, i == p.args.size() - 1);
            } else if (node instanceof ForStmtNode f) {
                System.out.println(
                        pre + conn + BL + "For" + R + "  " + DM + f.loopVar + " in ..." + R + " [line " + f.line + "]");
                astNode(f.iterable, child, false);
                for (int i = 0; i < f.body.size(); i++)
                    astNode(f.body.get(i), child, i == f.body.size() - 1);
            } else if (node instanceof BinOpNode b) {
                System.out.println(pre + conn + YL + "BinOp(" + b.op + ")" + R + " [line " + b.line + "]");
                astNode(b.left, child, false);
                astNode(b.right, child, true);
            } else if (node instanceof IdentNode i) {
                System.out.println(pre + conn + GN + "Ident: " + i.name + R);
            } else if (node instanceof LiteralNode l) {
                System.out.println(pre + conn + YL + "Literal(" + l.varType + "): " + l.rawValue + R);
            } else if (node instanceof ListLitNode l) {
                System.out.println(pre + conn + YL + "ListLit" + R);
                for (int i = 0; i < l.elements.size(); i++)
                    astNode(l.elements.get(i), child, i == l.elements.size() - 1);
            } else {
                System.out.println(pre + conn + node.nodeType);
            }
        }

        static void cfg(CFGGraph g) {
            section("CONTROL FLOW GRAPH");
            System.out.println("  Nodes:");
            for (CFGNode n : g.nodes) {
                String stmts = n.statements.isEmpty() ? "" : "  ::  " + String.join(" | ", n.statements);
                System.out.printf("    [%2d] %-16s%s%n", n.id, n.kind, stmts);
            }
            System.out.println("\n  Edges:");
            for (CFGEdge e : g.edges)
                System.out.printf("    %2d -> %2d%s%n", e.from, e.to, e.label.isEmpty() ? "" : " (" + e.label + ")");
        }

        static void errors(CompilerResult r) {
            if (!r.hasErrors()) {
                System.out.println("\n" + GN + "  [OK] No errors." + R);
                return;
            }
            section("ERRORS");
            r.lexerErrors.forEach(e -> System.out.printf(RD + "  [LEXER    line %3d] %s%n" + R, e.line, e.message));
            r.parserErrors.forEach(e -> System.out.printf(RD + "  [%-8s line %3d] %s%n" + R, e.phase.toUpperCase(),
                    e.line, e.message));
        }

        static void header(String t) {
            System.out.println("\n" + BOLD + "=".repeat(62));
            System.out.printf("  %s%n", t);
            System.out.println("=".repeat(62) + R + "\n");
        }

        static void section(String t) {
            System.out.println("\n" + BOLD + CY + "== " + t + " " + "=".repeat(Math.max(0, 57 - t.length())) + R);
        }

        static void sep(int w) {
            System.out.println(DM + "-".repeat(w) + R);
        }
    }

    public static void main(String[] args) {
        String source;

        String defaultPath = "../test.py";
        if (!java.nio.file.Files.exists(java.nio.file.Path.of(defaultPath))) {
            defaultPath = "test.py";
        }
        String filePath = (args.length > 0) ? args[0] : defaultPath;

        try {
            source = java.nio.file.Files.readString(java.nio.file.Path.of(filePath));
        } catch (java.io.FileNotFoundException | java.nio.file.NoSuchFileException e) {
            System.err.println("Error: File not found — " + filePath);
            System.exit(1);
            return;
        } catch (java.io.IOException e) {
            System.err.println("Error reading file: " + e.getMessage());
            System.exit(1);
            return;
        }

        System.out.println("Source: " + filePath);
        System.out.println("-".repeat(50));
        System.out.println(source);
        System.out.println("-".repeat(50));
        Display.show(Pipeline.compile(source));
    }
}