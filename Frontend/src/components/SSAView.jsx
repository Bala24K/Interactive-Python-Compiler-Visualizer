import React from "react";

export default function SSAView({ r, activeVar, onSelectVar }) {
  const ssa = r?.ssa;

  if (!ssa || !ssa.blocks?.length) {
    return (
      <div className="rp-empty">
        <span className="rp-empty-icon">Φ</span>
        <p>No SSA form available.</p>
      </div>
    );
  }

  const totalPhis = ssa.blocks.reduce((s, b) => s + (b.phis?.length || 0), 0);

  return (
    <div className="analysis-wrap">
      {/* Top Stats */}
      <div className="opt-stats">
        <Stat n={ssa.blocks.length} label="SSA Basic Blocks" />
        <Stat n={totalPhis} label="Phi Functions" color={totalPhis > 0 ? "var(--green)" : "var(--muted)"} />
        <Stat n="Cytron et al." label="Placement Algorithm" />
      </div>

      {/* Educational SSA Banner */}
      {totalPhis === 0 ? (
        <div className="ssa-expl-card ssa-expl-no-joins">
          <div className="ssa-expl-header">
            <span className="ssa-expl-icon">✨</span>
            <div className="ssa-expl-title">No control-flow joins detected. φ-functions not required.</div>
          </div>
          <p className="ssa-expl-body">
            In Static Single Assignment (SSA) form, a <strong>φ-function (phi-node)</strong> is inserted at control-flow convergence points (join points in the dominance frontier $DF(B)$) where two or more distinct reaching definitions of a variable merge together. Because the current program flows straight through without branching joins, every variable has exactly one static definition that unambiguously dominates all subsequent uses.
          </p>
        </div>
      ) : (
        <div className="ssa-expl-card ssa-expl-joins">
          <div className="ssa-expl-header">
            <span className="ssa-expl-icon">Φ</span>
            <div className="ssa-expl-title">{totalPhis} φ-Function Join Points Placed in Dominance Frontiers</div>
          </div>
          <p className="ssa-expl-body">
            Multiple definition paths merge at control-flow join points. φ-functions select the correct runtime value based on the incoming execution predecessor block.
          </p>
        </div>
      )}

      {/* SSA Construction Log */}
      <OptLog entries={ssa.log || []} title="SSA Dominance Frontier &amp; Variable Renaming Log" icon="Φ" />

      {/* SSA Renamed Basic Blocks */}
      <p className="sec-label" style={{ marginTop: 20 }}>SSA Renamed Basic Blocks &amp; Operands</p>
      <div className="block-list">
        {ssa.blocks.map((b) => (
          <div key={b.id} className="block-card">
            <div className="block-card-head">
              <span className="block-id">Block B{b.id}</span>
              {ssa.idom?.[b.id] >= 0 && (
                <span className="block-meta">Immediate Dominator: B{ssa.idom[b.id]}</span>
              )}
              {ssa.domFrontier?.[b.id]?.length > 0 && (
                <span className="block-meta">
                  Dominance Frontier: {ssa.domFrontier[b.id].map((x) => `B${x}`).join(", ")}
                </span>
              )}
            </div>

            {/* Placed Phi Nodes */}
            {b.phis?.length > 0 && (
              <div className="phi-list">
                {b.phis.map((phi, i) => (
                  <div key={i} className="phi-line">
                    <span className="phi-dest">{phi.ssaName}</span>
                    <span className="phi-eq"> = φ(</span>
                    {Object.entries(phi.operands || {}).map(([pred, name], j, arr) => (
                      <span key={pred}>
                        <span className="phi-pred">B{pred}</span>:<span className="phi-val">{name}</span>
                        {j < arr.length - 1 ? ", " : ""}
                      </span>
                    ))}
                    <span className="phi-eq">)</span>
                  </div>
                ))}
              </div>
            )}

            {/* SSA Renamed Instructions */}
            <div className="tac-listing block-listing">
              {(b.instrText || []).map((ln, i) => {
                const isTarget = activeVar && ln.toLowerCase().includes(activeVar.toLowerCase());
                return (
                  <div key={i} className={`tac-line ${isTarget ? "tac-line-target" : ""}`}>
                    <span className="tac-num">{i + 1}</span>
                    <span className="tac-text">{ln}</span>
                  </div>
                );
              })}
            </div>
          </div>
        ))}
      </div>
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

function OptLog({ entries, title, icon = "✦" }) {
  return (
    <div className="opt-log">
      <div className="opt-log-title">{title}</div>
      {entries.map((e, i) => (
        <div key={i} className="opt-log-entry">
          <span className="opt-log-icon">{icon}</span>{e}
        </div>
      ))}
    </div>
  );
}
