package com.compiler;

import com.compiler.TAC.Instr;
import com.compiler.TAC.OpKind;

import java.util.*;

/**
 * RegisterAllocator: builds an interference graph from liveness information
 * and colors it with a Chaitin/Briggs-style simplify → spill → select
 * algorithm.
 *
 * Pipeline:
 * Liveness Analysis
 * ↓
 * Interference Graph — an edge (u, v) means u and v are simultaneously
 * live and therefore cannot share a register.
 * ↓
 * Graph Coloring — k colors = k physical registers available.
 * ↓
 * Register Allocation — colored nodes get a register; nodes that cannot
 * be colored are spilled to the stack.
 *
 * Interference rule: for an instruction that defines d, d interferes with
 * every variable live immediately after that instruction, except d itself
 * and — for a plain copy d = s — the copy's own source s (the classic
 * "copies don't interfere with their source" exception, which is what makes
 * copy-coalescing possible in a fuller allocator).
 */
public class RegisterAllocator {

    // ── Result model ─────────────────────────────────────────────────────────

    public static class InterferenceEdge {
        public final String a, b;

        InterferenceEdge(String a, String b) {
            this.a = a;
            this.b = b;
        }
    }

    public static class InterferenceGraph {
        public final List<String> nodes;
        public final List<InterferenceEdge> edges;

        InterferenceGraph(List<String> nodes, List<InterferenceEdge> edges) {
            this.nodes = List.copyOf(nodes);
            this.edges = List.copyOf(edges);
        }
    }

    public static class AllocationResult {
        public final Map<String, String> registerOf; // var → register name, e.g. "RBX"
        public final List<String> spilled; // vars that did not get a color
        public final InterferenceGraph graph;
        public final List<String> log;
        public final DataFlowAnalysis.Result dataFlow;

        AllocationResult(Map<String, String> registerOf, List<String> spilled,
                InterferenceGraph graph, List<String> log, DataFlowAnalysis.Result dataFlow) {
            this.registerOf = Collections.unmodifiableMap(registerOf);
            this.spilled = List.copyOf(spilled);
            this.graph = graph;
            this.log = List.copyOf(log);
            this.dataFlow = dataFlow;
        }
    }

    // ── Entry point ───────────────────────────────────────────────────────────

    public static AllocationResult allocate(TAC.Program program, List<String> colorNames) {
        return new RegisterAllocator(program, colorNames).run();
    }

    // ── Internal state ───────────────────────────────────────────────────────

    private final TAC.Program program;
    private final List<String> colors;
    private final List<String> log = new ArrayList<>();

    private RegisterAllocator(TAC.Program program, List<String> colors) {
        this.program = program;
        this.colors = colors;
    }

    private AllocationResult run() {
        DataFlowAnalysis.Result df = DataFlowAnalysis.analyze(program);
        Set<String> allVars = DataFlowAnalysis.collectVariables(program);

        // ── Build the interference graph from per-instruction liveness ─────
        Map<String, Set<String>> adj = new LinkedHashMap<>();
        for (String v : allVars)
            adj.put(v, new LinkedHashSet<>());

        List<Instr> instrs = program.instructions();
        for (int i = 0; i < instrs.size(); i++) {
            Instr in = instrs.get(i);
            String d = DataFlowAnalysis.defOf(in);
            if (d == null)
                continue;
            Set<String> liveOut = df.instrLiveOut.getOrDefault(i, Set.of());
            String copySrc = (in.op == OpKind.COPY && DataFlowAnalysis.isVarName(in.arg1)) ? in.arg1 : null;
            for (String w : liveOut) {
                if (w.equals(d) || w.equals(copySrc))
                    continue;
                addEdge(adj, d, w);
            }
        }
        log.add("Interference graph: " + adj.size() + " nodes, " + countEdges(adj) + " edges.");

        // ── Simplify / spill (Chaitin's algorithm) ──────────────────────────
        int k = colors.size();
        Map<String, Set<String>> work = deepCopy(adj);
        Deque<String> stack = new ArrayDeque<>();

        while (!work.isEmpty()) {
            String pick = null;
            for (String node : work.keySet()) {
                if (work.get(node).size() < k) {
                    pick = node;
                    break;
                }
            }
            if (pick != null) {
                log.add("Simplify: " + pick + " has degree " + work.get(pick).size()
                        + " (< k=" + k + ") — push to stack.");
            } else {
                pick = work.entrySet().stream()
                        .max(Comparator.comparingInt(e -> e.getValue().size()))
                        .map(Map.Entry::getKey)
                        .orElseThrow();
                log.add("Spill candidate: " + pick + " has degree " + work.get(pick).size()
                        + " (≥ k=" + k + ") — push to stack as a potential spill.");
            }
            removeNode(work, pick);
            stack.push(pick);
        }

        // ── Select (assign colors in reverse simplify order) ────────────────
        Map<String, String> coloring = new LinkedHashMap<>();
        List<String> spilled = new ArrayList<>();

        while (!stack.isEmpty()) {
            String node = stack.pop();
            Set<String> usedColors = new LinkedHashSet<>();
            for (String neighbor : adj.get(node)) {
                String c = coloring.get(neighbor);
                if (c != null)
                    usedColors.add(c);
            }
            String chosen = null;
            for (String c : colors) {
                if (!usedColors.contains(c)) {
                    chosen = c;
                    break;
                }
            }
            if (chosen != null) {
                coloring.put(node, chosen);
                log.add("Select: " + node + " → " + chosen);
            } else {
                spilled.add(node);
                log.add("Select: " + node + " — all " + k
                        + " registers taken by neighbors → actual spill to stack.");
            }
        }

        // ── Package the graph for visualisation ─────────────────────────────
        List<String> nodesList = new ArrayList<>(allVars);
        List<InterferenceEdge> edgeList = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (var e : adj.entrySet()) {
            for (String w : e.getValue()) {
                String key = e.getKey().compareTo(w) < 0 ? e.getKey() + "|" + w : w + "|" + e.getKey();
                if (seen.add(key))
                    edgeList.add(new InterferenceEdge(e.getKey(), w));
            }
        }

        InterferenceGraph graph = new InterferenceGraph(nodesList, edgeList);
        return new AllocationResult(coloring, spilled, graph, log, df);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private static void addEdge(Map<String, Set<String>> adj, String a, String b) {
        adj.computeIfAbsent(a, k -> new LinkedHashSet<>()).add(b);
        adj.computeIfAbsent(b, k -> new LinkedHashSet<>()).add(a);
    }

    private static int countEdges(Map<String, Set<String>> adj) {
        int total = 0;
        for (Set<String> s : adj.values())
            total += s.size();
        return total / 2;
    }

    private static Map<String, Set<String>> deepCopy(Map<String, Set<String>> src) {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        for (var e : src.entrySet())
            out.put(e.getKey(), new LinkedHashSet<>(e.getValue()));
        return out;
    }

    private static void removeNode(Map<String, Set<String>> work, String node) {
        Set<String> neighbors = work.remove(node);
        if (neighbors != null)
            for (String nb : neighbors) {
                Set<String> s = work.get(nb);
                if (s != null)
                    s.remove(node);
            }
    }
}
