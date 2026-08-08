package com.compiler;

import com.compiler.TargetCode.*;
import com.compiler.TargetCode.AsmLine.*;
import com.compiler.TargetCode.Operand.*;

import java.util.*;

/**
 * TargetOptimizer: peephole optimization on TargetCode.Program
 *
 * Passes (in order):
 * 1. Redundant MOV elimination — movq %rax, %rax → remove
 * 2. MOV-MOV chain collapsing — movq A→B; movq B→C → movq A→C (if B not used
 * after)
 * 3. Dead comment stripping — remove comment-only lines in dense blocks
 * 4. Strength reduction — imulq $2, r → addq r, r; *1→nop; *0→xor
 * 5. Redundant zero-extend — xorl eax,eax; movzbq al,rax → xorl only when
 * result already 0-extended
 * 6. Jump-to-next removal — jmp .Lx where .Lx is the immediately next label
 *
 * Each change is logged with a before→after description.
 */
public class TargetOptimizer {

    // ── Result ────────────────────────────────────────────────────────────────

    public static class TargetOptResult {
        public final TargetCode.Program optimized;
        public final List<String> log;
        public final int removedCount;
        public final int simplifiedCount;

        TargetOptResult(TargetCode.Program p, List<String> log, int removed, int simplified) {
            this.optimized = p;
            this.log = List.copyOf(log);
            this.removedCount = removed;
            this.simplifiedCount = simplified;
        }
    }

    // ── Entry point ───────────────────────────────────────────────────────────

    public static TargetOptResult optimize(TargetCode.Program prog) {
        return new TargetOptimizer(prog).run();
    }

    // ── State ─────────────────────────────────────────────────────────────────

    private final List<AsmLine> code;
    private final List<String[]> dataSection;
    private final List<String> log = new ArrayList<>();
    private int removedCount = 0;
    private int simplifiedCount = 0;

    private TargetOptimizer(TargetCode.Program prog) {
        this.code = prog.mutableTextCopy();
        this.dataSection = new ArrayList<>(prog.dataSection);
    }

    private TargetOptResult run() {
        redundantMovElim();
        movMovChain();
        strengthReduction();
        jumpToNext();

        TargetCode.Program result = new TargetCode.Program();
        // Carry the data section (string/int constants, e.g. printf format
        // strings) across unchanged — the peephole passes here only touch
        // .text, so this must be copied from the source program rather
        // than dropped.
        result.dataSection.addAll(dataSection);
        result.replaceText(code);
        return new TargetOptResult(result, log, removedCount, simplifiedCount);
    }

    // ── Pass 1: Redundant MOV elimination ────────────────────────────────────
    // movq %rX, %rX → (deleted)

    private void redundantMovElim() {
        for (int i = 0; i < code.size(); i++) {
            AsmLine line = code.get(i);
            if (!(line instanceof Instr ins))
                continue;
            if (!ins.mnemonic().startsWith("mov"))
                continue;
            if (ins.src() == null || ins.dst() == null)
                continue;
            if (ins.src().asm().equals(ins.dst().asm())) {
                log.add("RedundantMov removed: " + ins.emit().trim());
                code.remove(i--);
                removedCount++;
            }
        }
    }

    // ── Pass 2: MOV-MOV chain collapsing ─────────────────────────────────────
    // movq A, %rX; movq %rX, B → movq A, B — but only when %rX is not read
    // again afterward. The collapse throws away the write to %rX, so it is
    // only sound if nothing downstream still depends on %rX holding that
    // value; a forward scan (conservative at labels/calls/jumps) checks that.

    private void movMovChain() {
        for (int i = 0; i < code.size() - 1; i++) {
            if (!(code.get(i) instanceof Instr i1))
                continue;
            if (!(code.get(i + 1) instanceof Instr i2))
                continue;
            if (!i1.mnemonic().equals("movq") || !i2.mnemonic().equals("movq"))
                continue;
            if (i1.dst() == null || i2.src() == null)
                continue;

            String mid = i1.dst().asm();
            if (!mid.equals(i2.src().asm()))
                continue;

            // Ensure mid is a register (not memory) so the collapse is safe
            if (!(i1.dst() instanceof RegOp))
                continue;

            // Don't collapse if either operand is the same register (already caught by pass
            // 1)
            if (i1.src() != null && i1.src().asm().equals(i2.dst() != null ? i2.dst().asm() : ""))
                continue;

            // mem → mem not valid in one mov
            if (i1.src() instanceof Mem && i2.dst() instanceof Mem)
                continue;

            // The whole point of mid is being thrown away — only safe if
            // nothing after this pair still reads it.
            if (isLiveAfter(i + 2, mid))
                continue;

            String before = i1.emit().trim() + " ; " + i2.emit().trim();
            AsmLine merged = TargetCode.instr("movq", i1.src(), i2.dst(),
                    "chain: " + i1.src().asm() + "→" + i2.dst().asm());
            log.add("MovChain collapsed: [" + before + "] → " + merged.emit().trim());
            code.set(i, merged);
            code.remove(i + 1);
            simplifiedCount++;
            i--; // re-check in case of further collapse
        }
    }

    /**
     * Conservative forward liveness check for a single register, starting at
     * index {@code from}: is {@code regAsm} (e.g. "%rbx") read before it is
     * next cleanly overwritten? Used to make sure movMovChain never discards
     * a value that's still needed.
     * - A label is treated as "still live" (another path may reach here).
     * - Using regAsm as a memory operand's base is always a read.
     * - "movq X, regAsm" (X != regAsm) is a clean kill: everything after it
     * is irrelevant to whether the *old* value of regAsm was needed.
     * - Any other appearance of regAsm (as a src, or as a read-modify-write
     * dst like "addq regAsm, regAsm"), or a call/jump/ret, is conservatively
     * treated as a use.
     */
    private boolean isLiveAfter(int from, String regAsm) {
        for (int j = from; j < code.size(); j++) {
            AsmLine line = code.get(j);
            if (line instanceof Label)
                return true; // another path may still need it
            if (!(line instanceof Instr in))
                continue; // comments/directives don't affect liveness

            if (isMemBase(in.src(), regAsm) || isMemBase(in.dst(), regAsm))
                return true;

            boolean srcIsReg = in.src() != null && in.src().asm().equals(regAsm);
            boolean dstIsReg = in.dst() != null && in.dst().asm().equals(regAsm);

            if (in.mnemonic().equals("movq") && dstIsReg && !srcIsReg)
                return false; // clean overwrite — old value is dead from here on

            if (srcIsReg || dstIsReg)
                return true; // any other touch: treat as a use to stay safe

            String mn = in.mnemonic();
            if (mn.equals("call") || mn.startsWith("j") || mn.equals("ret") || mn.equals("leave"))
                return true; // conservative at control transfers
        }
        return false;
    }

    private static boolean isMemBase(Operand op, String regAsm) {
        return op instanceof Mem m && m.base().asm().equals(regAsm);
    }

    // ── Pass 3: Strength reduction ────────────────────────────────────────────
    // imulq $1, r → (remove)
    // imulq $0, r → xorl r32, r32
    // imulq $2, r → addq r, r

    private void strengthReduction() {
        for (int i = 0; i < code.size(); i++) {
            if (!(code.get(i) instanceof Instr ins))
                continue;
            if (!"imulq".equals(ins.mnemonic()))
                continue;
            if (!(ins.src() instanceof Imm imm))
                continue;
            if (ins.dst() == null)
                continue;

            long val = imm.value();
            if (val == 1) {
                log.add("StrengthReduce: imulq $1, r → removed (x*1=x)");
                code.remove(i--);
                simplifiedCount++;
            } else if (val == 0) {
                AsmLine xor = TargetCode.instr("xorl",
                        Operand.reg(toR32(ins.dst())), Operand.reg(toR32(ins.dst())),
                        "x*0=0");
                log.add("StrengthReduce: imulq $0 → xorl " + ins.dst().asm());
                code.set(i, xor);
                simplifiedCount++;
            } else if (val == 2) {
                AsmLine add = TargetCode.instr("addq", ins.dst(), ins.dst(), "x*2 = x+x");
                log.add("StrengthReduce: imulq $2, r → addq r, r");
                code.set(i, add);
                simplifiedCount++;
            }
        }
    }

    // ── Pass 4: Jump-to-next removal ─────────────────────────────────────────
    // jmp .Lx where .Lx: is the immediately following label

    private void jumpToNext() {
        for (int i = 0; i < code.size() - 1; i++) {
            if (!(code.get(i) instanceof Instr ins))
                continue;
            if (!"jmp".equals(ins.mnemonic()))
                continue;
            if (ins.src() == null)
                continue;

            // Find the next non-comment line
            int next = i + 1;
            while (next < code.size() && code.get(next) instanceof Comment)
                next++;
            if (next >= code.size())
                continue;

            if (code.get(next) instanceof Label lbl) {
                if (ins.src().asm().equals(lbl.name())) {
                    log.add("JumpToNext removed: jmp " + lbl.name() + " (falls through)");
                    code.remove(i--);
                    removedCount++;
                }
            }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Get the 32-bit alias for a 64-bit register operand. */
    private static TargetCode.Reg toR32(Operand op) {
        if (!(op instanceof RegOp ro))
            return TargetCode.Reg.EAX;
        return switch (ro.reg()) {
            case RAX -> TargetCode.Reg.EAX;
            case RBX -> TargetCode.Reg.EBX;
            case RCX -> TargetCode.Reg.ECX;
            case RDX -> TargetCode.Reg.EDX;
            default -> TargetCode.Reg.EAX;
        };
    }
}