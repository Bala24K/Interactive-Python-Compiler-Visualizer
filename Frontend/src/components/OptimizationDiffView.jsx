import React, { useState } from "react";

export default function OptimizationDiffView({ r, mode = "tac" }) {
  const isTac = mode === "tac";
  const before = isTac ? (r?.tac || []) : (r?.targetCode || []);
  const after = isTac ? (r?.tacOptimized || []) : (r?.targetCodeOptimized || []);
  const log = isTac ? (r?.optimizationLog || []) : (r?.targetOptLog || []);

  const [diffFilter, setDiffFilter] = useState("all"); // "all" | "changed"

  const beforeLen = before.length;
  const afterLen = after.length;
  const netSaved = beforeLen - afterLen;
  const reductionPct = beforeLen > 0 ? Math.round((netSaved / beforeLen) * 100) : 0;

  // Simple Myers/lcs diff alignment for side-by-side display
  const alignedRows = React.useMemo(() => {
    const rows = [];
    const afterSet = new Set(after.map((l) => l.trim()));
    const beforeSet = new Set(before.map((l) => l.trim()));

    let bIdx = 0;
    let aIdx = 0;

    while (bIdx < before.length || aIdx < after.length) {
      const bLine = before[bIdx];
      const aLine = after[aIdx];

      if (bLine && aLine && bLine.trim() === aLine.trim()) {
        rows.push({
          type: "same",
          bNum: bIdx + 1,
          bText: bLine,
          aNum: aIdx + 1,
          aText: aLine,
        });
        bIdx++;
        aIdx++;
      } else if (bLine && !afterSet.has(bLine.trim())) {
        // Line removed from before
        rows.push({
          type: "removed",
          bNum: bIdx + 1,
          bText: bLine,
          aNum: null,
          aText: "",
        });
        bIdx++;
      } else if (aLine && !beforeSet.has(aLine.trim())) {
        // Line inserted into after
        rows.push({
          type: "added",
          bNum: null,
          bText: "",
          aNum: aIdx + 1,
          aText: aLine,
        });
        aIdx++;
      } else {
        rows.push({
          type: "modified",
          bNum: bIdx < before.length ? bIdx + 1 : null,
          bText: bLine || "",
          aNum: aIdx < after.length ? aIdx + 1 : null,
          aText: aLine || "",
        });
        if (bIdx < before.length) bIdx++;
        if (aIdx < after.length) aIdx++;
      }
    }
    return rows;
  }, [before, after]);

  const displayedRows = diffFilter === "changed" ? alignedRows.filter((r) => r.type !== "same") : alignedRows;

  return (
    <div className="diff-view-wrap">
      {/* Top Diff Metrics Banner */}
      <div className="diff-metrics-banner">
        <div className="diff-stat-item">
          <span className="diff-stat-num">{beforeLen}</span>
          <span className="diff-stat-label">Before ({isTac ? "Raw TAC" : "Raw ASM"})</span>
        </div>
        <div className="diff-stat-arrow">→</div>
        <div className="diff-stat-item">
          <span className="diff-stat-num" style={{ color: "var(--green)" }}>{afterLen}</span>
          <span className="diff-stat-label">After ({isTac ? "Optimized TAC" : "Peephole ASM"})</span>
        </div>
        <div className="diff-stat-item highlight-reduction">
          <span className="diff-stat-num">
            {netSaved >= 0 ? `-${netSaved}` : `+${-netSaved}`} ({reductionPct}%)
          </span>
          <span className="diff-stat-label">Net Instruction Reduction</span>
        </div>

        <div className="diff-filter-toggle">
          <button
            className={`diff-filter-btn ${diffFilter === "all" ? "on" : ""}`}
            onClick={() => setDiffFilter("all")}
          >
            All Lines ({alignedRows.length})
          </button>
          <button
            className={`diff-filter-btn ${diffFilter === "changed" ? "on" : ""}`}
            onClick={() => setDiffFilter("changed")}
          >
            Diff Only
          </button>
        </div>
      </div>

      {/* Side-by-Side Comparison Container */}
      <div className="diff-split-container">
        {/* Left Column: Before */}
        <div className="diff-pane diff-pane-before">
          <div className="diff-pane-header">
            <span className="diff-pane-title">
              <span className="diff-dot diff-dot-del" /> Before Optimization
            </span>
            <span className="diff-pane-count">{beforeLen} instructions</span>
          </div>
          <div className="diff-code-body">
            {displayedRows.map((row, i) => (
              <div
                key={`b_${i}`}
                className={`diff-line-row diff-row-${row.type}`}
                title={row.type === "removed" ? "Instruction eliminated by optimizer" : ""}
              >
                <span className="diff-lnum">{row.bNum || "—"}</span>
                <span className="diff-line-content">
                  {row.type === "removed" && <span className="diff-sign diff-del-sign">−</span>}
                  {row.bText ? <code>{row.bText}</code> : <span className="diff-empty-placeholder" />}
                </span>
              </div>
            ))}
          </div>
        </div>

        {/* Right Column: After */}
        <div className="diff-pane diff-pane-after">
          <div className="diff-pane-header">
            <span className="diff-pane-title">
              <span className="diff-dot diff-dot-add" /> After Optimization
            </span>
            <span className="diff-pane-count">{afterLen} instructions</span>
          </div>
          <div className="diff-code-body">
            {displayedRows.map((row, i) => (
              <div
                key={`a_${i}`}
                className={`diff-line-row diff-row-${row.type}`}
                title={row.type === "added" ? "New optimized instruction emitted" : ""}
              >
                <span className="diff-lnum">{row.aNum || "—"}</span>
                <span className="diff-line-content">
                  {row.type === "added" && <span className="diff-sign diff-add-sign">+</span>}
                  {row.aText ? <code>{row.aText}</code> : <span className="diff-empty-placeholder" />}
                </span>
              </div>
            ))}
          </div>
        </div>
      </div>

      {/* Optimization Passes Log */}
      {log.length > 0 ? (
        <div className="opt-log" style={{ marginTop: 16 }}>
          <div className="opt-log-title">Optimization Passes Applied to Fixed-Point Convergence</div>
          {log.map((entry, idx) => (
            <div key={idx} className="opt-log-entry">
              <span className="opt-log-icon">⚡</span>
              {entry}
            </div>
          ))}
        </div>
      ) : (
        <div className="opt-log opt-log-empty" style={{ marginTop: 16 }}>
          No optimization passes needed — initial code is already canonical and optimal.
        </div>
      )}
    </div>
  );
}
