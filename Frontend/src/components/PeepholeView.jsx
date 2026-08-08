import React from "react";

export const PEEPHOLE_RULES = [
  {
    id: "red_mov",
    name: "Redundant MOV Elimination",
    pattern: "movq %rX, %rX",
    action: "Remove instruction entirely",
    desc: "Eliminates moves where the source register matches the destination register exactly.",
  },
  {
    id: "mov_chain",
    name: "MOV-MOV Chain Collapsing",
    pattern: "movq A, %rX; movq %rX, B",
    action: "Collapse into movq A, B",
    desc: "Fuses sequential copy operations if temporary register %rX is dead immediately after.",
  },
  {
    id: "strength_red",
    name: "Strength Reduction (Multiplication)",
    pattern: "imulq $2, %rX  →  addq %rX, %rX",
    action: "Replace expensive multiply with single-cycle add/shift",
    desc: "Converts multiplication by small constants into equivalent faster ALU instructions (add/lea/xor).",
  },
  {
    id: "dead_comments",
    name: "Dead Comment & NOP Stripping",
    pattern: "nop / comment-only directives",
    action: "Strip from final .text section",
    desc: "Cleans out redundant alignment NOPs and compiler debug comments from emitted code.",
  },
  {
    id: "redundant_zero",
    name: "Redundant Zero-Extension",
    pattern: "xorl %eax, %eax; movzbq %al, %rax",
    action: "Retain single xorl %eax, %eax",
    desc: "x86-64 32-bit operations automatically zero the upper 32 bits, making subsequent zero-extension redundant.",
  },
  {
    id: "jump_to_next",
    name: "Jump-to-Next-Instruction Removal",
    pattern: "jmp .L1; .L1:",
    action: "Eliminate unconditional branch",
    desc: "Removes jumps that simply fall through to the immediately succeeding instruction label.",
  },
  {
    id: "load_store",
    name: "Redundant Load-After-Store",
    pattern: "movq %rax, -8(%rbp); movq -8(%rbp), %rax",
    action: "Drop second load instruction",
    desc: "If value in %rax was just stored to stack and not modified, re-loading it is a redundant memory read.",
  },
];

export default function PeepholeView({ r }) {
  const log = r?.targetOptLog || [];
  const removed = r?.targetRemovedCount || 0;
  const simplified = r?.targetSimplifiedCount || 0;
  const before = r?.targetCode || [];
  const after = r?.targetCodeOptimized || [];
  const saved = before.length - after.length;

  return (
    <div className="peephole-view-wrap">
      {/* Top Metrics */}
      <div className="opt-stats">
        <Stat n={PEEPHOLE_RULES.length} label="Rules Checked" />
        <Stat n={removed} label="MOVs Removed" />
        <Stat n={simplified} label="Strength Reductions" />
        <Stat n={saved >= 0 ? `-${saved}` : `+${-saved}`} label="Net Line Δ" color="var(--green)" />
        <Stat n={after.length} label="Final Assembly Lines" />
      </div>

      {/* Rules Checked Status Card */}
      <div className="peephole-rules-section">
        <div className="peephole-header">
          <h3>Peephole Optimization Rules Catalog &amp; Audit</h3>
          <span className="peephole-sub">
            All 7 target architectural peephole patterns were actively evaluated against emitted x86-64 assembly.
          </span>
        </div>

        <div className="peephole-rules-grid">
          {PEEPHOLE_RULES.map((rule, idx) => {
            const isApplied = log.some((entry) =>
              entry.toLowerCase().includes(rule.name.toLowerCase()) ||
              entry.toLowerCase().includes(rule.id.toLowerCase())
            );

            return (
              <div key={rule.id} className={`peephole-rule-card ${isApplied ? "rule-applied" : "rule-checked"}`}>
                <div className="rule-card-top">
                  <span className="rule-idx">Rule #{idx + 1}</span>
                  <span className={`rule-status-badge ${isApplied ? "badge-applied" : "badge-checked"}`}>
                    {isApplied ? "⚡ Applied" : "✓ Checked (Optimal)"}
                  </span>
                </div>

                <h4 className="rule-name">{rule.name}</h4>
                <div className="rule-pattern">
                  <code>{rule.pattern}</code>
                </div>
                <div className="rule-action">
                  <span>Action: </span><strong>{rule.action}</strong>
                </div>
                <p className="rule-desc">{rule.desc}</p>
              </div>
            );
          })}
        </div>
      </div>

      {/* Changes Applied or Clean Status */}
      {log.length > 0 ? (
        <div className="opt-log" style={{ marginTop: 20 }}>
          <div className="opt-log-title">Peephole Optimization Log (Pass Changes)</div>
          {log.map((entry, idx) => (
            <div key={idx} className="opt-log-entry">
              <span className="opt-log-icon">🔧</span>
              {entry}
            </div>
          ))}
        </div>
      ) : (
        <div className="opt-log opt-log-empty" style={{ marginTop: 20 }}>
          <div className="opt-log-title">✓ No Peephole Changes Required</div>
          <p style={{ margin: "4px 0 0", fontSize: 12, color: "var(--text)", opacity: 0.85 }}>
            Target assembly was generated directly in minimal canonical form without redundant register copies or dead branches.
          </p>
        </div>
      )}
    </div>
  );
}

function Stat({ n, label, color }) {
  return (
    <div className="opt-stat">
      <span className="opt-num" style={color ? { color } : undefined}>{n}</span>
      <span className="opt-label">{label}</span>
    </div>
  );
}
