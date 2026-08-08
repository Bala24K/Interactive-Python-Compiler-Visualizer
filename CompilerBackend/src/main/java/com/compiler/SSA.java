package com.compiler;

import com.compiler.TAC.Instr;
import com.compiler.TAC.OpKind;
import com.compiler.DataFlowAnalysis.BasicBlock;

import java.util.*;

/**
 * SSA — converts the optimized TAC into Static Single Assignment form,
 * purely as an analysis/visualisation layer on top of the existing basic-
 * block CFG (it does not feed back into code generation).
 *
 * Pipeline:
 * Basic Blocks (DataFlowAnalysis)
 * ↓
 * Dominator Tree — computed with the Cooper/Harvey/Kennedy iterative
 * "engineer's algorithm" (simple fixed-point dominance).
 * ↓
 * Dominance Frontiers — the classic frontier computation from idom.
 * ↓
 * Phi-function insertion — Cytron et al.'s worklist algorithm: a
 * variable defined in block B needs a phi at every block in B's
 * (iterated) dominance frontier.
 * ↓
 * Renaming — dominator-tree-order renaming pass with a per-variable
 * version stack, producing x_1, x_2, x_3, ... and filling in each
 * phi's per-predecessor operand as every block is visited.
 *
 * Note: this project's surface language has no arbitrary jumps
 * (no goto/break/continue), only structured if/while/for, so the TAC's
 * control flow is reducible and the blocks (as emitted by TACGenerator,
 * in program textual order) already form a valid reverse-postorder —
 * that assumption is what keeps the dominance computation this simple.
 */
public class SSA {

    // ── Result model ─────────────────────────────────────────────────────────

    public static class PhiNode {
        public final String var;
        public String ssaName;
        /** predecessor block id → SSA name flowing in along that edge */
        public final Map<Integer, String> operands = new LinkedHashMap<>();

        PhiNode(String var) {
            this.var = var;
        }
    }

    public static class SSABlock {
        public final int id;
        public final List<PhiNode> phis = new ArrayList<>();
        public final List<String> instrText = new ArrayList<>(); // SSA-renamed instructions

        SSABlock(int id) {
            this.id = id;
        }
    }

    public static class Result {
        public final List<SSABlock> blocks;
        /** block id → immediate dominator block id (entry → -1) */
        public final Map<Integer, Integer> idom;
        /** block id → dominance-frontier block ids */
        public final Map<Integer, List<Integer>> domFrontier;
        public final List<String> log;

        Result(List<SSABlock> blocks, Map<Integer, Integer> idom,
                Map<Integer, List<Integer>> domFrontier, List<String> log) {
            this.blocks = List.copyOf(blocks);
            this.idom = Collections.unmodifiableMap(idom);
            this.domFrontier = Collections.unmodifiableMap(domFrontier);
            this.log = List.copyOf(log);
        }
    }

    // ── Entry point ───────────────────────────────────────────────────────────

    public static Result build(TAC.Program program, DataFlowAnalysis.Result df) {
        return new SSA(program, df).run();
    }

    // ── Internal state ─────────────────────────────────────────────────────────

    private final List<Instr> instrs;
    private final List<BasicBlock> blocks;
    private final List<String> log = new ArrayList<>();
    private static final int ENTRY = 0;

    private SSA(TAC.Program program, DataFlowAnalysis.Result df) {
        this.instrs = program.instructions();
        this.blocks = df.blocks;
    }

    private Result run() {
        if (blocks.isEmpty()) {
            log.add("Empty program — nothing to convert to SSA.");
            return new Result(List.of(), Map.of(), Map.of(), log);
        }

        int n = blocks.size();
        int[] rpo = new int[n]; // block id → position in reverse-postorder (== id, see class doc)
        for (int i = 0; i < n; i++)
            rpo[i] = i;

        // ── 1. Dominator tree (Cooper/Harvey/Kennedy iterative algorithm) ───
        int[] idomArr = new int[n];
        Arrays.fill(idomArr, -1);
        idomArr[ENTRY] = ENTRY;
        boolean changed = true;
        int passes = 0;
        while (changed) {
            changed = false;
            passes++;
            for (int b = 0; b < n; b++) {
                if (b == ENTRY)
                    continue;
                int newIdom = -1;
                for (int p : blocks.get(b).predecessors) {
                    if (idomArr[p] == -1)
                        continue; // not yet processed
                    if (newIdom == -1) {
                        newIdom = p;
                    } else {
                        newIdom = intersect(newIdom, p, idomArr, rpo);
                    }
                }
                if (newIdom != -1 && idomArr[b] != newIdom) {
                    idomArr[b] = newIdom;
                    changed = true;
                }
            }
        }
        log.add("Computed dominator tree in " + passes + " pass(es).");

        // ── 2. Dominance frontiers ───────────────────────────────────────────
        List<Set<Integer>> df_ = new ArrayList<>();
        for (int i = 0; i < n; i++)
            df_.add(new LinkedHashSet<>());
        for (int b = 0; b < n; b++) {
            List<Integer> preds = blocks.get(b).predecessors;
            if (preds.size() < 2)
                continue;
            for (int p : preds) {
                int runner = p;
                while (runner != idomArr[b]) {
                    df_.get(runner).add(b);
                    runner = idomArr[runner];
                }
            }
        }
        log.add("Computed dominance frontiers.");

        // ── 3. Phi-function placement (Cytron et al. worklist algorithm) ────
        Map<String, Set<Integer>> defsites = new LinkedHashMap<>();
        for (BasicBlock b : blocks)
            for (String v : b.def)
                defsites.computeIfAbsent(v, k -> new LinkedHashSet<>()).add(b.id);

        Map<Integer, Map<String, PhiNode>> phisAt = new HashMap<>();
        for (int i = 0; i < n; i++)
            phisAt.put(i, new LinkedHashMap<>());

        int phiCount = 0;
        for (String v : defsites.keySet()) {
            Deque<Integer> worklist = new ArrayDeque<>(defsites.get(v));
            Set<Integer> everQueued = new HashSet<>(defsites.get(v));
            while (!worklist.isEmpty()) {
                int b = worklist.poll();
                for (int d : df_.get(b)) {
                    if (!phisAt.get(d).containsKey(v)) {
                        phisAt.get(d).put(v, new PhiNode(v));
                        phiCount++;
                        if (everQueued.add(d))
                            worklist.add(d);
                    }
                }
            }
        }
        log.add("Inserted " + phiCount + " phi function(s) across " + n + " block(s).");

        // ── 4. Renaming ───────────────────────────────────────────────────────
        Set<String> allVars = DataFlowAnalysis.collectVariables(reconstructProgramView());
        Map<String, Integer> counter = new HashMap<>();
        Map<String, Deque<String>> stacks = new HashMap<>();
        for (String v : allVars) {
            counter.put(v, 0);
            Deque<String> st = new ArrayDeque<>();
            st.push(v + "_0");
            stacks.put(v, st);
        }

        Map<Integer, List<Integer>> domChildren = new HashMap<>();
        for (int b = 0; b < n; b++) {
            if (b == ENTRY)
                continue;
            domChildren.computeIfAbsent(idomArr[b], k -> new ArrayList<>()).add(b);
        }
        for (List<Integer> kids : domChildren.values())
            Collections.sort(kids);

        SSABlock[] ssaBlocks = new SSABlock[n];
        for (int i = 0; i < n; i++)
            ssaBlocks[i] = new SSABlock(i);

        renameBlock(ENTRY, phisAt, domChildren, stacks, counter, ssaBlocks);
        log.add("Renamed all definitions and uses into SSA form.");

        // ── Package result ────────────────────────────────────────────────────
        Map<Integer, Integer> idomOut = new LinkedHashMap<>();
        for (int i = 0; i < n; i++)
            idomOut.put(i, i == ENTRY ? -1 : idomArr[i]);

        Map<Integer, List<Integer>> dfOut = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            List<Integer> sorted = new ArrayList<>(df_.get(i));
            Collections.sort(sorted);
            dfOut.put(i, sorted);
        }

        for (int i = 0; i < n; i++) {
            for (PhiNode phi : phisAt.get(i).values())
                ssaBlocks[i].phis.add(phi);
        }

        return new Result(Arrays.asList(ssaBlocks), idomOut, dfOut, log);
    }

    /** Standard Cooper/Harvey/Kennedy "intersect" — walk up from both fingers until they meet. */
    private static int intersect(int b1, int b2, int[] idomArr, int[] rpo) {
        int f1 = b1, f2 = b2;
        while (f1 != f2) {
            while (rpo[f1] > rpo[f2])
                f1 = idomArr[f1];
            while (rpo[f2] > rpo[f1])
                f2 = idomArr[f2];
        }
        return f1;
    }

    private void renameBlock(int blockId,
            Map<Integer, Map<String, PhiNode>> phisAt,
            Map<Integer, List<Integer>> domChildren,
            Map<String, Deque<String>> stacks,
            Map<String, Integer> counter,
            SSABlock[] ssaBlocks) {

        Map<String, Integer> pushedHere = new LinkedHashMap<>();

        // Phis defined at the top of this block count as definitions.
        for (PhiNode phi : phisAt.get(blockId).values()) {
            String fresh = freshName(phi.var, stacks, counter);
            phi.ssaName = fresh;
            pushedHere.merge(phi.var, 1, Integer::sum);
        }

        BasicBlock b = blocks.get(blockId);
        for (int i = b.startIndex; i <= b.endIndex; i++) {
            Instr in = instrs.get(i);

            String rd1 = renderOperand(in.arg1, stacks);
            String rd2 = renderOperand(in.arg2, stacks);

            String rDest;
            boolean definesVar = DataFlowAnalysis.defOf(in) != null;
            if (definesVar) {
                rDest = freshName(in.dest, stacks, counter);
                pushedHere.merge(in.dest, 1, Integer::sum);
            } else if (DataFlowAnalysis.isVarName(in.dest)) {
                rDest = renderOperand(in.dest, stacks); // e.g. ARRAY_STORE's value operand
            } else {
                rDest = in.dest;
            }

            ssaBlocks[blockId].instrText.add(renderInstr(in, rDest, rd1, rd2));
        }

        // Fill in this block's contribution to every successor's phi nodes.
        for (int succ : b.successors) {
            for (PhiNode phi : phisAt.get(succ).values()) {
                Deque<String> st = stacks.get(phi.var);
                String current = (st != null && !st.isEmpty()) ? st.peek() : phi.var + "_0";
                phi.operands.put(blockId, current);
            }
        }

        for (int child : domChildren.getOrDefault(blockId, List.of()))
            renameBlock(child, phisAt, domChildren, stacks, counter, ssaBlocks);

        // Pop everything pushed while processing this block.
        for (var e : pushedHere.entrySet())
            for (int i = 0; i < e.getValue(); i++)
                stacks.get(e.getKey()).pop();
    }

    private static String freshName(String var, Map<String, Deque<String>> stacks, Map<String, Integer> counter) {
        int v = counter.merge(var, 1, Integer::sum);
        String name = var + "_" + v;
        stacks.computeIfAbsent(var, k -> new ArrayDeque<>()).push(name);
        return name;
    }

    private static String renderOperand(String name, Map<String, Deque<String>> stacks) {
        if (!DataFlowAnalysis.isVarName(name))
            return name;
        Deque<String> st = stacks.get(name);
        if (st == null || st.isEmpty())
            return name;
        return st.peek();
    }

    private static String renderInstr(Instr in, String rDest, String rd1, String rd2) {
        return switch (in.op) {
            case LABEL -> in.arg1 + ":";
            case GOTO -> "    goto " + in.arg1;
            case IF_TRUE_GOTO -> "    if " + rd1 + " goto " + in.arg2;
            case IF_FALSE_GOTO -> "    ifFalse " + rd1 + " goto " + in.arg2;
            case COPY -> "    " + rDest + " = " + rd1;
            case LOAD_IMM -> "    " + rDest + " = " + in.arg1;
            case ADD -> "    " + rDest + " = " + rd1 + " + " + rd2;
            case SUB -> "    " + rDest + " = " + rd1 + " - " + rd2;
            case MUL -> "    " + rDest + " = " + rd1 + " * " + rd2;
            case DIV -> "    " + rDest + " = " + rd1 + " / " + rd2;
            case MOD -> "    " + rDest + " = " + rd1 + " % " + rd2;
            case EQ -> "    " + rDest + " = " + rd1 + " == " + rd2;
            case NEQ -> "    " + rDest + " = " + rd1 + " != " + rd2;
            case LT -> "    " + rDest + " = " + rd1 + " < " + rd2;
            case LE -> "    " + rDest + " = " + rd1 + " <= " + rd2;
            case GT -> "    " + rDest + " = " + rd1 + " > " + rd2;
            case GE -> "    " + rDest + " = " + rd1 + " >= " + rd2;
            case PARAM -> "    param " + rd1;
            case ARRAY_LOAD -> "    " + rDest + " = " + rd1 + "[" + rd2 + "]";
            case ARRAY_STORE -> "    " + rd1 + "[" + rd2 + "] = " + rDest;
            case RANGE_INIT -> "    " + rDest + " = range(" + rd1 + ", " + rd2 + ")";
            case ITER_HAS_NEXT -> "    " + rDest + " = hasNext(" + rd1 + ")";
            case ITER_NEXT -> "    " + rDest + " = next(" + rd1 + ")";
            case CALL -> "    " + (rDest != null ? rDest + " = " : "") + "call " + in.arg1 + " " + in.arg2;
            default -> in.toString();
        };
    }

    /** Rebuilds a throwaway TAC.Program view so we can reuse collectVariables(). */
    private TAC.Program reconstructProgramView() {
        TAC.Program p = new TAC.Program();
        instrs.forEach(p::add);
        return p;
    }
}
