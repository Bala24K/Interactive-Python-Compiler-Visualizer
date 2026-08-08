package com.compiler;

import java.util.*;

/**
 * TargetCode — x86-64 assembly intermediate representation.
 *
 * Models a subset of x86-64 System V AMD64 ABI sufficient for the
 * language constructs supported by this compiler:
 *
 *   Registers  : rax, rbx, rcx, rdx, rsi, rdi, rsp, rbp, r8–r15
 *                and their 32-bit (eax…) / 8-bit (al…) aliases
 *   Operands   : register, immediate, memory [base+offset], label-ref
 *   Instructions: mov, add, sub, imul, idiv, cqo, xor, cmp, setXX,
 *                 jmp, jXX, call, push, pop, leave, ret,
 *                 lea, neg, and, or, not
 *   Sections   : .data (string / int constants), .text (code)
 *
 * The representation is kept as a list of AsmLine objects (either
 * directives, labels, or instructions) so the target optimizer and the
 * final printer can iterate over it uniformly.
 */
public class TargetCode {

    // ── Registers ─────────────────────────────────────────────────────────────

    public enum Reg {
        RAX, RBX, RCX, RDX, RSI, RDI, RSP, RBP,
        R8,  R9,  R10, R11, R12, R13, R14, R15,
        EAX, EBX, ECX, EDX, ESI, EDI,
        AL, BL, CL, DL;

        public String asm() { return "%" + name().toLowerCase(); }

        /** Return the 64-bit parent of an 8/32-bit register. */
        public Reg r64() {
            return switch (this) {
                case EAX, AL -> RAX; case EBX, BL -> RBX;
                case ECX, CL -> RCX; case EDX, DL -> RDX;
                case ESI     -> RSI; case EDI     -> RDI;
                default      -> this;
            };
        }
    }

    // ── Operand kinds ─────────────────────────────────────────────────────────

    /** An operand for an assembly instruction. */
    public sealed interface Operand
        permits Operand.Imm, Operand.RegOp, Operand.Mem, Operand.LabelOp {

        /** AT&T syntax string */
        String asm();

        record Imm(long value)                              implements Operand {
            public String asm() { return "$" + value; }
        }
        record RegOp(Reg reg)                              implements Operand {
            public String asm() { return reg.asm(); }
        }
        record Mem(Reg base, int offset)                   implements Operand {
            public String asm() {
                return offset == 0 ? "(" + base.asm() + ")"
                                   : offset + "(" + base.asm() + ")";
            }
        }
        record LabelOp(String label)                       implements Operand {
            public String asm() { return label; }
        }

        static Operand imm(long v)              { return new Imm(v); }
        static Operand reg(Reg r)               { return new RegOp(r); }
        static Operand mem(Reg base, int off)   { return new Mem(base, off); }
        static Operand lbl(String lbl)          { return new LabelOp(lbl); }
    }

    // ── Assembly line variants ────────────────────────────────────────────────

    /** One line in the assembly output. */
    public sealed interface AsmLine
        permits AsmLine.Instr, AsmLine.Label, AsmLine.Directive, AsmLine.Comment {

        String emit();   // AT&T syntax string for this line

        /** A machine instruction with 0–2 operands. */
        record Instr(String mnemonic, Operand src, Operand dst, String comment)
            implements AsmLine {
            public String emit() {
                String ops = buildOps();
                String com = (comment != null && !comment.isBlank()) ? "\t# " + comment : "";
                return "\t" + mnemonic + (ops.isEmpty() ? "" : "\t" + ops) + com;
            }
            private String buildOps() {
                if (src == null && dst == null) return "";
                if (dst == null) return src.asm();
                return src.asm() + ", " + dst.asm();
            }
        }

        /** A code / data label. */
        record Label(String name) implements AsmLine {
            public String emit() { return name + ":"; }
        }

        /** An assembler directive (.section, .globl, .string, .long, …). */
        record Directive(String text) implements AsmLine {
            public String emit() { return "\t" + text; }
        }

        /** A comment-only line. */
        record Comment(String text) implements AsmLine {
            public String emit() { return "\t# " + text; }
        }
    }

    // ── Factory helpers for AsmLine.Instr ────────────────────────────────────

    public static AsmLine instr(String mn, Operand src, Operand dst) {
        return new AsmLine.Instr(mn, src, dst, null);
    }
    public static AsmLine instr(String mn, Operand src, Operand dst, String comment) {
        return new AsmLine.Instr(mn, src, dst, comment);
    }
    public static AsmLine instr0(String mn) {
        return new AsmLine.Instr(mn, null, null, null);
    }
    public static AsmLine instr1(String mn, Operand op) {
        return new AsmLine.Instr(mn, op, null, null);
    }
    public static AsmLine instr1c(String mn, Operand op, String cmt) {
        return new AsmLine.Instr(mn, op, null, cmt);
    }
    public static AsmLine label(String name) { return new AsmLine.Label(name); }
    public static AsmLine directive(String d) { return new AsmLine.Directive(d); }
    public static AsmLine comment(String c)  { return new AsmLine.Comment(c); }

    // ── Assembly program ──────────────────────────────────────────────────────

    public static class Program {
        // .data section entries: (label, value) pairs
        public final List<String[]> dataSection = new ArrayList<>();
        // .text section lines
        public final List<AsmLine>  textSection = new ArrayList<>();

        public void addData(String label, String value) {
            dataSection.add(new String[]{label, value});
        }
        public void emit(AsmLine line) { textSection.add(line); }

        /**
         * Render the full AT&T syntax assembly source.
         */
        public String render() {
            StringBuilder sb = new StringBuilder();
            // Data section
            if (!dataSection.isEmpty()) {
                sb.append("\t.section\t.data\n");
                for (String[] kv : dataSection) {
                    sb.append(kv[0]).append(":\n");
                    sb.append("\t.string\t").append(kv[1]).append("\n");
                }
            }
            // Text section
            sb.append("\n\t.section\t.text\n");
            sb.append("\t.globl\tmain\n");
            for (AsmLine line : textSection) {
                sb.append(line.emit()).append("\n");
            }
            return sb.toString();
        }

        /** Return text lines as strings (for JSON serialisation). */
        public List<String> textLines() {
            List<String> out = new ArrayList<>();
            if (!dataSection.isEmpty()) {
                out.add("\t.section\t.data");
                for (String[] kv : dataSection) {
                    out.add(kv[0] + ":");
                    out.add("\t.string\t" + kv[1]);
                }
                out.add("");
            }
            out.add("\t.section\t.text");
            out.add("\t.globl\tmain");
            for (AsmLine line : textSection) out.add(line.emit());
            return out;
        }

        /** Shallow copy of text lines for the target optimizer. */
        public List<AsmLine> mutableTextCopy() { return new ArrayList<>(textSection); }

        public void replaceText(List<AsmLine> newLines) {
            textSection.clear();
            textSection.addAll(newLines);
        }
    }
}