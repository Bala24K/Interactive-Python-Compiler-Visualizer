package com.compiler;

import com.compiler.TAC.*;
import com.compiler.TargetCode.*;
import com.compiler.TargetCode.Operand.*;

import java.util.*;

/**
 * CodeGenerator: optimized TAC.Program → TargetCode.Program
 *
 * Target: x86-64 Linux, System V AMD64 ABI, AT&T (GAS) syntax.
 *
 * Strategy:
 * - Register allocation is done by RegisterAllocator via Chaitin-style
 * graph coloring: liveness analysis (see DataFlowAnalysis) builds an
 * interference graph over all variables/temps, which is then colored
 * against the pool { rbx, r12, r13, r14, r15 } using simplify → spill
 * → select. Two variables share a register only if they are never
 * simultaneously live.
 * - Variables/temps the coloring couldn't fit into a register are
 * spilled to a fixed slot in the stack frame ([rbp - offset]).
 * - The stack frame is established with a standard prologue/epilogue.
 * - print() is lowered to a call to printf via the C runtime.
 * - Range-based for loops expand to a counter + compare + jump sequence.
 * - Booleans are represented as 0 (False) / 1 (True) integers.
 * - String literals go into .data and are referenced by label.
 *
 * Frame layout (grows downward):
 * [rbp] = saved rbp
 * [rbp - 8] = first variable / temp slot
 * [rbp - 16] = second …
 * …
 */
public class CodeGenerator {

    // ── Result ────────────────────────────────────────────────────────────────

    public static class CodeGenResult {
        public final TargetCode.Program assembly;
        public final List<String> allocationLog; // what went where
        public final RegisterAllocator.AllocationResult regAlloc; // interference graph + coloring

        public CodeGenResult(TargetCode.Program asm, List<String> log, RegisterAllocator.AllocationResult regAlloc) {
            this.assembly = asm;
            this.allocationLog = List.copyOf(log);
            this.regAlloc = regAlloc;
        }
    }

    // ── Register pool (callee-saved, safe across calls) ───────────────────────

    private static final Reg[] COLOR_POOL = {
            Reg.RBX, Reg.R12, Reg.R13, Reg.R14, Reg.R15
    };

    // ── Internal state ────────────────────────────────────────────────────────

    private final TAC.Program tacProgram;
    private final List<Instr> tac;
    private final TargetCode.Program prog = new TargetCode.Program();
    private final List<String> log = new ArrayList<>();
    private RegisterAllocator.AllocationResult regAllocResult;

    /** name → stack offset (negative from rbp) */
    private final Map<String, Integer> stackSlot = new LinkedHashMap<>();
    /** name → register (live allocation) */
    private final Map<String, Reg> regAlloc = new LinkedHashMap<>();
    /** registers currently in use */
    private final Set<Reg> usedRegs = new LinkedHashSet<>();

    private int nextSlot = 0; // next stack offset multiplier
    private int strLblCount = 0; // for .data string labels
    private int frameSize = 0; // computed at end of first pass

    // ── Entry point ───────────────────────────────────────────────────────────

    public static CodeGenResult generate(TAC.Program optimizedTac) {
        return new CodeGenerator(optimizedTac).run();
    }

    private CodeGenerator(TAC.Program p) {
        this.tacProgram = p;
        this.tac = new ArrayList<>(p.instructions());
    }

    // ── Main generation flow ──────────────────────────────────────────────────

    private CodeGenResult run() {
        // Pass 0: count distinct variables/temps to size the frame
        collectNames();

        // Prologue
        emitPrologue();

        // Pass 1: translate each TAC instruction
        for (Instr ins : tac)
            translateInstr(ins);

        // Epilogue
        emitEpilogue();

        // Back-patch frame size in prologue
        patchFrameSize();

        return new CodeGenResult(prog, log, regAllocResult);
    }

    // ── Pass 0: name collection & pre-allocation ──────────────────────────────

    private void collectNames() {
        List<String> colorNames = new ArrayList<>();
        for (Reg r : COLOR_POOL)
            colorNames.add(r.name());

        // Liveness → interference graph → graph coloring (see RegisterAllocator).
        regAllocResult = RegisterAllocator.allocate(tacProgram, colorNames);

        for (Map.Entry<String, String> e : regAllocResult.registerOf.entrySet()) {
            Reg r = Reg.valueOf(e.getValue());
            regAlloc.put(e.getKey(), r);
            usedRegs.add(r);
            log.add("Alloc: " + e.getKey() + " → " + r.asm());
        }
        for (String name : regAllocResult.spilled) {
            nextSlot++;
            stackSlot.put(name, nextSlot * 8);
            log.add("Spill: " + name + " → [rbp-" + (nextSlot * 8) + "]");
        }
        frameSize = nextSlot * 8;
        // Align to 16 bytes (ABI requirement)
        if (frameSize % 16 != 0)
            frameSize += 8;
    }

    // ── Prologue / Epilogue ───────────────────────────────────────────────────

    private void emitPrologue() {
        prog.emit(label("main"));
        prog.emit(comment("=== prologue ==="));
        prog.emit(instr1("pushq", reg(Reg.RBP)));
        prog.emit(instr("movq", reg(Reg.RSP), reg(Reg.RBP)));
        // Frame size placeholder — patched after all names collected
        prog.emit(instr("subq", imm(0), reg(Reg.RSP), "frame placeholder"));
        // Save callee-saved registers we use
        for (Reg r : usedRegs) {
            prog.emit(instr1("pushq", reg(r), "save " + r.asm()));
        }
    }

    private void emitEpilogue() {
        prog.emit(comment("=== epilogue ==="));
        // Restore callee-saved in reverse
        List<Reg> saved = new ArrayList<>(usedRegs);
        Collections.reverse(saved);
        for (Reg r : saved)
            prog.emit(instr1("popq", reg(r)));
        // Return 0
        prog.emit(instr("xorl", reg(Reg.EAX), reg(Reg.EAX), "return 0"));
        prog.emit(instr0("leave"));
        prog.emit(instr0("retq"));
    }

    /** Back-patch the 'subq $0, %rsp' with the real frame size. */
    private void patchFrameSize() {
        for (int i = 0; i < prog.textSection.size(); i++) {
            AsmLine l = prog.textSection.get(i);
            if (l instanceof AsmLine.Instr ins
                    && "subq".equals(ins.mnemonic())
                    && ins.comment() != null
                    && ins.comment().contains("frame placeholder")) {
                prog.textSection.set(i,
                        instr("subq", imm(frameSize), reg(Reg.RSP), "frame=" + frameSize));
                break;
            }
        }
    }

    // ── TAC → assembly translation ────────────────────────────────────────────

    private void translateInstr(Instr ins) {
        switch (ins.op) {
            case COMMENT -> prog.emit(comment(ins.arg1));
            case NOP -> prog.emit(instr0("nop"));
            case LABEL -> prog.emit(label(ins.arg1));
            case GOTO -> prog.emit(instr1("jmp", lbl(ins.arg1)));

            case LOAD_IMM -> translateLoadImm(ins);
            case COPY -> translateCopy(ins);

            case ADD -> translateBinaryArith("addq", ins);
            case SUB -> translateBinaryArith("subq", ins);
            case MUL -> translateMul(ins);
            case DIV -> translateDiv(ins, false);
            case MOD -> translateDiv(ins, true);

            case EQ -> translateCmp("sete", ins);
            case NEQ -> translateCmp("setne", ins);
            case LT -> translateCmp("setl", ins);
            case LE -> translateCmp("setle", ins);
            case GT -> translateCmp("setg", ins);
            case GE -> translateCmp("setge", ins);

            case IF_FALSE_GOTO -> translateCondJump("je", ins);
            case IF_TRUE_GOTO -> translateCondJump("jne", ins);

            case PARAM -> translateParam(ins);
            case PRINT -> translatePrint(ins);

            case RANGE_INIT -> translateRangeInit(ins);
            case ITER_HAS_NEXT -> translateIterHasNext(ins);
            case ITER_NEXT -> translateIterNext(ins);

            case ARRAY_LOAD -> translateArrayLoad(ins);
            case ARRAY_STORE -> translateArrayStore(ins);

            default -> prog.emit(comment("TODO: " + ins.op + " " + ins));
        }
    }

    // ─── LOAD_IMM ──────────────────────────────────────────────────────────────

    private void translateLoadImm(Instr ins) {
        String val = ins.arg1;
        Operand dst = locationOf(ins.dest);
        // Strings go into .data
        if (val.startsWith("\"") || val.startsWith("'")) {
            String lbl = newStrLabel();
            String escaped = val.replace("\\n", "\\n").replace("\"", "\\\"");
            if (!escaped.startsWith("\""))
                escaped = "\"" + escaped + "\"";
            prog.addData(lbl, escaped);
            // lea lbl(%rip), dst
            prog.emit(instr("leaq", lbl(lbl + "(%rip)"), dst, val));
            return;
        }
        long imm = parseLong(val);
        prog.emit(instr("movq", imm(imm), dst, ins.dest + " = " + val));
    }

    // ─── COPY ──────────────────────────────────────────────────────────────────

    private void translateCopy(Instr ins) {
        Operand src = locationOf(ins.arg1);
        Operand dst = locationOf(ins.dest);
        if (src instanceof Mem && dst instanceof Mem) {
            // mem → mem needs a scratch: use %rax
            prog.emit(instr("movq", src, reg(Reg.RAX), "mem→mem via rax"));
            prog.emit(instr("movq", reg(Reg.RAX), dst));
        } else {
            prog.emit(instr("movq", src, dst, ins.dest + " = " + ins.arg1));
        }
    }

    // ─── ADD / SUB ─────────────────────────────────────────────────────────────

    private void translateBinaryArith(String mnem, Instr ins) {
        // dest = arg1 OP arg2
        // Strategy: rax = arg1; OP arg2, rax; mov rax, dest
        prog.emit(comment(ins.dest + " = " + ins.arg1 + " " + opSym(ins.op) + " " + ins.arg2));
        prog.emit(instr("movq", locationOf(ins.arg1), reg(Reg.RAX)));
        prog.emit(instr(mnem, locationOf(ins.arg2), reg(Reg.RAX)));
        prog.emit(instr("movq", reg(Reg.RAX), locationOf(ins.dest)));
    }

    // ─── MUL ───────────────────────────────────────────────────────────────────

    private void translateMul(Instr ins) {
        prog.emit(comment(ins.dest + " = " + ins.arg1 + " * " + ins.arg2));
        prog.emit(instr("movq", locationOf(ins.arg1), reg(Reg.RAX)));
        Operand rhs = locationOf(ins.arg2);
        if (rhs instanceof Mem) {
            prog.emit(instr("movq", rhs, reg(Reg.RCX)));
            prog.emit(instr1("imulq", reg(Reg.RCX)));
        } else {
            prog.emit(instr1("imulq", rhs));
        }
        prog.emit(instr("movq", reg(Reg.RAX), locationOf(ins.dest)));
    }

    // ─── DIV / MOD ─────────────────────────────────────────────────────────────

    private void translateDiv(Instr ins, boolean mod) {
        String sym = mod ? "%" : "/";
        prog.emit(comment(ins.dest + " = " + ins.arg1 + " " + sym + " " + ins.arg2));
        prog.emit(instr("movq", locationOf(ins.arg1), reg(Reg.RAX)));
        prog.emit(instr0("cqto")); // sign-extend rax → rdx:rax
        Operand divisor = locationOf(ins.arg2);
        if (divisor instanceof Imm || divisor instanceof LabelOp) {
            prog.emit(instr("movq", divisor, reg(Reg.RCX)));
            prog.emit(instr1("idivq", reg(Reg.RCX)));
        } else {
            prog.emit(instr1("idivq", divisor));
        }
        // quotient in rax, remainder in rdx
        Reg result = mod ? Reg.RDX : Reg.RAX;
        prog.emit(instr("movq", reg(result), locationOf(ins.dest)));
    }

    // ─── Comparisons → boolean (0/1) ───────────────────────────────────────────

    private void translateCmp(String setcc, Instr ins) {
        prog.emit(comment(ins.dest + " = " + ins.arg1 + " " + opSym(ins.op) + " " + ins.arg2));
        prog.emit(instr("movq", locationOf(ins.arg1), reg(Reg.RAX)));
        Operand rhs = locationOf(ins.arg2);
        if (rhs instanceof Mem) {
            prog.emit(instr("movq", rhs, reg(Reg.RCX)));
            prog.emit(instr("cmpq", reg(Reg.RCX), reg(Reg.RAX)));
        } else {
            prog.emit(instr("cmpq", rhs, reg(Reg.RAX)));
        }
        // setCC reads the flags cmpq just set, so nothing may sit between
        // them — movzbq below already zero-extends, so there's no need for
        // a separate zeroing step (and putting one here, before setCC,
        // would clobber the comparison flags and make setCC read garbage).
        prog.emit(instr1(setcc, reg(Reg.AL)));
        prog.emit(instr("movzbq", reg(Reg.AL), reg(Reg.RAX)));
        prog.emit(instr("movq", reg(Reg.RAX), locationOf(ins.dest)));
    }

    // ─── Conditional jumps ──────────────────────────────────────────────────────

    private void translateCondJump(String jcc, Instr ins) {
        // IF_FALSE_GOTO: jump if cond == 0 (je, i.e. zero flag set)
        // IF_TRUE_GOTO: jump if cond != 0 (jne)
        Operand cond = locationOf(ins.arg1);
        prog.emit(instr("movq", cond, reg(Reg.RAX)));
        prog.emit(instr("testq", reg(Reg.RAX), reg(Reg.RAX)));
        prog.emit(instr1(jcc, lbl(ins.arg2)));
    }

    // ─── Params & Print → printf ────────────────────────────────────────────────

    private final Deque<String> paramQueue = new ArrayDeque<>();

    private void translateParam(Instr ins) {
        paramQueue.addLast(ins.arg1);
    }

    /**
     * Lowers a PRINT N instruction.
     * For each argument:
     * - string → pass pointer as-is
     * - integer / bool → format with "%ld "
     * - float → format with "%g "
     * Builds a format string in .data, loads args in the correct SysV
     * argument registers (rdi=fmt, rsi, rdx, rcx, r8, r9, stack for >5).
     */
    private void translatePrint(Instr ins) {
        int count = (int) parseLong(ins.arg1);
        List<String> args = new ArrayList<>();
        for (int i = 0; i < count && !paramQueue.isEmpty(); i++)
            args.add(paramQueue.pollFirst());

        prog.emit(comment("print(" + String.join(", ", args) + ")"));

        // Build a format string
        StringBuilder fmt = new StringBuilder("\"");
        List<String> nonStrArgs = new ArrayList<>();
        for (String a : args) {
            String resolved = a; // variable name
            if (isStringLiteral(a)) {
                fmt.append(unquote(a));
            } else {
                // Represent as numeric — use %ld for now
                fmt.append("%ld");
                nonStrArgs.add(a);
            }
        }
        fmt.append("\\n\"");

        String fmtLabel = newStrLabel();
        prog.addData(fmtLabel, fmt.toString());

        // Argument registers: rdi=fmt, rsi, rdx, rcx, r8, r9 — any further
        // numeric args are passed on the stack per the SysV varargs ABI.
        Reg[] argRegs = { Reg.RSI, Reg.RDX, Reg.RCX, Reg.R8, Reg.R9 };
        int numStackArgs = Math.max(0, nonStrArgs.size() - argRegs.length);
        boolean pad = (numStackArgs % 2) != 0; // keep %rsp 16-byte aligned at the call

        if (numStackArgs > 0) {
            if (pad)
                prog.emit(instr("subq", imm(8), reg(Reg.RSP), "align stack for stack-passed args"));
            // Push stack-passed args in reverse order so the first of them
            // ends up at 0(%rsp) at the point of the call.
            for (int i = nonStrArgs.size() - 1; i >= argRegs.length; i--) {
                prog.emit(instr("movq", locationOf(nonStrArgs.get(i)), reg(Reg.RAX)));
                prog.emit(instr1("pushq", reg(Reg.RAX), "stack arg: " + nonStrArgs.get(i)));
            }
        }
        // Move non-string args into their registers
        for (int i = 0; i < nonStrArgs.size() && i < argRegs.length; i++) {
            prog.emit(instr("movq", locationOf(nonStrArgs.get(i)), reg(argRegs[i])));
        }
        // rdi = format string address
        prog.emit(instr("leaq", lbl(fmtLabel + "(%rip)"), reg(Reg.RDI), "fmt"));
        // Zero %eax (number of vector regs for printf varargs)
        prog.emit(instr("xorl", reg(Reg.EAX), reg(Reg.EAX)));
        prog.emit(instr1("call", lbl("printf"), "printf"));
        if (numStackArgs > 0) {
            int cleanup = numStackArgs * 8 + (pad ? 8 : 0);
            prog.emit(instr("addq", imm(cleanup), reg(Reg.RSP), "pop stack args"));
        }
    }

    // ─── Range / iterator ───────────────────────────────────────────────────────

    /**
     * RANGE_INIT dest, start, stop
     * We model the range as two adjacent stack slots:
     * dest → current counter (init = start)
     * dest_e → end value
     */
    private void translateRangeInit(Instr ins) {
        prog.emit(comment("range init: " + ins.dest + " = [" + ins.arg1 + ".." + ins.arg2 + ")"));
        // Store start into dest slot
        prog.emit(instr("movq", locationOf(ins.arg1), reg(Reg.RAX)));
        prog.emit(instr("movq", reg(Reg.RAX), locationOf(ins.dest)));
        // Store end into dest+"_end" slot (ensure it's allocated)
        String endName = ins.dest + "_end";
        if (!stackSlot.containsKey(endName) && !regAlloc.containsKey(endName)) {
            nextSlot++;
            int off = nextSlot * 8;
            stackSlot.put(endName, off);
            if (off > frameSize) {
                frameSize = off;
                if (frameSize % 16 != 0)
                    frameSize += 8;
            }
        }
        prog.emit(instr("movq", locationOf(ins.arg2), reg(Reg.RCX)));
        prog.emit(instr("movq", reg(Reg.RCX), locationOf(endName)));
    }

    /** ITER_HAS_NEXT dest, iter → dest = (iter < iter_end) ? 1 : 0 */
    private void translateIterHasNext(Instr ins) {
        String endName = ins.arg1 + "_end";
        prog.emit(comment("hasNext(" + ins.arg1 + ")"));
        prog.emit(instr("movq", locationOf(ins.arg1), reg(Reg.RAX)));
        prog.emit(instr("movq", locationOf(endName), reg(Reg.RCX)));
        prog.emit(instr("cmpq", reg(Reg.RCX), reg(Reg.RAX)));
        // (see translateCmp: nothing may sit between cmpq and setCC)
        prog.emit(instr1("setl", reg(Reg.DL)));
        prog.emit(instr("movzbq", reg(Reg.DL), reg(Reg.RDX)));
        prog.emit(instr("movq", reg(Reg.RDX), locationOf(ins.dest)));
    }

    /** ITER_NEXT dest, iter → dest = iter++ */
    private void translateIterNext(Instr ins) {
        prog.emit(comment("next(" + ins.arg1 + ") → " + ins.dest));
        prog.emit(instr("movq", locationOf(ins.arg1), reg(Reg.RAX)));
        prog.emit(instr("movq", reg(Reg.RAX), locationOf(ins.dest)));
        // Increment the iterator
        prog.emit(instr("addq", imm(1), locationOf(ins.arg1), "advance iter"));
    }

    // ─── Array ops ──────────────────────────────────────────────────────────────

    /** ARRAY_LOAD dest, base, index → dest = base[index] */
    private void translateArrayLoad(Instr ins) {
        prog.emit(comment(ins.dest + " = " + ins.arg1 + "[" + ins.arg2 + "]"));
        prog.emit(instr("movq", locationOf(ins.arg1), reg(Reg.RAX))); // base addr
        prog.emit(instr("movq", locationOf(ins.arg2), reg(Reg.RCX))); // index
        // Scaled index: *8 for 64-bit elements
        prog.emit(instr("movq", lbl("(%rax,%rcx,8)"), reg(Reg.RDX)));
        prog.emit(instr("movq", reg(Reg.RDX), locationOf(ins.dest)));
    }

    /** ARRAY_STORE val, base, index → base[index] = val */
    private void translateArrayStore(Instr ins) {
        prog.emit(comment(ins.arg1 + "[" + ins.arg2 + "] = " + ins.dest));
        prog.emit(instr("movq", locationOf(ins.dest), reg(Reg.RAX))); // value
        prog.emit(instr("movq", locationOf(ins.arg1), reg(Reg.RCX))); // base
        prog.emit(instr("movq", locationOf(ins.arg2), reg(Reg.RDX))); // index
        prog.emit(instr("movq", reg(Reg.RAX), lbl("(%rcx,%rdx,8)")));
    }

    // ── Location resolution ────────────────────────────────────────────────────

    /** Return the assembly operand for a TAC name (var, temp, or literal). */
    private Operand locationOf(String name) {
        if (name == null)
            return imm(0);

        // Numeric literal
        if (isNumericLiteral(name))
            return imm(parseLong(name));

        // Boolean
        if ("True".equals(name))
            return imm(1);
        if ("False".equals(name))
            return imm(0);

        // String literal — can't inline; must have been loaded into a temp already
        // Return a placeholder immediate
        if (isStringLiteral(name))
            return imm(0);

        // Register-allocated
        Reg r = regAlloc.get(name);
        if (r != null)
            return reg(r);

        // Stack-spilled
        Integer off = stackSlot.get(name);
        if (off != null)
            return mem(Reg.RBP, -off);

        // Unknown — treat as 0 (shouldn't happen after proper allocation)
        return imm(0);
    }

    // ── Utilities ──────────────────────────────────────────────────────────────

    private boolean isVar(String s) {
        if (s == null)
            return false;
        if (isNumericLiteral(s))
            return false;
        if ("True".equals(s) || "False".equals(s))
            return false;
        if (isStringLiteral(s))
            return false;
        if (s.startsWith("_L"))
            return false; // label
        return true;
    }

    private static boolean isNumericLiteral(String s) {
        try {
            Long.parseLong(s);
            return true;
        } catch (NumberFormatException e) {
        }
        try {
            Double.parseDouble(s);
            return true;
        } catch (NumberFormatException e) {
        }
        return false;
    }

    private static boolean isStringLiteral(String s) {
        return s.startsWith("\"") || s.startsWith("'");
    }

    private static boolean isLabel(String s) {
        return s != null && (s.startsWith("_L") || s.endsWith(":"));
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
        }
        try {
            return (long) Double.parseDouble(s);
        } catch (NumberFormatException e) {
        }
        if ("True".equals(s))
            return 1;
        if ("False".equals(s))
            return 0;
        return 0;
    }

    private String newStrLabel() {
        return ".LC" + strLblCount++;
    }

    private static String unquote(String s) {
        if (s.length() >= 2 && (s.charAt(0) == '"' || s.charAt(0) == '\''))
            return s.substring(1, s.length() - 1);
        return s;
    }

    private static String opSym(TAC.OpKind op) {
        return switch (op) {
            case ADD -> "+";
            case SUB -> "-";
            case MUL -> "*";
            case DIV -> "/";
            case MOD -> "%";
            case EQ -> "==";
            case NEQ -> "!=";
            case LT -> "<";
            case LE -> "<=";
            case GT -> ">";
            case GE -> ">=";
            default -> "?";
        };
    }

    // Convenience operand builders (delegate to TargetCode.Operand factories)
    private static Operand imm(long v) {
        return Operand.imm(v);
    }

    private static Operand reg(Reg r) {
        return Operand.reg(r);
    }

    private static Operand mem(Reg b, int off) {
        return Operand.mem(b, off);
    }

    private static Operand lbl(String l) {
        return Operand.lbl(l);
    }

    // AsmLine factories
    private static AsmLine label(String n) {
        return TargetCode.label(n);
    }

    private static AsmLine comment(String c) {
        return TargetCode.comment(c);
    }

    private static AsmLine instr(String m, Operand s, Operand d) {
        return TargetCode.instr(m, s, d);
    }

    private static AsmLine instr(String m, Operand s, Operand d, String c) {
        return TargetCode.instr(m, s, d, c);
    }

    private static AsmLine instr0(String m) {
        return TargetCode.instr0(m);
    }

    private static AsmLine instr1(String m, Operand o) {
        return TargetCode.instr1(m, o);
    }

    private static AsmLine instr1(String m, Operand o, String c) {
        return TargetCode.instr1c(m, o, c);
    }
}