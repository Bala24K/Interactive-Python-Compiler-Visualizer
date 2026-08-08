import React, { useState } from "react";

export default function DataFlowView({ r, activeVar, onSelectVar }) {
  const df = r?.dataFlow;
  const [viewMode, setViewMode] = useState("cards"); // "cards" | "matrix"

  if (!df || !df.blocks?.length) {
    return (
      <div className="rp-empty">
        <span className="rp-empty-icon">▦</span>
        <p>No data-flow analysis available.</p>
      </div>
    );
  }

  return (
    <div className="analysis-wrap">
      {/* Top Stats & Switcher */}
      <div className="df-top-bar">
        <div className="opt-stats">
          <Stat n={df.blocks.length} label="Basic Blocks" />
          <Stat n={df.edges?.length || 0} label="CFG Edges" />
          <Stat n="Iterative" label="Fixed-Point Algorithm" />
        </div>

        <div className="df-view-toggle">
          <button
            className={`df-toggle-btn ${viewMode === "cards" ? "on" : ""}`}
            onClick={() => setViewMode("cards")}
          >
            ▦ Block Cards
          </button>
          <button
            className={`df-toggle-btn ${viewMode === "matrix" ? "on" : ""}`}
            onClick={() => setViewMode("matrix")}
          >
            📊 Data-Flow Matrix
          </button>
        </div>
      </div>

      {/* Educational Formula Reference Box */}
      <div className="df-equations-card">
        <div className="df-eq-title">Data-Flow Analysis Equations (Fixed-Point Liveness &amp; Reaching Definitions)</div>
        <div className="df-eq-grid">
          <div className="df-eq-item">
            <span className="df-eq-badge df-use">USE</span>
            <code>Variables read before any definition in block B</code>
          </div>
          <div className="df-eq-item">
            <span className="df-eq-badge df-def">DEF</span>
            <code>Variables written in block B</code>
          </div>
          <div className="df-eq-item">
            <span className="df-eq-badge df-live">LIVE-IN</span>
            <code>LiveIn(B) = Use(B) ∪ (LiveOut(B) \ Def(B))</code>
          </div>
          <div className="df-eq-item">
            <span className="df-eq-badge df-live">LIVE-OUT</span>
            <code>LiveOut(B) = ⋃ (LiveIn(S)) for all S ∈ Succ(B)</code>
          </div>
          <div className="df-eq-item">
            <span className="df-eq-badge df-rd">REACH-IN</span>
            <code>ReachIn(B) = ⋃ (ReachOut(P)) for all P ∈ Pred(B)</code>
          </div>
          <div className="df-eq-item">
            <span className="df-eq-badge df-rd">REACH-OUT</span>
            <code>ReachOut(B) = Gen(B) ∪ (ReachIn(B) \ Kill(B))</code>
          </div>
        </div>
      </div>

      {/* Analysis Log */}
      {df.log?.length > 0 && <OptLog entries={df.log} title="Data-Flow Fixed-Point Computation Log" icon="▦" />}

      {/* Content: Cards View vs Matrix View */}
      {viewMode === "cards" ? (
        <div className="block-list">
          {df.blocks.map((b) => (
            <div key={b.id} className="block-card">
              <div className="block-card-head">
                <span className="block-id">Block B{b.id}</span>
                <span className="block-meta">
                  pred: {b.predecessors?.map((p) => `B${p}`).join(", ") || "— (Entry)"}
                </span>
                <span className="block-meta">
                  succ: {b.successors?.map((s) => `B${s}`).join(", ") || "— (Exit)"}
                </span>
              </div>

              {/* Instructions */}
              <div className="tac-listing block-listing">
                {(b.instrText || []).map((ln, i) => (
                  <div key={i} className="tac-line tac-instr">
                    <span className="tac-num">{i + 1}</span>
                    <span className="tac-text">{ln}</span>
                  </div>
                ))}
              </div>

              {/* Explicit Six Sets: DEF, USE, LIVE-IN, LIVE-OUT, REACH-IN, REACH-OUT */}
              <div className="df-sets-wrapper">
                <DataFlowSetRow label="DEF" items={b.def} tone="def" activeVar={activeVar} onSelectVar={onSelectVar} />
                <DataFlowSetRow label="USE" items={b.use} tone="use" activeVar={activeVar} onSelectVar={onSelectVar} />
                <DataFlowSetRow label="LIVE-IN" items={b.liveIn} tone="live" activeVar={activeVar} onSelectVar={onSelectVar} />
                <DataFlowSetRow label="LIVE-OUT" items={b.liveOut} tone="live" activeVar={activeVar} onSelectVar={onSelectVar} />
                <DataFlowSetRow label="REACH-IN" items={b.rdIn} tone="rd" activeVar={activeVar} onSelectVar={onSelectVar} />
                <DataFlowSetRow label="REACH-OUT" items={b.rdOut} tone="rd" activeVar={activeVar} onSelectVar={onSelectVar} />
              </div>
            </div>
          ))}
        </div>
      ) : (
        /* Matrix Table View */
        <div className="df-matrix-container">
          <table className="dtable df-matrix-table">
            <thead>
              <tr>
                <th>Block</th>
                <th>Predecessors</th>
                <th>Successors</th>
                <th>DEF</th>
                <th>USE</th>
                <th>LIVE-IN</th>
                <th>LIVE-OUT</th>
                <th>REACH-IN</th>
                <th>REACH-OUT</th>
              </tr>
            </thead>
            <tbody>
              {df.blocks.map((b) => (
                <tr key={b.id}>
                  <td className="df-block-col">
                    <strong>B{b.id}</strong>
                  </td>
                  <td>{b.predecessors?.map((p) => `B${p}`).join(", ") || "—"}</td>
                  <td>{b.successors?.map((s) => `B${s}`).join(", ") || "—"}</td>
                  <td>
                    <SetChips items={b.def} tone="def" activeVar={activeVar} onSelectVar={onSelectVar} />
                  </td>
                  <td>
                    <SetChips items={b.use} tone="use" activeVar={activeVar} onSelectVar={onSelectVar} />
                  </td>
                  <td>
                    <SetChips items={b.liveIn} tone="live" activeVar={activeVar} onSelectVar={onSelectVar} />
                  </td>
                  <td>
                    <SetChips items={b.liveOut} tone="live" activeVar={activeVar} onSelectVar={onSelectVar} />
                  </td>
                  <td>
                    <SetChips items={b.rdIn} tone="rd" activeVar={activeVar} onSelectVar={onSelectVar} />
                  </td>
                  <td>
                    <SetChips items={b.rdOut} tone="rd" activeVar={activeVar} onSelectVar={onSelectVar} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}

function DataFlowSetRow({ label, items, tone, activeVar, onSelectVar }) {
  const arr = Array.from(items || []);
  return (
    <div className={`df-row df-${tone}`}>
      <span className="df-row-label">{label}</span>
      <div className="df-row-items">
        {arr.length > 0 ? (
          arr.map((it, i) => {
            const isTarget = activeVar && it.toLowerCase().includes(activeVar.toLowerCase());
            return (
              <span
                key={i}
                className={`df-chip ${isTarget ? "df-chip-active" : ""}`}
                onClick={() => onSelectVar && onSelectVar(it)}
                title={`Click to track variable '${it}'`}
              >
                {it}
              </span>
            );
          })
        ) : (
          <span className="df-empty-set">∅</span>
        )}
      </div>
    </div>
  );
}

function SetChips({ items, tone, activeVar, onSelectVar }) {
  const arr = Array.from(items || []);
  if (arr.length === 0) return <span className="df-empty-set">∅</span>;
  return (
    <div className="df-chip-group">
      {arr.map((it, i) => {
        const isTarget = activeVar && it.toLowerCase().includes(activeVar.toLowerCase());
        return (
          <span
            key={i}
            className={`df-chip df-chip-mini df-${tone} ${isTarget ? "df-chip-active" : ""}`}
            onClick={() => onSelectVar && onSelectVar(it)}
          >
            {it}
          </span>
        );
      })}
    </div>
  );
}

function Stat({ n, label }) {
  return (
    <div className="opt-stat">
      <span className="opt-num">{n}</span>
      <span className="opt-label">{label}</span>
    </div>
  );
}

function OptLog({ entries, title, icon = "✦" }) {
  return (
    <div className="opt-log">
      <div className="opt-log-title">{title}</div>
      {entries.map((e, i) => (
        <div key={i} className="opt-log-entry">
          <span className="opt-log-icon">{icon}</span>
          {e}
        </div>
      ))}
    </div>
  );
}
