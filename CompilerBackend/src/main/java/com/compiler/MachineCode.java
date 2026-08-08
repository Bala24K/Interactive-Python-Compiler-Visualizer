package com.compiler;

import com.compiler.TargetCode.*;
import com.compiler.TargetCode.AsmLine.*;
import com.compiler.TargetCode.Operand.*;

import java.util.*;

/**
 * MachineCode — x86-64 instruction encoder and binary representation.
 *
 * Translates TargetCode.Program into a flat byte stream and a
 * human-readable hex+disassembly listing.
 *
 * Scope: encodes the most common instruction patterns produced by
 * CodeGenerator (MOV r64, ADD, SUB, CMP, Jcc, CALL, PUSH/POP, RET,
 * LEAVE, XOR, TEST, MOVZBL, LEA, SETCC).
 * Complex addressing modes and SSE are outside scope.
 *
 * Output formats:
 * - hexLines() — " ADDR: HH HH … | mnemonic operands"
 * - elfStub() — minimal ELF64 wrapper comment block (informational)
 * - byteCount() — total encoded bytes
 */
public class MachineCode {

    // ── Encoding result ───────────────────────────────────────────────────────

    public static class EncodedProgram {
        /** One encoded instruction (or pseudo-entry for labels/directives). */
        public record Entry(int address,
                byte[] bytes,
                String mnemonic,
                String operands,
                boolean isLabel) {
        }

        private final List<Entry> entries = new ArrayList<>();
        private int currentAddr = 0x401000; // typical .text load address (ELF)

        public void addLabel(String name) {
            entries.add(new Entry(currentAddr, new byte[0], name + ":", "", true));
        }

        public void addInstr(byte[] encoding, String mnemonic, String operands) {
            entries.add(new Entry(currentAddr, encoding, mnemonic, operands, false));
            currentAddr += encoding.length;
        }

        public void addComment(String text) {
            entries.add(new Entry(currentAddr, new byte[0], "# " + text, "", false));
        }

        /** Human-readable hex+disassembly listing. */
        public List<String> hexLines() {
            List<String> out = new ArrayList<>();
            for (Entry e : entries) {
                if (e.isLabel()) {
                    out.add(String.format("%08x  %s", e.address(), e.mnemonic()));
                } else if (e.bytes().length == 0) {
                    out.add("          " + e.mnemonic());
                } else {
                    String hex = hexStr(e.bytes());
                    String dis = String.format("%-8s  %s", e.mnemonic(), e.operands()).trim();
                    out.add(String.format("  %08x:  %-24s  %s", e.address(), hex, dis));
                }
            }
            return out;
        }

        /** Total encoded byte count (labels/comments count as 0). */
        public int byteCount() {
            return currentAddr - 0x401000;
        }

        /** Instruction count (non-label, non-comment, non-zero-byte entries). */
        public int instrCount() {
            return (int) entries.stream().filter(e -> e.bytes().length > 0).count();
        }
    }

    // ── Encoder entry point ───────────────────────────────────────────────────

    public static EncodedProgram encode(TargetCode.Program prog) {
        return new MachineCode(prog).run();
    }

    // ── State ─────────────────────────────────────────────────────────────────

    private final TargetCode.Program prog;
    private final EncodedProgram out = new EncodedProgram();
    /** label name → address (for back-patching jumps) */
    private final Map<String, Integer> labelAddr = new LinkedHashMap<>();
    /** index in entries list → target label (needs back-patch) */
    private final Map<Integer, String> patchNeeded = new LinkedHashMap<>();

    private MachineCode(TargetCode.Program p) {
        this.prog = p;
    }

    // ── Main encode loop ──────────────────────────────────────────────────────

    private EncodedProgram run() {
        // Emit data section as informational comment
        if (!prog.dataSection.isEmpty()) {
            out.addComment(".data section: " + prog.dataSection.size() + " constant(s)");
            for (String[] kv : prog.dataSection)
                out.addComment("  " + kv[0] + " = " + kv[1]);
        }

        for (AsmLine line : prog.textSection) {
            encodeAsmLine(line);
        }

        // Back-patch forward jumps (simplified: re-emit with correct offsets)
        backPatch();

        return out;
    }

    // ── Per-line encoder ──────────────────────────────────────────────────────

    private void encodeAsmLine(AsmLine line) {
        if (line instanceof Label lbl) {
            labelAddr.put(lbl.name(), out.currentAddr);
            out.addLabel(lbl.name());
        } else if (line instanceof Comment cmt) {
            out.addComment(cmt.text());
        } else if (line instanceof Directive dir) {
            out.addComment(dir.text());
        } else if (line instanceof Instr ins) {
            encodeInstr(ins);
        }
    }

    private void encodeInstr(Instr ins) {
        String mn = ins.mnemonic();
        Operand src = ins.src();
        Operand dst = ins.dst();

        switch (mn) {
            // ── PUSH ─────────────────────────────────────────────────────────
            case "pushq" -> {
                if (src instanceof RegOp ro) {
                    byte[] enc = { (byte) (0x50 + regCode3bit(ro.reg())) };
                    if (needsRex(ro.reg()))
                        enc = prefixREX(enc, false, false, true);
                    emit(enc, mn, src.asm());
                } else {
                    emitUnknown(ins);
                }
            }
            // ── POP ──────────────────────────────────────────────────────────
            case "popq" -> {
                if (src instanceof RegOp ro) {
                    byte[] enc = { (byte) (0x58 + regCode3bit(ro.reg())) };
                    if (needsRex(ro.reg()))
                        enc = prefixREX(enc, false, false, true);
                    emit(enc, mn, src.asm());
                } else {
                    emitUnknown(ins);
                }
            }
            // ── RET ──────────────────────────────────────────────────────────
            case "retq" -> emit(new byte[] { (byte) 0xC3 }, "retq", "");
            // ── LEAVE ────────────────────────────────────────────────────────
            case "leave" -> emit(new byte[] { (byte) 0xC9 }, "leave", "");
            // ── NOP ──────────────────────────────────────────────────────────
            case "nop" -> emit(new byte[] { (byte) 0x90 }, "nop", "");
            // ── CQTO (sign-extend rax→rdx:rax) ──────────────────────────────
            case "cqto" -> emit(new byte[] { 0x48, (byte) 0x99 }, "cqto", "");
            // ── XOR (r32, r32) ───────────────────────────────────────────────
            case "xorl" -> {
                if (src instanceof RegOp s && dst instanceof RegOp d) {
                    byte[] enc = { 0x31, modRM(0b11, regCode3bit(s.reg()), regCode3bit(d.reg())) };
                    emit(enc, mn, src.asm() + ", " + dst.asm());
                } else {
                    emitUnknown(ins);
                }
            }
            // ── MOV ──────────────────────────────────────────────────────────
            case "movq" -> encodeMov64(src, dst, ins);
            case "movl" -> encodeMov32(src, dst, ins);
            // ── MOVZBL / MOVZBQ ──────────────────────────────────────────────
            case "movzbq", "movzbl" -> {
                // 0F B6 /r (MOVZX r64, r/m8)
                byte mod = src instanceof Mem ? (byte) 0x00 : (byte) 0b11;
                byte rs = src instanceof RegOp ro ? regCode3bit(ro.reg()) : 0;
                byte rd = dst instanceof RegOp ro ? regCode3bit(ro.reg()) : 0;
                emit(new byte[] { 0x48, 0x0F, (byte) 0xB6, modRM(mod, rd, rs) },
                        mn, src.asm() + ", " + (dst != null ? dst.asm() : ""));
            }
            // ── ADD / SUB ────────────────────────────────────────────────────
            case "addq" -> encodeArith64(0x01, 0x83, 0, src, dst, ins);
            case "subq" -> encodeArith64(0x29, 0x83, 5, src, dst, ins);
            // ── IMUL ─────────────────────────────────────────────────────────
            case "imulq" -> {
                if (src instanceof RegOp ro) {
                    // imulq %r (one-operand form: rdx:rax = rax * r)
                    byte rex = (byte) (0x48 | (needsRex(ro.reg()) ? 1 : 0));
                    byte[] enc = { rex, (byte) 0xF7, modRM(0b11, 5, regCode3bit(ro.reg())) };
                    emit(enc, mn, src.asm());
                } else {
                    emitUnknown(ins);
                }
            }
            // ── IDIV ─────────────────────────────────────────────────────────
            case "idivq" -> {
                if (src instanceof RegOp ro) {
                    byte rex = (byte) (0x48 | (needsRex(ro.reg()) ? 1 : 0));
                    byte[] enc = { rex, (byte) 0xF7, modRM(0b11, 7, regCode3bit(ro.reg())) };
                    emit(enc, mn, src.asm());
                } else {
                    emitUnknown(ins);
                }
            }
            // ── CMP ──────────────────────────────────────────────────────────
            case "cmpq" -> {
                if (src instanceof Imm imm && dst instanceof RegOp ro) {
                    byte rex = (byte) (0x48 | (needsRex(ro.reg()) ? 1 : 0));
                    long v = imm.value();
                    if (v >= -128 && v <= 127) {
                        emit(new byte[] { rex, (byte) 0x83, modRM(0b11, 7, regCode3bit(ro.reg())), (byte) v },
                                mn, src.asm() + ", " + dst.asm());
                    } else {
                        emit(new byte[] { rex, (byte) 0x81, modRM(0b11, 7, regCode3bit(ro.reg())),
                                lo32(v), b1(v), b2(v), b3(v) },
                                mn, src.asm() + ", " + dst.asm());
                    }
                } else if (src instanceof RegOp rs && dst instanceof RegOp rd) {
                    byte rex = (byte) (0x48 | (needsRex(rs.reg()) || needsRex(rd.reg()) ? 1 : 0));
                    emit(new byte[] { rex, 0x39, modRM(0b11, regCode3bit(rs.reg()), regCode3bit(rd.reg())) },
                            mn, src.asm() + ", " + dst.asm());
                } else {
                    emitUnknown(ins);
                }
            }
            // ── TEST ─────────────────────────────────────────────────────────
            case "testq" -> {
                if (src instanceof RegOp rs && dst instanceof RegOp rd) {
                    byte rex = (byte) (0x48 | (needsRex(rs.reg()) || needsRex(rd.reg()) ? 1 : 0));
                    emit(new byte[] { rex, (byte) 0x85, modRM(0b11, regCode3bit(rs.reg()), regCode3bit(rd.reg())) },
                            mn, src.asm() + ", " + dst.asm());
                } else {
                    emitUnknown(ins);
                }
            }
            // ── SETcc ─────────────────────────────────────────────────────────
            case "sete", "setne", "setl", "setle", "setg", "setge", "setb", "seta" -> {
                byte setOp = setccOpcode(mn);
                if (src instanceof RegOp ro) {
                    emit(new byte[] { 0x0F, setOp, modRM(0b11, 0, regCode3bit(ro.reg())) },
                            mn, src.asm());
                } else {
                    emitUnknown(ins);
                }
            }
            // ── JMP ──────────────────────────────────────────────────────────
            case "jmp" -> {
                if (src instanceof LabelOp lo) {
                    // Short jump (rel8) — back-patched to rel32 if needed
                    emit(new byte[] { (byte) 0xEB, 0x00 }, mn, lo.label());
                    patchNeeded.put(out.entries.size() - 1, lo.label());
                } else {
                    emitUnknown(ins);
                }
            }
            // ── Jcc ──────────────────────────────────────────────────────────
            case "je", "jne", "jl", "jle", "jg", "jge", "jb", "ja", "jz", "jnz" -> {
                byte jccOp = jccOpcode(mn);
                if (src instanceof LabelOp lo) {
                    emit(new byte[] { (byte) 0x0F, (byte) (jccOp + 0x10), 0x00, 0x00, 0x00, 0x00 },
                            mn, lo.label());
                    patchNeeded.put(out.entries.size() - 1, lo.label());
                } else {
                    emitUnknown(ins);
                }
            }
            // ── CALL ─────────────────────────────────────────────────────────
            case "call" -> {
                if (src instanceof LabelOp lo) {
                    // CALL rel32 — placeholder
                    emit(new byte[] { (byte) 0xE8, 0x00, 0x00, 0x00, 0x00 }, mn, lo.label());
                    patchNeeded.put(out.entries.size() - 1, lo.label());
                } else {
                    emitUnknown(ins);
                }
            }
            // ── LEA ──────────────────────────────────────────────────────────
            case "leaq" -> {
                // leaq label(%rip), %reg — RIP-relative addressing: REX.W + 8D /r
                if (dst instanceof RegOp rd) {
                    byte rex = (byte) (0x48 | (needsRex(rd.reg()) ? 4 : 0));
                    // ModRM: mod=00, reg=dst, rm=101 (RIP-relative)
                    byte modrm = modRM(0b00, regCode3bit(rd.reg()), 0b101);
                    // 4-byte placeholder offset
                    emit(new byte[] { rex, (byte) 0x8D, modrm, 0x00, 0x00, 0x00, 0x00 },
                            mn, (src != null ? src.asm() : "") + ", " + dst.asm());
                    patchNeeded.put(out.entries.size() - 1,
                            src instanceof LabelOp lo ? lo.label() : "?");
                } else {
                    emitUnknown(ins);
                }
            }
            default -> emitUnknown(ins);
        }
    }

    // ── MOV 64-bit ───────────────────────────────────────────────────────────

    private void encodeMov64(Operand src, Operand dst, Instr ins) {
        if (src instanceof Imm imm && dst instanceof RegOp ro) {
            // MOV r64, imm64 — REX.W B8+rd
            byte rex = (byte) (0x48 | (needsRex(ro.reg()) ? 1 : 0));
            long v = imm.value();
            byte[] enc = new byte[10];
            enc[0] = rex;
            enc[1] = (byte) (0xB8 + regCode3bit(ro.reg()));
            for (int i = 0; i < 8; i++)
                enc[2 + i] = (byte) (v >> (8 * i));
            emit(enc, "movq", src.asm() + ", " + dst.asm());
        } else if (src instanceof RegOp rs && dst instanceof RegOp rd) {
            // MOV r64, r64 — REX.W 89 /r
            byte rex = (byte) (0x48 | (needsRex(rs.reg()) ? 4 : 0) | (needsRex(rd.reg()) ? 1 : 0));
            emit(new byte[] { rex, (byte) 0x89, modRM(0b11, regCode3bit(rs.reg()), regCode3bit(rd.reg())) },
                    "movq", src.asm() + ", " + dst.asm());
        } else if (src instanceof RegOp rs && dst instanceof Mem md) {
            // MOV [base+off], r — REX.W 89 /r
            encodeMovRM(rs, md, true);
        } else if (src instanceof Mem ms && dst instanceof RegOp rd) {
            // MOV r, [base+off] — REX.W 8B /r
            encodeMovMR(ms, rd);
        } else {
            emitUnknown(ins);
        }
    }

    private void encodeMovRM(RegOp src, Mem dst, boolean is64) {
        byte rex = (byte) (0x48 | (needsRex(src.reg()) ? 4 : 0) | (needsRex(dst.base()) ? 1 : 0));
        if (dst.offset() == 0) {
            emit(new byte[] { rex, (byte) 0x89, modRM(0b00, regCode3bit(src.reg()), regCode3bit(dst.base())) },
                    "movq", src.asm() + ", " + dst.asm());
        } else if (dst.offset() >= -128 && dst.offset() <= 127) {
            emit(new byte[] { rex, (byte) 0x89,
                    modRM(0b01, regCode3bit(src.reg()), regCode3bit(dst.base())),
                    (byte) dst.offset() },
                    "movq", src.asm() + ", " + dst.asm());
        } else {
            emit(new byte[] { rex, (byte) 0x89,
                    modRM(0b10, regCode3bit(src.reg()), regCode3bit(dst.base())),
                    lo32(dst.offset()), b1(dst.offset()), b2(dst.offset()), b3(dst.offset()) },
                    "movq", src.asm() + ", " + dst.asm());
        }
    }

    private void encodeMovMR(Mem src, RegOp dst) {
        byte rex = (byte) (0x48 | (needsRex(dst.reg()) ? 4 : 0) | (needsRex(src.base()) ? 1 : 0));
        if (src.offset() == 0) {
            emit(new byte[] { rex, (byte) 0x8B, modRM(0b00, regCode3bit(dst.reg()), regCode3bit(src.base())) },
                    "movq", src.asm() + ", " + dst.asm());
        } else if (src.offset() >= -128 && src.offset() <= 127) {
            emit(new byte[] { rex, (byte) 0x8B,
                    modRM(0b01, regCode3bit(dst.reg()), regCode3bit(src.base())),
                    (byte) src.offset() },
                    "movq", src.asm() + ", " + dst.asm());
        } else {
            emit(new byte[] { rex, (byte) 0x8B,
                    modRM(0b10, regCode3bit(dst.reg()), regCode3bit(src.base())),
                    lo32(src.offset()), b1(src.offset()), b2(src.offset()), b3(src.offset()) },
                    "movq", src.asm() + ", " + dst.asm());
        }
    }

    private void encodeMov32(Operand src, Operand dst, Instr ins) {
        if (src instanceof RegOp rs && dst instanceof RegOp rd) {
            emit(new byte[] { (byte) 0x89, modRM(0b11, regCode3bit(rs.reg()), regCode3bit(rd.reg())) },
                    "movl", src.asm() + ", " + dst.asm());
        } else {
            emitUnknown(ins);
        }
    }

    // ── Arithmetic 64-bit (ADD/SUB) ───────────────────────────────────────────

    private void encodeArith64(int opRM, int opImm8, int regField,
            Operand src, Operand dst, Instr ins) {
        String mname = ins.mnemonic();
        if (src instanceof Imm imm && dst instanceof RegOp rd) {
            byte rex = (byte) (0x48 | (needsRex(rd.reg()) ? 1 : 0));
            long v = imm.value();
            if (v >= -128 && v <= 127) {
                emit(new byte[] { rex, (byte) opImm8, modRM(0b11, regField, regCode3bit(rd.reg())), (byte) v },
                        mname, src.asm() + ", " + dst.asm());
            } else {
                emit(new byte[] { rex, (byte) 0x81,
                        modRM(0b11, regField, regCode3bit(rd.reg())),
                        lo32(v), b1(v), b2(v), b3(v) },
                        mname, src.asm() + ", " + dst.asm());
            }
        } else if (src instanceof RegOp rs && dst instanceof RegOp rd) {
            byte rex = (byte) (0x48 | (needsRex(rs.reg()) ? 4 : 0) | (needsRex(rd.reg()) ? 1 : 0));
            emit(new byte[] { rex, (byte) opRM, modRM(0b11, regCode3bit(rs.reg()), regCode3bit(rd.reg())) },
                    mname, src.asm() + ", " + dst.asm());
        } else if (src instanceof Imm imm && dst instanceof Mem md) {
            byte rex = (byte) (0x48 | (needsRex(md.base()) ? 1 : 0));
            long v = imm.value();
            byte mod = (byte) (md.offset() == 0 ? 0b00 : (md.offset() >= -128 && md.offset() <= 127 ? 0b01 : 0b10));
            List<Byte> enc = new ArrayList<>();
            enc.add(rex);
            enc.add((byte) opImm8);
            enc.add(modRM(mod, regField, regCode3bit(md.base())));
            if (mod == 0b01)
                enc.add((byte) md.offset());
            else if (mod == 0b10) {
                enc.add(lo32(md.offset()));
                enc.add(b1(md.offset()));
                enc.add(b2(md.offset()));
                enc.add(b3(md.offset()));
            }
            enc.add((byte) v);
            emit(toByteArr(enc), mname, src.asm() + ", " + dst.asm());
        } else {
            emitUnknown(ins);
        }
    }

    // ── Back-patching ─────────────────────────────────────────────────────────

    private void backPatch() {
        for (var e : patchNeeded.entrySet()) {
            int entryIdx = e.getKey();
            String targetLabel = e.getValue();
            Integer targetAddr = labelAddr.get(targetLabel);
            if (targetAddr == null)
                continue;

            var entry = out.entries.get(entryIdx);
            if (entry.bytes().length == 0)
                continue;

            int instrEnd = entry.address() + entry.bytes().length;
            int rel = targetAddr - instrEnd;
            byte[] bytes = Arrays.copyOf(entry.bytes(), entry.bytes().length);

            // Patch rel32 (last 4 bytes) or rel8 (last 1 byte)
            if (bytes.length >= 2 && (bytes[0] == (byte) 0xEB)) {
                // Short jmp — patch rel8
                if (rel >= -128 && rel <= 127) {
                    bytes[1] = (byte) rel;
                } else {
                    // Upgrade to rel32 jmp
                    bytes = new byte[] { (byte) 0xE9,
                            (byte) rel, (byte) (rel >> 8), (byte) (rel >> 16), (byte) (rel >> 24) };
                }
            } else if (bytes.length >= 4) {
                // 4-byte rel32 patch (last 4 bytes)
                int off = bytes.length - 4;
                bytes[off] = (byte) rel;
                bytes[off + 1] = (byte) (rel >> 8);
                bytes[off + 2] = (byte) (rel >> 16);
                bytes[off + 3] = (byte) (rel >> 24);
            }
            out.entries.set(entryIdx,
                    new EncodedProgram.Entry(entry.address(), bytes,
                            entry.mnemonic(), entry.operands(), false));
        }
    }

    // ── Emit helpers ──────────────────────────────────────────────────────────

    private void emit(byte[] bytes, String mnemonic, String operands) {
        out.addInstr(bytes, mnemonic, operands);
    }

    private void emitUnknown(Instr ins) {
        // Emit a NOP as placeholder and log
        out.addInstr(new byte[] { (byte) 0x90 }, "nop", "# unencoded: " + ins.emit().trim());
    }

    // ── Encoding utilities ────────────────────────────────────────────────────

    /** Build ModRM byte: mod(2) | reg(3) | rm(3) */
    private static byte modRM(int mod, int reg, int rm) {
        return (byte) ((mod << 6) | ((reg & 7) << 3) | (rm & 7));
    }

    /** 3-bit register code (Intel encoding). */
    private static byte regCode3bit(TargetCode.Reg r) {
        return (byte) switch (r) {
            case RAX, EAX, AL -> 0;
            case RCX, ECX, CL -> 1;
            case RDX, EDX, DL -> 2;
            case RBX, EBX, BL -> 3;
            case RSP -> 4;
            case RBP -> 5;
            case RSI, ESI -> 6;
            case RDI, EDI -> 7;
            case R8 -> 0; // with REX.B
            case R9 -> 1;
            case R10 -> 2;
            case R11 -> 3;
            case R12 -> 4;
            case R13 -> 5;
            case R14 -> 6;
            case R15 -> 7;
            default -> 0;
        };
    }

    /** True if register requires REX prefix extension bit. */
    private static boolean needsRex(TargetCode.Reg r) {
        return switch (r) {
            case R8, R9, R10, R11, R12, R13, R14, R15 -> true;
            default -> false;
        };
    }

    private static byte[] prefixREX(byte[] bytes, boolean w, boolean r, boolean b) {
        byte rex = (byte) (0x40 | (w ? 8 : 0) | (r ? 4 : 0) | (b ? 1 : 0));
        byte[] out = new byte[bytes.length + 1];
        out[0] = rex;
        System.arraycopy(bytes, 0, out, 1, bytes.length);
        return out;
    }

    private static byte setccOpcode(String mn) {
        return (byte) switch (mn) {
            case "sete" -> 0x94;
            case "setne" -> 0x95;
            case "setl" -> 0x9C;
            case "setle" -> 0x9E;
            case "setg" -> 0x9F;
            case "setge" -> 0x9D;
            case "setb" -> 0x92;
            case "seta" -> 0x97;
            default -> 0x94;
        };
    }

    private static byte jccOpcode(String mn) {
        return (byte) switch (mn) {
            case "jo" -> 0x80;
            case "jno" -> 0x81;
            case "jb", "jc" -> 0x82;
            case "jnb", "jnc" -> 0x83;
            case "je", "jz" -> 0x84;
            case "jne", "jnz" -> 0x85;
            case "jbe", "jna" -> 0x86;
            case "ja", "jnbe" -> 0x87;
            case "js" -> 0x88;
            case "jns" -> 0x89;
            case "jp" -> 0x8A;
            case "jnp" -> 0x8B;
            case "jl", "jnge" -> 0x8C;
            case "jge", "jnl" -> 0x8D;
            case "jle", "jng" -> 0x8E;
            case "jg", "jnle" -> 0x8F;
            default -> 0x84;
        };
    }

    private static String hexStr(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes)
            sb.append(String.format("%02x ", b));
        return sb.toString().trim();
    }

    private static byte lo32(long v) {
        return (byte) (v & 0xFF);
    }

    private static byte b1(long v) {
        return (byte) ((v >> 8) & 0xFF);
    }

    private static byte b2(long v) {
        return (byte) ((v >> 16) & 0xFF);
    }

    private static byte b3(long v) {
        return (byte) ((v >> 24) & 0xFF);
    }

    private static byte lo32(int v) {
        return (byte) (v & 0xFF);
    }

    private static byte b1(int v) {
        return (byte) ((v >> 8) & 0xFF);
    }

    private static byte b2(int v) {
        return (byte) ((v >> 16) & 0xFF);
    }

    private static byte b3(int v) {
        return (byte) ((v >> 24) & 0xFF);
    }

    private static byte[] toByteArr(List<Byte> list) {
        byte[] arr = new byte[list.size()];
        for (int i = 0; i < list.size(); i++)
            arr[i] = list.get(i);
        return arr;
    }
}