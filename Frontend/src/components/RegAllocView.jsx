import React, { useState, useEffect, useRef } from "react";
import cytoscape from "cytoscape";
import cytoscapeDagre from "cytoscape-dagre";

if (!cytoscape._dagreRegistered) {
  try {
    cytoscape.use(cytoscapeDagre);
    cytoscape._dagreRegistered = true;
  } catch (_) {}
}

const REGISTER_COLORS = {
  "%rax": "#4ade80",
  "%r10": "#38bdf8",
  "%rdx": "#a78bfa",
  "%rbx": "#fb923c",
  "%rcx": "#f472b6",
  "%rsi": "#fbbf24",
  "%rdi": "#2dd4bf",
  "%r8": "#818cf8",
  "%r9": "#f87171",
  "SPILL": "#ef4444",
};

export default function RegAllocView({ r, activeVar, onSelectVar, hoveredRegister, setHoveredRegister }) {
  const ra = r?.registerAllocation;
  const tac = r?.tacOptimized || r?.tac || [];

  const [activeTab, setActiveTab] = useState("graph"); // "graph" | "ranges" | "coloring"
  const [animStep, setAnimStep] = useState(0);
  const [isPlaying, setIsPlaying] = useState(false);

  const cyRef = useRef(null);
  const containerRef = useRef(null);

  const colored = Object.entries(ra?.registerOf || {});
  const spilled = ra?.spilled || [];
  const logEntries = ra?.log || [];

  // Cytoscape Interference Graph
  useEffect(() => {
    if (!ra || !containerRef.current || activeTab !== "graph") return;

    if (cyRef.current) {
      cyRef.current.destroy();
      cyRef.current = null;
    }

    const nodes = (ra.graph?.nodes || []).map((n) => {
      const reg = ra.registerOf?.[n];
      const isSpill = !reg;
      const isHovered = hoveredRegister && reg === hoveredRegister;
      const isTarget = activeVar && n.toLowerCase() === activeVar.toLowerCase();

      return {
        data: {
          id: n,
          label: `${n}\n${reg || "SPILL"}`,
          register: reg || "SPILL",
          spilled: isSpill,
          isHovered: !!isHovered,
          isTarget: !!isTarget,
        },
      };
    });

    const edges = (ra.graph?.edges || []).map((e, i) => ({
      data: { id: `e${i}`, source: e.a, target: e.b },
    }));

    const cy = cytoscape({
      container: containerRef.current,
      elements: [...nodes, ...edges],
      layout: {
        name: "dagre",
        rankDir: "LR",
        nodeSep: 35,
        rankSep: 65,
        padding: 24,
      },
      style: [
        {
          selector: "node",
          style: {
            label: "data(label)",
            "text-wrap": "wrap",
            "text-valign": "center",
            "text-halign": "center",
            "font-size": 11,
            "font-family": "JetBrains Mono, Consolas, monospace",
            color: "#080b12",
            "background-color": "#4ade80",
            width: 64,
            height: 44,
            shape: "round-rectangle",
            "border-width": 2,
            "border-color": "#1f2937",
            "transition-property": "transform, border-color, background-color, box-shadow",
            "transition-duration": "0.18s",
          },
        },
        {
          selector: "node[?spilled]",
          style: {
            "background-color": "#f87171",
            color: "#1f2937",
          },
        },
        {
          selector: "node[?isHovered]",
          style: {
            "border-color": "#fbbf24",
            "border-width": 3.5,
            "background-color": "#fef08a",
            color: "#000000",
            "font-weight": "bold",
          },
        },
        {
          selector: "node[?isTarget]",
          style: {
            "border-color": "#38bdf8",
            "border-width": 3.5,
            "font-weight": "bold",
          },
        },
        {
          selector: "edge",
          style: {
            width: 2,
            "line-color": "#475569",
            "curve-style": "bezier",
          },
        },
      ],
    });

    cy.on("tap", "node", (evt) => {
      const v = evt.target.id();
      if (onSelectVar) onSelectVar(v);
    });

    cy.ready(() => {
      cy.fit(cy.elements(), 30);
    });

    cyRef.current = cy;

    return () => {
      if (cyRef.current) {
        cyRef.current.destroy();
        cyRef.current = null;
      }
    };
  }, [ra, activeTab, hoveredRegister, activeVar]);

  // Compute Live Ranges per Variable across TAC lines
  const liveRanges = React.useMemo(() => {
    if (!tac.length) return [];
    const ranges = new Map();

    tac.forEach((line, lineIdx) => {
      const tokens = line.match(/\b[a-zA-Z_]\w*\b/g) || [];
      tokens.forEach((t) => {
        if (["goto", "if", "ifFalse", "print", "param", "call", "return"].includes(t)) return;
        if (!ranges.has(t)) {
          ranges.set(t, { start: lineIdx, end: lineIdx, name: t });
        } else {
          const cur = ranges.get(t);
          cur.end = lineIdx;
        }
      });
    });

    return Array.from(ranges.values());
  }, [tac]);

  // Play animation for graph coloring
  useEffect(() => {
    if (!isPlaying) return;
    const interval = setInterval(() => {
      setAnimStep((prev) => {
        if (prev >= logEntries.length - 1) {
          setIsPlaying(false);
          return prev;
        }
        return prev + 1;
      });
    }, 1200);
    return () => clearInterval(interval);
  }, [isPlaying, logEntries.length]);

  if (!ra) {
    return (
      <div className="rp-empty">
        <span className="rp-empty-icon">◈</span>
        <p>No register allocation data available.</p>
      </div>
    );
  }

  return (
    <div className="analysis-wrap">
      {/* Top Header & Tabs */}
      <div className="ra-top-bar">
        <div className="opt-stats">
          <Stat n={ra.graph?.nodes?.length || 0} label="Variables" />
          <Stat n={ra.graph?.edges?.length || 0} label="Interferences" />
          <Stat n={colored.length} label="Colored in Registers" color="#4ade80" />
          <Stat n={spilled.length} label="Spilled to Stack" color={spilled.length > 0 ? "#f87171" : "#94a3b8"} />
        </div>

        <div className="ra-view-tabs">
          <button
            className={`ra-tab-btn ${activeTab === "graph" ? "on" : ""}`}
            onClick={() => setActiveTab("graph")}
          >
            ◈ Interference Graph
          </button>
          <button
            className={`ra-tab-btn ${activeTab === "ranges" ? "on" : ""}`}
            onClick={() => setActiveTab("ranges")}
          >
            📈 Variable Live Ranges
          </button>
          <button
            className={`ra-tab-btn ${activeTab === "coloring" ? "on" : ""}`}
            onClick={() => setActiveTab("coloring")}
          >
            🎨 Animate Graph Coloring
          </button>
        </div>
      </div>

      {/* Register Palette Strip (Hover to highlight all assembly instructions and graph nodes) */}
      <div className="ra-palette-bar">
        <span className="ra-palette-title">Hardware Register Palette (Hover to highlight):</span>
        <div className="ra-registers-row">
          {["%rax", "%r10", "%rdx", "%rbx", "%rcx", "%rsi", "%rdi", "%r8", "%r9"].map((reg) => {
            const isHovered = hoveredRegister === reg;
            return (
              <span
                key={reg}
                className={`ra-reg-badge ${isHovered ? "ra-reg-badge-active" : ""}`}
                style={{
                  "--reg-color": REGISTER_COLORS[reg] || "#4ade80",
                  borderColor: isHovered ? "#fff" : "transparent",
                }}
                onMouseEnter={() => setHoveredRegister?.(reg)}
                onMouseLeave={() => setHoveredRegister?.(null)}
              >
                <i className="ra-reg-dot" style={{ backgroundColor: REGISTER_COLORS[reg] || "#4ade80" }} />
                {reg}
              </span>
            );
          })}
        </div>
      </div>

      {/* TAB 1: Interference Graph */}
      {activeTab === "graph" && (
        <div className="ra-graph-section">
          <div className="cfg-wrap">
            <div className="cfg-legend">
              <span><i className="dot" style={{ background: "#4ade80" }} /> Assigned Register</span>
              <span><i className="dot" style={{ background: "#f87171" }} /> Spilled Memory Slot</span>
              <span style={{ marginLeft: "auto", fontSize: 11, color: "var(--dim)" }}>
                Click node to track variable across all stages
              </span>
            </div>
            <div ref={containerRef} className="cfg-container" style={{ height: 350 }} />
          </div>

          <p className="sec-label" style={{ marginTop: 20 }}>Variable → Hardware Register Mapping</p>
          <div className="regalloc-grid">
            {colored.map(([v, reg]) => {
              const isTarget = activeVar && v.toLowerCase() === activeVar.toLowerCase();
              return (
                <div
                  key={v}
                  className={`regalloc-cell regalloc-ok ${isTarget ? "regalloc-target" : ""}`}
                  onClick={() => onSelectVar && onSelectVar(v)}
                >
                  <span className="regalloc-var">{v}</span>
                  <span className="regalloc-arrow">→</span>
                  <span className="regalloc-reg" style={{ color: REGISTER_COLORS[reg] || "#4ade80" }}>{reg}</span>
                </div>
              );
            })}
            {spilled.map((v) => (
              <div key={v} className="regalloc-cell regalloc-spill" onClick={() => onSelectVar && onSelectVar(v)}>
                <span className="regalloc-var">{v}</span>
                <span className="regalloc-arrow">→</span>
                <span className="regalloc-reg">SPILL</span>
              </div>
            ))}
          </div>

          <OptLog entries={logEntries} title="Chaitin-Briggs Graph Coloring Log (Simplify → Spill → Select)" icon="◈" />
        </div>
      )}

      {/* TAB 2: Variable Live Ranges Timeline */}
      {activeTab === "ranges" && (
        <div className="ra-ranges-section">
          <div className="ra-ranges-header">
            <h3>Variable Liveness Intervals across TAC Instructions</h3>
            <p className="ra-ranges-sub">
              Two variables interfere if and only if their live intervals overlap. Non-overlapping variables safely share the exact same hardware register.
            </p>
          </div>

          <div className="ra-timeline-container">
            <div className="ra-timeline-ruler">
              <span className="ra-ruler-label">TAC Instr #</span>
              {tac.map((_, i) => (
                <span key={i} className="ra-ruler-step">{i + 1}</span>
              ))}
            </div>

            <div className="ra-timeline-tracks">
              {liveRanges.map((lr) => {
                const totalLines = Math.max(1, tac.length);
                const leftPct = (lr.start / totalLines) * 100;
                const widthPct = Math.max(8, ((lr.end - lr.start + 1) / totalLines) * 100);
                const assignedReg = ra.registerOf?.[lr.name] || "SPILL";
                const isTarget = activeVar && lr.name.toLowerCase() === activeVar.toLowerCase();

                return (
                  <div key={lr.name} className="ra-timeline-row">
                    <div className="ra-track-name" onClick={() => onSelectVar && onSelectVar(lr.name)}>
                      <strong>{lr.name}</strong>
                      <span className="ra-track-reg">{assignedReg}</span>
                    </div>

                    <div className="ra-track-bar-wrap">
                      <div
                        className={`ra-range-bar ${isTarget ? "ra-range-target" : ""}`}
                        style={{
                          left: `${leftPct}%`,
                          width: `${widthPct}%`,
                          backgroundColor: REGISTER_COLORS[assignedReg] || "#4ade80",
                        }}
                      >
                        <span className="ra-bar-text">TAC {lr.start + 1} → {lr.end + 1}</span>
                      </div>
                    </div>
                  </div>
                );
              })}
            </div>
          </div>
        </div>
      )}

      {/* TAB 3: Animated Graph Coloring Simulator */}
      {activeTab === "coloring" && (
        <div className="ra-anim-section">
          <div className="ra-anim-controls">
            <button className="btn btn-ghost" onClick={() => setAnimStep(Math.max(0, animStep - 1))}>
              ⏮ Prev Step
            </button>
            <button className="btn btn-primary" onClick={() => setIsPlaying(!isPlaying)}>
              {isPlaying ? "⏸ Pause" : "▶ Play Animation"}
            </button>
            <button className="btn btn-ghost" onClick={() => setAnimStep(Math.min(logEntries.length - 1, animStep + 1))}>
              Next Step ⏭
            </button>
            <span className="ra-step-counter">
              Step {animStep + 1} of {Math.max(1, logEntries.length)}
            </span>
          </div>

          <div className="ra-step-card">
            <div className="ra-step-badge">Pass {animStep + 1}</div>
            <div className="ra-step-content">
              {logEntries[animStep] || "Chaitin-Briggs graph coloring: push low degree nodes to stack (< K=16), then pop and assign registers."}
            </div>
          </div>

          <div className="ra-stack-visualizer">
            <div className="ra-stack-title">Simplification Stack (Top = Popped First for Color Assignment)</div>
            <div className="ra-stack-chips">
              {colored.slice(0, animStep + 1).map(([v, reg], i) => (
                <div key={v} className="ra-stack-chip">
                  <span className="ra-stack-idx">#{i + 1}</span>
                  <span className="ra-stack-var">{v}</span>
                  <span className="ra-stack-arrow">→</span>
                  <span className="ra-stack-reg" style={{ color: REGISTER_COLORS[reg] || "#4ade80" }}>{reg}</span>
                </div>
              ))}
            </div>
          </div>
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
