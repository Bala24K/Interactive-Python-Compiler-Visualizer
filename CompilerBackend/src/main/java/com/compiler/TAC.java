package com.compiler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Three-Address Code (TAC) intermediate representation.
 *
 * Every instruction has the form:
 * result = op arg1 arg2 (binary)
 * result = op arg1 (unary / copy / call)
 * goto / label / if/goto / param / return / print
 *
 * Operands are strings:
 * - temporaries : "_t0", "_t1", …
 * - user vars : the original name
 * - literals : "42", "3.14", "\"hello\"", "True"
 * - labels : "_L0", "_L1", …
 */
public class TAC {

    // ── Instruction kinds ─────────────────────────────────────────────────────

    public enum OpKind {
        // Arithmetic / relational
        ADD, SUB, MUL, DIV, MOD,
        EQ, NEQ, LT, LE, GT, GE,

        // Data movement
        COPY, // result = arg1
        LOAD_IMM, // result = immediate constant

        // Index
        ARRAY_LOAD, // result = arg1[arg2]
        ARRAY_STORE, // arg1[arg2] = result (result holds the value to store)

        // Control flow
        LABEL, // label arg1:
        GOTO, // goto arg1
        IF_TRUE_GOTO, // if arg1 goto arg2 (branch when arg1 is truthy)
        IF_FALSE_GOTO, // if !arg1 goto arg2

        // Built-ins
        PRINT, // print arg1 [, arg2 ...] stored as separate PARAM + PRINT
        PARAM, // push param before print/call
        CALL, // result = call arg1 (arg-count in arg2)

        // Range iteration helpers
        RANGE_INIT, // _iter = range(start, stop, step) — arg1/arg2/arg3 optional
        ITER_NEXT, // result = next(_iter)
        ITER_HAS_NEXT, // result = hasnext(_iter)

        // Misc
        NOP,
        COMMENT // # arg1 — for readability in output
    }

    // ── Single instruction ────────────────────────────────────────────────────

    public static class Instr {
        public final OpKind result; // opKind field (we reuse for enum)
        public final OpKind op;
        public final String dest; // may be null
        public final String arg1; // may be null
        public final String arg2; // may be null
        public final int line; // source line (0 = synthetic)

        public Instr(OpKind op, String dest, String arg1, String arg2, int line) {
            this.op = op;
            this.result = op; // alias
            this.dest = dest;
            this.arg1 = arg1;
            this.arg2 = arg2;
            this.line = line;
        }

        // Convenience constructors
        public static Instr binary(OpKind op, String dest, String a, String b, int ln) {
            return new Instr(op, dest, a, b, ln);
        }

        public static Instr copy(String dest, String src, int ln) {
            return new Instr(OpKind.COPY, dest, src, null, ln);
        }

        public static Instr loadImm(String dest, String literal, int ln) {
            return new Instr(OpKind.LOAD_IMM, dest, literal, null, ln);
        }

        public static Instr label(String name) {
            return new Instr(OpKind.LABEL, null, name, null, 0);
        }

        public static Instr jump(String target) {
            return new Instr(OpKind.GOTO, null, target, null, 0);
        }

        public static Instr ifTrue(String cond, String target, int ln) {
            return new Instr(OpKind.IF_TRUE_GOTO, null, cond, target, ln);
        }

        public static Instr ifFalse(String cond, String target, int ln) {
            return new Instr(OpKind.IF_FALSE_GOTO, null, cond, target, ln);
        }

        public static Instr param(String val, int ln) {
            return new Instr(OpKind.PARAM, null, val, null, ln);
        }

        public static Instr print(int argCount, int ln) {
            return new Instr(OpKind.PRINT, null, String.valueOf(argCount), null, ln);
        }

        public static Instr comment(String text) {
            return new Instr(OpKind.COMMENT, null, text, null, 0);
        }

        public static Instr arrayLoad(String dest, String base, String idx, int ln) {
            return new Instr(OpKind.ARRAY_LOAD, dest, base, idx, ln);
        }

        public static Instr rangeInit(String dest, String start, String stop, int ln) {
            return new Instr(OpKind.RANGE_INIT, dest, start, stop, ln);
        }

        public static Instr iterHasNext(String dest, String iter, int ln) {
            return new Instr(OpKind.ITER_HAS_NEXT, dest, iter, null, ln);
        }

        public static Instr iterNext(String dest, String iter, int ln) {
            return new Instr(OpKind.ITER_NEXT, dest, iter, null, ln);
        }

        /** Human-readable TAC listing line. */
        @Override
        public String toString() {
            return switch (op) {
                case LABEL -> arg1 + ":";
                case GOTO -> "    goto " + arg1;
                case IF_TRUE_GOTO -> "    if " + arg1 + " goto " + arg2;
                case IF_FALSE_GOTO -> "    ifFalse " + arg1 + " goto " + arg2;
                case COPY -> "    " + dest + " = " + arg1;
                case LOAD_IMM -> "    " + dest + " = " + arg1;
                case ADD -> "    " + dest + " = " + arg1 + " + " + arg2;
                case SUB -> "    " + dest + " = " + arg1 + " - " + arg2;
                case MUL -> "    " + dest + " = " + arg1 + " * " + arg2;
                case DIV -> "    " + dest + " = " + arg1 + " / " + arg2;
                case MOD -> "    " + dest + " = " + arg1 + " % " + arg2;
                case EQ -> "    " + dest + " = " + arg1 + " == " + arg2;
                case NEQ -> "    " + dest + " = " + arg1 + " != " + arg2;
                case LT -> "    " + dest + " = " + arg1 + " < " + arg2;
                case LE -> "    " + dest + " = " + arg1 + " <= " + arg2;
                case GT -> "    " + dest + " = " + arg1 + " > " + arg2;
                case GE -> "    " + dest + " = " + arg1 + " >= " + arg2;
                case PARAM -> "    param " + arg1;
                case PRINT -> "    print " + arg1; // arg1 = count
                case ARRAY_LOAD -> "    " + dest + " = " + arg1 + "[" + arg2 + "]";
                case ARRAY_STORE -> "    " + arg1 + "[" + arg2 + "] = " + dest;
                case RANGE_INIT -> "    " + dest + " = range(" + arg1 + ", " + arg2 + ")";
                case ITER_HAS_NEXT -> "    " + dest + " = hasNext(" + arg1 + ")";
                case ITER_NEXT -> "    " + dest + " = next(" + arg1 + ")";
                case CALL -> "    " + (dest != null ? dest + " = " : "") + "call " + arg1 + " " + arg2;
                case COMMENT -> "  # " + arg1;
                case NOP -> "    nop";
                default -> "    <" + op + ">";
            };
        }
    }

    // ── TAC program ───────────────────────────────────────────────────────────

    public static class Program {
        private final List<Instr> instrs = new ArrayList<>();

        public void add(Instr i) {
            instrs.add(i);
        }

        /** Unmodifiable view. */
        public List<Instr> instructions() {
            return Collections.unmodifiableList(instrs);
        }

        /** Replace all instructions (used by optimizer). */
        public void replaceAll(List<Instr> newList) {
            instrs.clear();
            instrs.addAll(newList);
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            for (Instr i : instrs)
                sb.append(i).append('\n');
            return sb.toString();
        }
    }
}