import React, { useState, useEffect, useRef } from "react";
import cytoscape from "cytoscape";
import cytoscapeDagre from "cytoscape-dagre";

if (!cytoscape._dagreRegistered) {
  try {
    cytoscape.use(cytoscapeDagre);
    cytoscape._dagreRegistered = true;
  } catch (_) {}
}

export default function CFGView({ r, onSelectBlock }) {
  const [selectedBlock, setSelectedBlock] = useState(null);
  const [graphMode, setGraphMode] = useState("cfg"); // "cfg" | "domtree"
  const containerRef = useRef(null);
  const cyRef = useRef(null);

  const cfg = r?.cfg;
  const ssa = r?.ssa;

  useEffect(() => {
    if (!cfg || !containerRef.current) return;

    if (cyRef.current) {
      cyRef.current.destroy();
      cyRef.current = null;
    }

    let elements = [];

    if (graphMode === "cfg") {
      const { nodes, edges } = cfg;
      let refinedEdges = [...edges];
      const refinedNodes = [];

      nodes.forEach((n) => {
        if (n.kind === "BLOCK" && (!n.statements || n.statements.length === 0)) {
          const inEdges = refinedEdges.filter((e) => String(e.to) === String(n.id));
          const outEdges = refinedEdges.filter((e) => String(e.from) === String(n.id));
          refinedEdges = refinedEdges.filter(
            (e) => String(e.to) !== String(n.id) && String(e.from) !== String(n.id)
          );
          inEdges.forEach((ie) =>
            outEdges.forEach((oe) =>
              refinedEdges.push({ from: ie.from, to: oe.to, label: ie.label || oe.label })
            )
          );
        } else {
          refinedNodes.push(n);
        }
      });

      elements = [
        ...refinedNodes.map((n) => ({
          data: {
            id: String(n.id),
            label: cfgLabel(n),
            kind: n.kind,
            blockId: n.id,
          },
        })),
        ...refinedEdges.map((e, i) => ({
          data: {
            id: `e${i}`,
            source: String(e.from),
            target: String(e.to),
            label: e.label || "",
          },
        })),
      ];
    } else {
      // Dominator Tree Mode
      const idomMap = ssa?.idom || {};
      const blockIds = Object.keys(idomMap).map(Number).sort((a, b) => a - b);

      blockIds.forEach((bId) => {
        elements.push({
          data: {
            id: `dom_${bId}`,
            label: `Block B${bId}\nidom: ${idomMap[bId] >= 0 ? `B${idomMap[bId]}` : "ENTRY"}`,
            kind: "BLOCK",
            blockId: bId,
          },
        });

        const parentId = idomMap[bId];
        if (parentId !== undefined && parentId >= 0) {
          elements.push({
            data: {
              id: `dom_edge_${parentId}_${bId}`,
              source: `dom_${parentId}`,
              target: `dom_${bId}`,
              label: "dominates",
            },
          });
        }
      });
    }

    const cy = cytoscape({
      container: containerRef.current,
      elements,
      style: [
        {
          selector: "node",
          style: {
            width: "label",
            height: "label",
            padding: "16px 20px",
            label: "data(label)",
            "text-valign": "center",
            "text-halign": "center",
            "text-wrap": "wrap",
            "text-max-width": "180px",
            "font-family": "JetBrains Mono, Consolas, monospace",
            "font-size": "11px",
            "line-height": 1.45,
            shape: "roundrectangle",
            "background-color": "#121124",
            "border-color": "#2c2a4a",
            "border-width": 1.5,
            color: "#c8c8e0",
            "transition-property": "border-color, background-color, box-shadow",
            "transition-duration": "0.18s",
          },
        },
        {
          selector: "node[kind='ENTRY']",
          style: {
            "background-color": "#0c0c24",
            "border-color": "#818cf8",
            "border-width": 2,
            color: "#a5b4fc",
            "font-weight": "bold",
          },
        },
        {
          selector: "node[kind='EXIT']",
          style: {
            "background-color": "#071a10",
            "border-color": "#4ade80",
            "border-width": 2,
            color: "#86efac",
            "font-weight": "bold",
          },
        },
        {
          selector: "node[kind='FOR_CONDITION'], node[kind='IF_CONDITION'], node[kind='WHILE_CONDITION']",
          style: {
            shape: "diamond",
            "background-color": "#1c1602",
            "border-color": "#fbbf24",
            "border-width": 2,
            color: "#fde68a",
            padding: "24px 22px",
          },
        },
        {
          selector: ".highlight-selected",
          style: {
            "border-color": "#38bdf8",
            "border-width": 3,
            "background-color": "#0c2340",
            color: "#ffffff",
            "font-weight": "bold",
          },
        },
        {
          selector: ".highlight-idom",
          style: {
            "border-color": "#c084fc",
            "border-width": 2.5,
            "background-color": "#221138",
            color: "#f3e8ff",
          },
        },
        {
          selector: ".highlight-pred",
          style: {
            "border-color": "#4ade80",
            "border-width": 2,
            "background-color": "#082113",
            color: "#86efac",
          },
        },
        {
          selector: ".highlight-succ",
          style: {
            "border-color": "#60a5fa",
            "border-width": 2,
            "background-color": "#0d1b38",
            color: "#93c5fd",
          },
        },
        {
          selector: "edge",
          style: {
            width: 2,
            "line-color": "#312e52",
            "target-arrow-color": "#312e52",
            "target-arrow-shape": "triangle",
            "curve-style": "bezier",
            "font-size": "10px",
            "font-family": "JetBrains Mono, monospace",
            color: "#64748b",
            label: "data(label)",
            "text-background-color": "#080812",
            "text-background-opacity": 0.9,
            "text-background-padding": "3px",
            "text-rotation": "autorotate",
          },
        },
        {
          selector: "edge[label='loop']",
          style: {
            "line-color": "#fbbf24",
            "target-arrow-color": "#fbbf24",
            "line-style": "dashed",
            color: "#fbbf24",
          },
        },
        {
          selector: "edge[label='yes'], edge[label='true']",
          style: {
            "line-color": "#4ade80",
            "target-arrow-color": "#4ade80",
            color: "#4ade80",
          },
        },
        {
          selector: "edge[label='no'], edge[label='false']",
          style: {
            "line-color": "#f87171",
            "target-arrow-color": "#f87171",
            color: "#f87171",
          },
        },
      ],
      layout: {
        name: "dagre",
        rankDir: "TB",
        nodeSep: 60,
        rankSep: 65,
        padding: 30,
        animate: false,
      },
      userZoomingEnabled: true,
      userPanningEnabled: true,
      boxSelectionEnabled: false,
    });

    cy.on("tap", "node", (evt) => {
      const node = evt.target;
      const bId = node.data("blockId");
      setSelectedBlock(bId);
      if (onSelectBlock) onSelectBlock(bId);
      highlightRelations(cy, node, bId, ssa);
    });

    cy.ready(() => {
      cy.nodes().forEach((n) => n.style({ width: "label", height: "label" }));
      cy.layout({ name: "dagre", rankDir: "TB", nodeSep: 60, rankSep: 65, padding: 30, animate: false }).run();
      cy.fit(cy.elements(), 32);
    });

    cyRef.current = cy;

    return () => {
      if (cyRef.current) {
        cyRef.current.destroy();
        cyRef.current = null;
      }
    };
  }, [cfg, ssa, graphMode]);

  function highlightRelations(cy, node, bId, ssaData) {
    cy.elements().removeClass("highlight-selected highlight-idom highlight-pred highlight-succ");
    node.addClass("highlight-selected");

    // Predecessors & Successors
    node.incomers("node").addClass("highlight-pred");
    node.outgoers("node").addClass("highlight-succ");

    // Immediate Dominator
    const idomId = ssaData?.idom?.[bId];
    if (idomId !== undefined && idomId >= 0) {
      const idomNode = cy.$(`node[blockId = ${idomId}]`);
      idomNode.addClass("highlight-idom");
    }
  }

  if (!cfg) {
    return (
      <div className="rp-empty">
        <span className="rp-empty-icon">⬡</span>
        <p>No Control Flow Graph available.</p>
      </div>
    );
  }

  const selectedDf = ssa?.domFrontier?.[selectedBlock] || [];
  const selectedIdom = ssa?.idom?.[selectedBlock];

  return (
    <div className="cfg-wrapper-box">
      {/* CFG Header Controls */}
      <div className="cfg-toolbar">
        <div className="cfg-view-toggle">
          <button
            className={`cfg-toggle-btn ${graphMode === "cfg" ? "on" : ""}`}
            onClick={() => setGraphMode("cfg")}
          >
            ⬡ Control Flow Graph
          </button>
          <button
            className={`cfg-toggle-btn ${graphMode === "domtree" ? "on" : ""}`}
            onClick={() => setGraphMode("domtree")}
          >
            🌲 Dominator Tree
          </button>
        </div>

        <div className="cfg-legend-items">
          <span className="cfg-ld cfg-ld-entry" /> ENTRY
          <span className="cfg-ld cfg-ld-block" /> BLOCK
          <span className="cfg-ld cfg-ld-for" /> COND / LOOP
          <span className="cfg-ld cfg-ld-exit" /> EXIT
        </div>

        <button
          className="btn btn-ghost cfg-fit-btn"
          onClick={() => cyRef.current?.fit(cyRef.current.elements(), 30)}
        >
          🔍 Fit
        </button>
      </div>

      {/* Selected Block Dominator / Relation Card */}
      {selectedBlock !== null && (
        <div className="cfg-relations-banner">
          <span className="cfg-rel-title">
            Active Block: <strong>B{selectedBlock}</strong>
          </span>
          <span className="cfg-rel-chip chip-idom">
            Immediate Dominator: <strong>{selectedIdom >= 0 ? `B${selectedIdom}` : "ENTRY"}</strong>
          </span>
          <span className="cfg-rel-chip chip-df">
            Dominance Frontier: <strong>{selectedDf.length > 0 ? selectedDf.map((b) => `B${b}`).join(", ") : "∅"}</strong>
          </span>
          <span className="cfg-rel-help">Highlighted: Green = Predecessors · Blue = Successors · Purple = idom</span>
        </div>
      )}

      {/* Cytoscape Canvas */}
      <div ref={containerRef} className="cfg-canvas-container" />
    </div>
  );
}

function cfgLabel(n) {
  if (n.kind === "ENTRY") return "ENTRY";
  if (n.kind === "EXIT") return "EXIT";
  if (n.kind === "FOR_CONDITION") return (n.statements?.[0] || "for …").replace(/^for /, "⟳ for ");
  if (n.kind === "IF_CONDITION")
    return (n.statements?.[0] || "if …").replace(/^if /, "⬦ if ").replace(/^elif /, "⬦ elif ");
  if (n.kind === "WHILE_CONDITION") return (n.statements?.[0] || "while …").replace(/^while /, "⟳ while ");
  const stmts = n.statements || [];
  return stmts.map((s) => (s.length > 26 ? s.slice(0, 24) + "…" : s)).join("\n\n");
}
