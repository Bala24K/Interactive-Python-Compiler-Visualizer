package com.compiler;

import com.compiler.TAC.*;

import java.util.*;

/**
 * Optimizer: performs classic local optimisations on a TAC.Program, run
 * repeatedly to a fixed point so each pass can unlock opportunities for
 * the others (e.g. folding exposes a simplification, which exposes a new
 * common sub-expression, which exposes dead code).
 *
 * Passes (each round, in order):
 * 1. Constant Folding — evaluates binary ops whose both operands are
 * literals at compile time.
 * t1 = 5 * 3  →  t1 = 15
 * 2. Algebraic Simplification — rewrites identities like x+0, x*1, x*0,
 * x-0, x-x, 0/x away entirely.
 * x = y + 0  →  x = y
 * 3. Constant / Copy Propagation — replaces uses of a copy- or
 * literal-assigned temp with its known value when safe to do so.
 * a = 10; b = a + 5  →  b = 15
 * 4. Common Sub-expression Elimination — reuses the temp already holding
 * an identical, still-valid computation instead of recomputing it.
 * t1 = a*b; t2 = a*b  →  t1 = a*b; t2 = t1
 * 5. Dead Code Elimination — removes instructions whose results are
 * never subsequently used (write-only temporaries).
 * a = 10; a = 20; print(a)  →  a = 20; print(a)
 *
 * Each optimisation records a human-readable log entry describing what
 * was changed, so the frontend can display a diff.
 */
public class Optimizer {

    // ── Result container ──────────────────────────────────────────────────────

    public static class OptResult {
        public final TAC.Program optimized;
        public final List<String> log; // human-readable change log
        public final int removedCount;
        public final int foldedCount;
        public final int simplifiedCount;
        public final int cseCount;
        public final int rounds;

        OptResult(TAC.Program optimized, List<String> log, int removed, int folded,
                int simplified, int cse, int rounds) {
            this.optimized = optimized;
            this.log = List.copyOf(log);
            this.removedCount = removed;
            this.foldedCount = folded;
            this.simplifiedCount = simplified;
            this.cseCount = cse;
            this.rounds = rounds;
        }
    }

    // ── Entry point ────────────────────────────────────────────────────────────

    public static OptResult optimize(TAC.Program program) {
        return new Optimizer(program).run();
    }

    // ── Internal state ─────────────────────────────────────────────────────────

    private final List<Instr> code;
    private final List<String> log = new ArrayList<>();
    private int foldedCount = 0;
    private int removedCount = 0;
    private int simplifiedCount = 0;
    private int cseCount = 0;

    private Optimizer(TAC.Program p) {
        // Mutable working copy
        this.code = new ArrayList<>(p.instructions());
    }

    private OptResult run() {
        int round = 0;
        boolean changed = true;
        while (changed && round < 8) {
            changed = false;
            changed |= constantFolding();
            changed |= algebraicSimplification();
            changed |= copyPropagation();
            changed |= commonSubexpressionElimination();
            changed |= deadCodeElimination();
            round++;
        }
        log.add(0, "Ran " + round + " optimisation pass" + (round == 1 ? "" : "es") + " to reach a fixed point.");

        TAC.Program result = new TAC.Program();
        code.forEach(result::add);

        return new OptResult(result, log, removedCount, foldedCount, simplifiedCount, cseCount, round);
    }

    // ── Pass 1 — Constant Folding ─────────────────────────────────────────────

    private boolean constantFolding() {
        boolean changed = false;
        for (int i = 0; i < code.size(); i++) {
            Instr instr = code.get(i);
            if (!isBinaryArith(instr.op) && !isBinaryRel(instr.op))
                continue;
            if (!isLiteral(instr.arg1) || !isLiteral(instr.arg2))
                continue;

            String folded = tryFold(instr.op, instr.arg1, instr.arg2);
            if (folded == null)
                continue;

            Instr replacement = Instr.loadImm(instr.dest, folded, instr.line);
            code.set(i, replacement);
            log.add("Constant fold: " + instr.dest + " = " + instr.arg1 + " " + opSymbol(instr.op) + " " + instr.arg2
                    + " → " + folded);
            foldedCount++;
            changed = true;
        }
        return changed;
    }

    // ── Pass 2 — Algebraic Simplification ─────────────────────────────────────

    /**
     * Rewrites arithmetic identities that don't need full constant folding:
     * x + 0 → x, 0 + x → x, x - 0 → x, x - x → 0,
     * x * 1 → x, 1 * x → x, x * 0 → 0, 0 * x → 0,
     * x / 1 → x, 0 / x → 0.
     */
    private boolean algebraicSimplification() {
        boolean changed = false;
        for (int i = 0; i < code.size(); i++) {
            Instr in = code.get(i);
            if (!isBinaryArith(in.op))
                continue;
            String a = in.arg1, b = in.arg2;
            Instr repl = null;
            String desc = null;

            switch (in.op) {
                case ADD -> {
                    if (isZero(a)) {
                        repl = Instr.copy(in.dest, b, in.line);
                        desc = "0 + " + b + " → " + b;
                    } else if (isZero(b)) {
                        repl = Instr.copy(in.dest, a, in.line);
                        desc = a + " + 0 → " + a;
                    }
                }
                case SUB -> {
                    if (isZero(b)) {
                        repl = Instr.copy(in.dest, a, in.line);
                        desc = a + " - 0 → " + a;
                    } else if (a.equals(b)) {
                        repl = Instr.loadImm(in.dest, "0", in.line);
                        desc = a + " - " + b + " → 0";
                    }
                }
                case MUL -> {
                    if (isZero(a) || isZero(b)) {
                        repl = Instr.loadImm(in.dest, "0", in.line);
                        desc = a + " * " + b + " → 0";
                    } else if (isOne(a)) {
                        repl = Instr.copy(in.dest, b, in.line);
                        desc = "1 * " + b + " → " + b;
                    } else if (isOne(b)) {
                        repl = Instr.copy(in.dest, a, in.line);
                        desc = a + " * 1 → " + a;
                    }
                }
                case DIV -> {
                    if (isZero(a)) {
                        repl = Instr.loadImm(in.dest, "0", in.line);
                        desc = "0 / " + b + " → 0";
                    } else if (isOne(b)) {
                        repl = Instr.copy(in.dest, a, in.line);
                        desc = a + " / 1 → " + a;
                    }
                }
                default -> {
                }
            }

            if (repl != null) {
                code.set(i, repl);
                log.add("Algebraic simplification: " + desc);
                simplifiedCount++;
                changed = true;
            }
        }
        return changed;
    }

    private static boolean isZero(String s) {
        try {
            return Double.parseDouble(s) == 0.0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isOne(String s) {
        try {
            return Double.parseDouble(s) == 1.0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private String tryFold(OpKind op, String a, String b) {
        try {
            if (isInt(a) && isInt(b)) {
                long la = Long.parseLong(a), lb = Long.parseLong(b);
                return switch (op) {
                    case ADD -> String.valueOf(la + lb);
                    case SUB -> String.valueOf(la - lb);
                    case MUL -> String.valueOf(la * lb);
                    case DIV -> lb != 0 ? String.valueOf(la / lb) : null;
                    case MOD -> lb != 0 ? String.valueOf(la % lb) : null;
                    case EQ -> boolStr(la == lb);
                    case NEQ -> boolStr(la != lb);
                    case LT -> boolStr(la < lb);
                    case LE -> boolStr(la <= lb);
                    case GT -> boolStr(la > lb);
                    case GE -> boolStr(la >= lb);
                    default -> null;
                };
            }
            if (isFloat(a) || isFloat(b)) {
                double da = Double.parseDouble(a), db = Double.parseDouble(b);
                return switch (op) {
                    case ADD -> String.valueOf(da + db);
                    case SUB -> String.valueOf(da - db);
                    case MUL -> String.valueOf(da * db);
                    case DIV -> db != 0 ? String.valueOf(da / db) : null;
                    case EQ -> boolStr(da == db);
                    case NEQ -> boolStr(da != db);
                    case LT -> boolStr(da < db);
                    case LE -> boolStr(da <= db);
                    case GT -> boolStr(da > db);
                    case GE -> boolStr(da >= db);
                    default -> null;
                };
            }
        } catch (NumberFormatException ignored) {
        }
        return null;
    }

    // ── Pass 3 — Constant / Copy Propagation ──────────────────────────────────

    /**
     * When we see _tX = _tY (or _tX = someVar, or _tX = <literal> via
     * LOAD_IMM), replace subsequent uses of _tX with that known value if
     * _tX is not re-assigned in between. This single pass handles both
     * "copy propagation" (dest ← other variable/temp) and "constant
     * propagation" (dest ← literal, since LOAD_IMM is tracked the same way)
     * — e.g. a = 10; b = a + 5 first propagates a → 10 into "b = 10 + 5",
     * which constant folding then reduces to "b = 15" on the next round.
     * Only propagates temporaries (names starting with "_t") to stay safe
     * around loops that may re-enter with a different value for a user var.
     */
    private boolean copyPropagation() {
        boolean changed = false;
        // dest → current known value
        Map<String, String> copies = new HashMap<>();

        for (int i = 0; i < code.size(); i++) {
            Instr ins = code.get(i);

            // Replace uses
            String newArg1 = resolve(ins.arg1, copies);
            String newArg2 = resolve(ins.arg2, copies);
            boolean rewritten = !Objects.equals(newArg1, ins.arg1)
                    || !Objects.equals(newArg2, ins.arg2);

            if (rewritten) {
                Instr replaced = new Instr(ins.op, ins.dest, newArg1, newArg2, ins.line);
                code.set(i, replaced);
                ins = replaced;
                changed = true;
            }

            // Track new copies
            if (ins.op == OpKind.COPY || ins.op == OpKind.LOAD_IMM) {
                if (ins.dest != null && ins.dest.startsWith("_t")) {
                    copies.put(ins.dest, ins.arg1);
                }
            }
            // Invalidate if reassigned
            if (ins.dest != null && (ins.op != OpKind.COPY && ins.op != OpKind.LOAD_IMM)) {
                copies.remove(ins.dest);
            }
            // Labels / jumps flush all copies (conservative: could be smarter per block)
            if (ins.op == OpKind.LABEL || ins.op == OpKind.GOTO
                    || ins.op == OpKind.IF_TRUE_GOTO || ins.op == OpKind.IF_FALSE_GOTO) {
                copies.clear();
            }
        }
        return changed;
    }

    // ── Pass 4 — Common Sub-expression Elimination ────────────────────────────

    /**
     * Tracks, per straight-line run of code, which temp/variable currently
     * holds the result of each binary expression seen so far. When the same
     * expression (op + operands, commutative operands canonicalised) shows
     * up again before either operand has been reassigned, the recomputation
     * is replaced with a copy of the already-available result.
     */
    private boolean commonSubexpressionElimination() {
        boolean changed = false;
        // canonical "op|arg1|arg2" key → name currently holding that value
        Map<String, String> available = new LinkedHashMap<>();

        for (int i = 0; i < code.size(); i++) {
            Instr in = code.get(i);
            boolean isExpr = isBinaryArith(in.op) || isBinaryRel(in.op);
            String key = isExpr ? exprKey(in.op, in.arg1, in.arg2) : null;
            boolean replaced = false;

            if (isExpr) {
                String existing = available.get(key);
                if (existing != null && !existing.equals(in.dest)) {
                    Instr repl = Instr.copy(in.dest, existing, in.line);
                    code.set(i, repl);
                    log.add("CSE: " + in.dest + " = " + in.arg1 + " " + opSymbol(in.op) + " " + in.arg2
                            + " → " + in.dest + " = " + existing);
                    cseCount++;
                    changed = true;
                    replaced = true;
                }
            }

            // The variable this instruction writes is about to change —
            // any cached expression that mentions it (as an operand or as
            // the temp holding a prior result) is no longer trustworthy.
            if (in.dest != null)
                invalidate(available, in.dest);

            if (isExpr && !replaced)
                available.put(key, in.dest);

            if (in.op == OpKind.LABEL || in.op == OpKind.GOTO
                    || in.op == OpKind.IF_TRUE_GOTO || in.op == OpKind.IF_FALSE_GOTO) {
                available.clear();
            }
        }
        return changed;
    }

    private static void invalidate(Map<String, String> available, String v) {
        available.entrySet().removeIf(e -> {
            String[] parts = e.getKey().split("\\|", -1);
            boolean usesV = parts.length == 3 && (parts[1].equals(v) || parts[2].equals(v));
            boolean valueIsV = e.getValue().equals(v);
            return usesV || valueIsV;
        });
    }

    /** Canonical cache key for an expression; commutative ops sort their operands. */
    private static String exprKey(OpKind op, String a, String b) {
        boolean commutative = op == OpKind.ADD || op == OpKind.MUL || op == OpKind.EQ || op == OpKind.NEQ;
        if (commutative && a.compareTo(b) > 0) {
            String t = a;
            a = b;
            b = t;
        }
        return op.name() + "|" + a + "|" + b;
    }

    private String resolve(String name, Map<String, String> copies) {
        if (name == null)
            return null;
        String val = copies.get(name);
        return val != null ? val : name;
    }

    // ── Pass 5 — Dead Code Elimination ───────────────────────────────────────

    /**
     * Remove instructions assigning to temporaries whose values are never
     * subsequently used (including COMMENT and NOP).
     */
    private boolean deadCodeElimination() {
        // Collect all uses
        Set<String> used = new HashSet<>();
        for (Instr ins : code) {
            if (ins.arg1 != null)
                used.add(ins.arg1);
            if (ins.arg2 != null)
                used.add(ins.arg2);
        }

        boolean changed = false;
        List<Instr> kept = new ArrayList<>();
        for (Instr ins : code) {
            // Never eliminate control-flow, labels, prints, params, comments
            if (isControlFlow(ins.op) || ins.op == OpKind.LABEL
                    || ins.op == OpKind.PARAM || ins.op == OpKind.PRINT
                    || ins.op == OpKind.COMMENT || ins.op == OpKind.ARRAY_STORE
                    || ins.op == OpKind.RANGE_INIT || ins.op == OpKind.ITER_NEXT
                    || ins.op == OpKind.ITER_HAS_NEXT) {
                kept.add(ins);
                continue;
            }
            // Only eliminate temporaries
            if (ins.dest != null && ins.dest.startsWith("_t") && !used.contains(ins.dest)) {
                log.add("Dead code removed: " + ins);
                removedCount++;
                changed = true;
                continue;
            }
            kept.add(ins);
        }
        code.clear();
        code.addAll(kept);
        return changed;
    }

    // ── Predicates & helpers ───────────────────────────────────────────────────

    private static boolean isBinaryArith(OpKind op) {
        return op == OpKind.ADD || op == OpKind.SUB || op == OpKind.MUL
                || op == OpKind.DIV || op == OpKind.MOD;
    }

    private static boolean isBinaryRel(OpKind op) {
        return op == OpKind.EQ || op == OpKind.NEQ || op == OpKind.LT
                || op == OpKind.LE || op == OpKind.GT || op == OpKind.GE;
    }

    private static boolean isControlFlow(OpKind op) {
        return op == OpKind.GOTO || op == OpKind.IF_TRUE_GOTO || op == OpKind.IF_FALSE_GOTO;
    }

    private static boolean isLiteral(String s) {
        if (s == null)
            return false;
        if (isInt(s) || isFloat(s))
            return true;
        return "True".equals(s) || "False".equals(s);
    }

    private static boolean isInt(String s) {
        try {
            Long.parseLong(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isFloat(String s) {
        try {
            Double.parseDouble(s);
            return !s.contains("e") || s.contains("E");
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String boolStr(boolean b) {
        return b ? "True" : "False";
    }

    private static String opSymbol(OpKind op) {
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
}