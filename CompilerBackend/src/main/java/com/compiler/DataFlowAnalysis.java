package com.compiler;

import com.compiler.TAC.Instr;
import com.compiler.TAC.OpKind;

import java.util.*;

/**
 * DataFlowAnalysis: partitions a TAC.Program into basic blocks and performs
 * classic data-flow analyses over the resulting block-level CFG.
 *
 * Pipeline:
 * TAC.Program
 * ↓
 * Basic Blocks (leader algorithm)
 * ↓
 * Use / Def sets (per block, local scan)
 * ↓
 * Liveness Analysis (backward, iterative to a fixed point)
 * Reaching Definitions (forward, iterative to a fixed point)
 *
 * The per-instruction live-out sets computed here are the foundation the
 * register allocator (see RegisterAllocator) uses to build its interference
 * graph — a variable's definition interferes with everything still live
 * immediately after it is written.
 */
public class DataFlowAnalysis {

    // ── Result model (all public fields — mirrors CFG.java's style so it
    // serialises directly to JSON for the API/frontend) ─────────────────────

    public static class BasicBlock {
        public final int id;
        public final int startIndex; // inclusive index into the instruction list
        public final int endIndex; // inclusive index into the instruction list
        public final List<String> instrText; // human-readable listing of this block
        public final List<Integer> successors = new ArrayList<>();
        public final List<Integer> predecessors = new ArrayList<>();

        public final Set<String> use = new LinkedHashSet<>();
        public final Set<String> def = new LinkedHashSet<>();
        public final Set<String> liveIn = new LinkedHashSet<>();
        public final Set<String> liveOut = new LinkedHashSet<>();

        public final List<String> genDefs = new ArrayList<>(); // downward-exposed defs, human-readable
        public final List<String> killDefs = new ArrayList<>();
        public final Set<String> rdIn = new LinkedHashSet<>(); // reaching-definition labels
        public final Set<String> rdOut = new LinkedHashSet<>();

        BasicBlock(int id, int startIndex, int endIndex, List<String> instrText) {
            this.id = id;
            this.startIndex = startIndex;
            this.endIndex = endIndex;
            this.instrText = List.copyOf(instrText);
        }
    }

    public static class Edge {
        public final int from, to;
        public final String label; // "", "true", "false", "goto"

        Edge(int from, int to, String label) {
            this.from = from;
            this.to = to;
            this.label = label;
        }
    }

    public static class Result {
        public final List<BasicBlock> blocks;
        public final List<Edge> edges;
        /** Live-out set immediately after each global instruction index — feeds the register allocator. */
        public final Map<Integer, Set<String>> instrLiveOut;
        public final List<String> log;

        Result(List<BasicBlock> blocks, List<Edge> edges, Map<Integer, Set<String>> instrLiveOut, List<String> log) {
            this.blocks = List.copyOf(blocks);
            this.edges = List.copyOf(edges);
            this.instrLiveOut = Collections.unmodifiableMap(instrLiveOut);
            this.log = List.copyOf(log);
        }
    }

    // ── Entry point ───────────────────────────────────────────────────────────

    public static Result analyze(TAC.Program program) {
        return new DataFlowAnalysis(program).run();
    }

    // ── Internal state ───────────────────────────────────────────────────────

    private final List<Instr> instrs;
    private final List<String> log = new ArrayList<>();

    private DataFlowAnalysis(TAC.Program program) {
        this.instrs = program.instructions();
    }

    private Result run() {
        int n = instrs.size();
        if (n == 0) {
            log.add("Empty program — no basic blocks.");
            return new Result(List.of(), List.of(), Map.of(), log);
        }

        // ── 1. Leaders → basic blocks ───────────────────────────────────────
        Map<String, Integer> labelIndex = new HashMap<>();
        for (int i = 0; i < n; i++) {
            Instr in = instrs.get(i);
            if (in.op == OpKind.LABEL)
                labelIndex.put(in.arg1, i);
        }

        TreeSet<Integer> leaders = new TreeSet<>();
        leaders.add(0);
        for (int i = 0; i < n; i++) {
            Instr in = instrs.get(i);
            if (isBranch(in.op) && i + 1 < n)
                leaders.add(i + 1);
            if (in.op == OpKind.LABEL)
                leaders.add(i);
        }

        List<Integer> leaderList = new ArrayList<>(leaders);
        List<BasicBlock> blocks = new ArrayList<>();
        Map<Integer, Integer> blockOfStart = new HashMap<>();
        for (int k = 0; k < leaderList.size(); k++) {
            int start = leaderList.get(k);
            int end = (k + 1 < leaderList.size()) ? leaderList.get(k + 1) - 1 : n - 1;
            List<String> text = new ArrayList<>();
            for (int i = start; i <= end; i++)
                text.add(instrs.get(i).toString().trim());
            BasicBlock b = new BasicBlock(k, start, end, text);
            blocks.add(b);
            blockOfStart.put(start, k);
        }
        log.add("Partitioned " + n + " instructions into " + blocks.size() + " basic blocks.");

        Map<String, Integer> labelToBlock = new HashMap<>();
        for (var e : labelIndex.entrySet())
            labelToBlock.put(e.getKey(), blockOfStart.get(e.getValue()));

        // ── 2. Edges between blocks ─────────────────────────────────────────
        List<Edge> edges = new ArrayList<>();
        for (BasicBlock b : blocks) {
            Instr last = instrs.get(b.endIndex);
            Integer fallthrough = (b.id + 1 < blocks.size()) ? b.id + 1 : null;

            if (last.op == OpKind.GOTO) {
                Integer target = labelToBlock.get(last.arg1);
                if (target != null)
                    addEdge(blocks, edges, b.id, target, "goto");
            } else if (last.op == OpKind.IF_TRUE_GOTO) {
                Integer target = labelToBlock.get(last.arg2);
                if (target != null)
                    addEdge(blocks, edges, b.id, target, "true");
                if (fallthrough != null)
                    addEdge(blocks, edges, b.id, fallthrough, "false");
            } else if (last.op == OpKind.IF_FALSE_GOTO) {
                Integer target = labelToBlock.get(last.arg2);
                if (target != null)
                    addEdge(blocks, edges, b.id, target, "false");
                if (fallthrough != null)
                    addEdge(blocks, edges, b.id, fallthrough, "true");
            } else if (fallthrough != null) {
                addEdge(blocks, edges, b.id, fallthrough, "");
            }
        }

        // ── 3. Use / Def per block ──────────────────────────────────────────
        for (BasicBlock b : blocks) {
            Set<String> definedSoFar = new HashSet<>();
            for (int i = b.startIndex; i <= b.endIndex; i++) {
                Instr in = instrs.get(i);
                for (String v : usesOf(in))
                    if (!definedSoFar.contains(v))
                        b.use.add(v);
                String d = defOf(in);
                if (d != null) {
                    b.def.add(d);
                    definedSoFar.add(d);
                }
            }
        }

        // ── 4. Liveness — backward, iterative to a fixed point ──────────────
        boolean changed = true;
        int passes = 0;
        while (changed) {
            changed = false;
            passes++;
            for (int i = blocks.size() - 1; i >= 0; i--) {
                BasicBlock b = blocks.get(i);
                Set<String> newOut = new LinkedHashSet<>();
                for (int succ : b.successors)
                    newOut.addAll(blocks.get(succ).liveIn);
                Set<String> newIn = new LinkedHashSet<>(b.use);
                for (String v : newOut)
                    if (!b.def.contains(v))
                        newIn.add(v);
                if (!newOut.equals(b.liveOut) || !newIn.equals(b.liveIn))
                    changed = true;
                b.liveOut.clear();
                b.liveOut.addAll(newOut);
                b.liveIn.clear();
                b.liveIn.addAll(newIn);
            }
        }
        log.add("Liveness analysis reached a fixed point after " + passes + " pass(es).");

        // ── 5. Reaching definitions — forward, iterative to a fixed point ──
        // Every instruction that defines a variable is a "definition" identified
        // by its instruction index.
        Map<String, List<Integer>> defsOfVar = new LinkedHashMap<>();
        Map<Integer, String> defLabel = new HashMap<>();
        for (int i = 0; i < n; i++) {
            String d = defOf(instrs.get(i));
            if (d == null)
                continue;
            defsOfVar.computeIfAbsent(d, k -> new ArrayList<>()).add(i);
            defLabel.put(i, "d" + i + ": " + instrs.get(i).toString().trim());
        }

        Map<Integer, Set<Integer>> gen = new HashMap<>();
        Map<Integer, Set<Integer>> kill = new HashMap<>();
        for (BasicBlock b : blocks) {
            Map<String, Integer> lastDefInBlock = new LinkedHashMap<>();
            for (int i = b.startIndex; i <= b.endIndex; i++) {
                String d = defOf(instrs.get(i));
                if (d != null)
                    lastDefInBlock.put(d, i);
            }
            Set<Integer> genIds = new LinkedHashSet<>(lastDefInBlock.values());
            Set<Integer> killIds = new LinkedHashSet<>();
            for (String var : lastDefInBlock.keySet()) {
                for (int other : defsOfVar.getOrDefault(var, List.of())) {
                    if (!genIds.contains(other))
                        killIds.add(other);
                }
            }
            gen.put(b.id, genIds);
            kill.put(b.id, killIds);

            List<Integer> genSorted = new ArrayList<>(genIds);
            Collections.sort(genSorted);
            for (int id : genSorted)
                b.genDefs.add(defLabel.get(id));
            List<Integer> killSorted = new ArrayList<>(killIds);
            Collections.sort(killSorted);
            for (int id : killSorted)
                b.killDefs.add(defLabel.get(id));
        }

        Map<Integer, Set<Integer>> rdIn = new HashMap<>();
        Map<Integer, Set<Integer>> rdOut = new HashMap<>();
        for (BasicBlock b : blocks) {
            rdIn.put(b.id, new LinkedHashSet<>());
            rdOut.put(b.id, new LinkedHashSet<>());
        }
        changed = true;
        passes = 0;
        while (changed) {
            changed = false;
            passes++;
            for (BasicBlock b : blocks) {
                Set<Integer> newIn = new LinkedHashSet<>();
                for (int pred : b.predecessors)
                    newIn.addAll(rdOut.get(pred));
                Set<Integer> newOut = new LinkedHashSet<>(gen.get(b.id));
                for (Integer d : newIn)
                    if (!kill.get(b.id).contains(d))
                        newOut.add(d);
                if (!newIn.equals(rdIn.get(b.id)) || !newOut.equals(rdOut.get(b.id)))
                    changed = true;
                rdIn.put(b.id, newIn);
                rdOut.put(b.id, newOut);
            }
        }
        log.add("Reaching-definitions analysis reached a fixed point after " + passes + " pass(es).");

        for (BasicBlock b : blocks) {
            for (int id : rdIn.get(b.id))
                b.rdIn.add(defLabel.get(id));
            for (int id : rdOut.get(b.id))
                b.rdOut.add(defLabel.get(id));
        }

        // ── 6. Per-instruction live-out (drives the interference graph) ────
        Map<Integer, Set<String>> instrLiveOut = new HashMap<>();
        for (BasicBlock b : blocks) {
            Set<String> running = new LinkedHashSet<>(b.liveOut);
            for (int i = b.endIndex; i >= b.startIndex; i--) {
                instrLiveOut.put(i, new LinkedHashSet<>(running));
                Instr in = instrs.get(i);
                String d = defOf(in);
                if (d != null)
                    running.remove(d);
                running.addAll(usesOf(in));
            }
        }

        return new Result(blocks, edges, instrLiveOut, log);
    }

    private static void addEdge(List<BasicBlock> blocks, List<Edge> edges, int from, int to, String label) {
        edges.add(new Edge(from, to, label));
        blocks.get(from).successors.add(to);
        blocks.get(to).predecessors.add(from);
    }

    private static boolean isBranch(OpKind op) {
        return op == OpKind.GOTO || op == OpKind.IF_TRUE_GOTO || op == OpKind.IF_FALSE_GOTO;
    }

    // ── Shared use/def classification (also used by RegisterAllocator) ──────

    /** Returns the variable defined by this instruction, or null if none. */
    public static String defOf(Instr in) {
        return switch (in.op) {
            case ADD, SUB, MUL, DIV, MOD, EQ, NEQ, LT, LE, GT, GE,
                    COPY, LOAD_IMM, ARRAY_LOAD, RANGE_INIT, ITER_HAS_NEXT, ITER_NEXT, CALL ->
                isVarName(in.dest) ? in.dest : null;
            default -> null;
        };
    }

    /** Returns the set of variables read (used) by this instruction. */
    public static Set<String> usesOf(Instr in) {
        Set<String> s = new LinkedHashSet<>();
        switch (in.op) {
            case ADD, SUB, MUL, DIV, MOD, EQ, NEQ, LT, LE, GT, GE -> {
                addIfVar(s, in.arg1);
                addIfVar(s, in.arg2);
            }
            case COPY -> addIfVar(s, in.arg1);
            case ARRAY_LOAD -> {
                addIfVar(s, in.arg1);
                addIfVar(s, in.arg2);
            }
            case ARRAY_STORE -> {
                addIfVar(s, in.dest);
                addIfVar(s, in.arg1);
                addIfVar(s, in.arg2);
            }
            case IF_TRUE_GOTO, IF_FALSE_GOTO -> addIfVar(s, in.arg1);
            case PARAM -> addIfVar(s, in.arg1);
            case RANGE_INIT -> {
                addIfVar(s, in.arg1);
                addIfVar(s, in.arg2);
            }
            case ITER_HAS_NEXT -> addIfVar(s, in.arg1);
            case ITER_NEXT -> addIfVar(s, in.arg1);
            default -> {
            }
        }
        return s;
    }

    private static void addIfVar(Set<String> s, String v) {
        if (isVarName(v))
            s.add(v);
    }

    public static boolean isVarName(String s) {
        if (s == null)
            return false;
        if (isNumeric(s))
            return false;
        if ("True".equals(s) || "False".equals(s))
            return false;
        if (s.startsWith("\"") || s.startsWith("'"))
            return false;
        if (s.startsWith("_L"))
            return false;
        return true;
    }

    private static boolean isNumeric(String s) {
        try {
            Long.parseLong(s);
            return true;
        } catch (NumberFormatException ignored) {
        }
        try {
            Double.parseDouble(s);
            return true;
        } catch (NumberFormatException ignored) {
        }
        return false;
    }

    /** All variable/temporary names that appear anywhere (used or defined) in the program. */
    public static Set<String> collectVariables(TAC.Program program) {
        Set<String> names = new LinkedHashSet<>();
        for (Instr in : program.instructions()) {
            String d = defOf(in);
            if (d != null)
                names.add(d);
            names.addAll(usesOf(in));
        }
        return names;
    }
}
