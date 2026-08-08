import { useState, useEffect, useRef } from "react";
import cytoscape from "cytoscape";
import cytoscapeDagre from "cytoscape-dagre";

// Ensure cytoscape uses dagre extension
if (!cytoscape._dagreRegistered) {
  try {
    cytoscape.use(cytoscapeDagre);
    cytoscape._dagreRegistered = true;
  } catch (_) {}
}

/**
 * Transforms raw AST into a clean hierarchical tree node structure
 * with full decomposition:
 * Program -> Assignment -> Identifier(give), IntLiteral(100)
 *            PrintStatement -> StringLiteral("I love futa")
 *            PrintStatement -> BinaryExpression(-) -> Identifier(give), Identifier(take)
 */
export function astToTreeNodes(node, parentId = "") {
  if (!node) return null;
  const idGen = (type, suffix = "") => `${parentId ? parentId + "_" : ""}${type}_${suffix}_${Math.random().toString(36).slice(2, 7)}`;

  switch (node.nodeType) {
    case "Program": {
      const stmts = (node.statements || []).map((s, i) => astToTreeNodes(s, `s${i}`)).filter(Boolean);
      return {
        id: "prog",
        name: "Program",
        type: "Program",
        meta: `${stmts.length} statement${stmts.length === 1 ? "" : "s"}`,
        line: 1,
        children: stmts,
      };
    }

    case "AssignStmt": {
      const opSymbol = { ASSIGN: "=", PLUS_ASSIGN: "+=", MINUS_ASSIGN: "-=" }[node.op] || "=";
      const identNode = {
        id: idGen("ident", node.ident),
        name: `Identifier(${node.ident})`,
        type: "Identifier",
        meta: `var: ${node.ident} · ln ${node.line}`,
        line: node.line,
        variable: node.ident,
        children: [],
      };
      const exprNode = astToTreeNodes(node.expr, `expr_${node.ident}`);
      return {
        id: idGen("assign", node.ident),
        name: `Assignment`,
        type: "Assignment",
        meta: `op: ${opSymbol} · ln ${node.line}`,
        line: node.line,
        variable: node.ident,
        children: [identNode, exprNode].filter(Boolean),
      };
    }

    case "PrintStmt": {
      const args = (node.args || []).map((arg, i) => astToTreeNodes(arg, `arg${i}`)).filter(Boolean);
      return {
        id: idGen("print", node.line),
        name: "PrintStatement",
        type: "PrintStatement",
        meta: `${args.length} argument${args.length === 1 ? "" : "s"} · ln ${node.line}`,
        line: node.line,
        children: args,
      };
    }

    case "BinOp": {
      const left = astToTreeNodes(node.left, "left");
      const right = astToTreeNodes(node.right, "right");
      return {
        id: idGen("binop", node.op),
        name: `BinaryExpression(${node.op})`,
        type: "BinaryExpression",
        meta: `op: ${node.op} · ln ${node.line}`,
        line: node.line,
        children: [left, right].filter(Boolean),
      };
    }

    case "Ident": {
      return {
        id: idGen("ident", node.name),
        name: `Identifier(${node.name})`,
        type: "Identifier",
        meta: `ln ${node.line}`,
        line: node.line,
        variable: node.name,
        children: [],
      };
    }

    case "Literal": {
      const typeName =
        node.varType === "INT" ? "IntLiteral" :
        node.varType === "FLOAT" ? "FloatLiteral" :
        node.varType === "STRING" ? "StringLiteral" :
        node.varType === "BOOL" ? "BoolLiteral" : "Literal";

      const formattedVal = node.varType === "STRING" && !node.rawValue.startsWith("\"") && !node.rawValue.startsWith("'")
        ? `"${node.rawValue}"`
        : node.rawValue;

      return {
        id: idGen("lit", node.varType),
        name: `${typeName}(${formattedVal})`,
        type: typeName,
        meta: `${node.varType || "LIT"} · ln ${node.line}`,
        line: node.line,
        children: [],
      };
    }

    case "Range": {
      const args = (node.args || []).map((a, i) => astToTreeNodes(a, `rarg${i}`)).filter(Boolean);
      return {
        id: idGen("range", node.line),
        name: "RangeExpression",
        type: "RangeExpression",
        meta: `ln ${node.line}`,
        line: node.line,
        children: args,
      };
    }

    case "ForStmt": {
      const varNode = {
        id: idGen("forvar", node.loopVar),
        name: `Identifier(${node.loopVar})`,
        type: "Identifier",
        meta: `loop var · ln ${node.line}`,
        line: node.line,
        variable: node.loopVar,
        children: [],
      };
      const iter = astToTreeNodes(node.iterable, "iter");
      const body = (node.body || []).map((s, i) => astToTreeNodes(s, `fbody${i}`)).filter(Boolean);
      return {
        id: idGen("for", node.line),
        name: `ForStatement`,
        type: "ForStatement",
        meta: `var: ${node.loopVar} · ln ${node.line}`,
        line: node.line,
        variable: node.loopVar,
        children: [varNode, iter, ...body].filter(Boolean),
      };
    }

    case "WhileStmt": {
      const cond = astToTreeNodes(node.condition, "wcond");
      const body = (node.body || []).map((s, i) => astToTreeNodes(s, `wbody${i}`)).filter(Boolean);
      return {
        id: idGen("while", node.line),
        name: "WhileStatement",
        type: "WhileStatement",
        meta: `ln ${node.line}`,
        line: node.line,
        children: [cond, ...body].filter(Boolean),
      };
    }

    case "IfStmt": {
      const cond = astToTreeNodes(node.condition, "ifcond");
      const body = (node.body || []).map((s, i) => astToTreeNodes(s, `ifbody${i}`)).filter(Boolean);
      const elifs = (node.elifs || []).map((s, i) => astToTreeNodes(s, `elif${i}`)).filter(Boolean);
      const elseSt = node.elseStmt ? astToTreeNodes(node.elseStmt, "ifelse") : null;
      return {
        id: idGen("if", node.line),
        name: "IfStatement",
        type: "IfStatement",
        meta: `ln ${node.line}`,
        line: node.line,
        children: [cond, ...body, ...elifs, elseSt].filter(Boolean),
      };
    }

    case "ElifStmt": {
      const cond = astToTreeNodes(node.condition, "elifcond");
      const body = (node.body || []).map((s, i) => astToTreeNodes(s, `elifbody${i}`)).filter(Boolean);
      return {
        id: idGen("elif", node.line),
        name: "ElifStatement",
        type: "ElifStatement",
        meta: `ln ${node.line}`,
        line: node.line,
        children: [cond, ...body].filter(Boolean),
      };
    }

    case "ElseStmt": {
      const body = (node.body || []).map((s, i) => astToTreeNodes(s, `elsebody${i}`)).filter(Boolean);
      return {
        id: idGen("else", node.line),
        name: "ElseStatement",
        type: "ElseStatement",
        meta: `ln ${node.line}`,
        line: node.line,
        children: body,
      };
    }

    case "ListLit": {
      const elems = (node.elements || []).map((e, i) => astToTreeNodes(e, `elem${i}`)).filter(Boolean);
      return {
        id: idGen("list", node.line),
        name: "ListLiteral",
        type: "ListLiteral",
        meta: `[${elems.length} items] · ln ${node.line}`,
        line: node.line,
        children: elems,
      };
    }

    case "Index": {
      const base = astToTreeNodes(node.base, "idxbase");
      const idx = astToTreeNodes(node.index, "idxnum");
      return {
        id: idGen("index", node.line),
        name: "IndexExpression",
        type: "IndexExpression",
        meta: `ln ${node.line}`,
        line: node.line,
        children: [base, idx].filter(Boolean),
      };
    }

    case "ExprStmt": {
      const expr = astToTreeNodes(node.expr, "exprstmt");
      return {
        id: idGen("exprstmt", node.line),
        name: "ExprStatement",
        type: "ExprStatement",
        meta: `ln ${node.line}`,
        line: node.line,
        children: [expr].filter(Boolean),
      };
    }

    default:
      return {
        id: idGen("node", node.nodeType || "unknown"),
        name: node.nodeType || "Node",
        type: node.nodeType || "Node",
        meta: node.line ? `ln ${node.line}` : "",
        line: node.line || 1,
        children: [],
      };
  }
}

/**
 * Generates the clean ASCII tree representation requested:
 * Program
 * ├── Assignment
 * │   ├── Identifier(give)
 * │   └── IntLiteral(100)
 * │
 * ├── Assignment
 * │   ├── Identifier(take)
 * │   └── IntLiteral(33)
 * ...
 */
export function renderAsciiTree(node, prefix = "", isLast = true, isRoot = true) {
  if (!node) return "";
  let out = "";
  if (isRoot) {
    out += node.name + "\n";
  } else {
    out += prefix + (isLast ? "└── " : "├── ") + node.name + "\n";
  }

  const childPrefix = isRoot ? "" : prefix + (isLast ? "    " : "│   ");
  const children = node.children || [];
  children.forEach((child, i) => {
    const isChildLast = i === children.length - 1;
    if (isRoot && i > 0) {
      out += "│\n";
    }
    out += renderAsciiTree(child, childPrefix, isChildLast, false);
  });
  return out;
}

/**
 * Count total nodes and calculate depth
 */
function getTreeStats(node) {
  if (!node) return { count: 0, depth: 0, leafCount: 0 };
  let count = 1;
  let maxChildDepth = 0;
  let leafCount = node.children && node.children.length === 0 ? 1 : 0;

  for (const child of node.children || []) {
    const childStats = getTreeStats(child);
    count += childStats.count;
    leafCount += childStats.leafCount;
    if (childStats.depth > maxChildDepth) {
      maxChildDepth = childStats.depth;
    }
  }
  return { count, depth: maxChildDepth + 1, leafCount };
}

export default function ASTView({ r, activeVar, onSelectVar }) {
  const [viewMode, setViewMode] = useState("both"); // "both" | "graph" | "tree"
  const [copied, setCopied] = useState(false);
  const [searchQuery, setSearchQuery] = useState("");
  const [collapsedNodes, setCollapsedNodes] = useState(new Set());

  const containerRef = useRef(null);
  const cyRef = useRef(null);

  const treeRoot = useRef(null);
  treeRoot.current = r?.ast ? astToTreeNodes(r.ast) : null;

  const stats = treeRoot.current ? getTreeStats(treeRoot.current) : { count: 0, depth: 0, leafCount: 0 };
  const asciiTree = treeRoot.current ? renderAsciiTree(treeRoot.current) : "";

  const handleCopy = () => {
    if (!asciiTree) return;
    navigator.clipboard.writeText(asciiTree);
    setCopied(true);
    setTimeout(() => setCopied(false), 1800);
  };

  const toggleCollapse = (id) => {
    setCollapsedNodes((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  };

  const expandAll = () => setCollapsedNodes(new Set());
  const collapseAll = () => {
    const allIds = new Set();
    function collect(n) {
      if (n.children?.length > 0) {
        allIds.add(n.id);
        n.children.forEach(collect);
      }
    }
    if (treeRoot.current) collect(treeRoot.current);
    setCollapsedNodes(allIds);
  };

  // Cytoscape Visual Graph Effect
  useEffect(() => {
    if (!treeRoot.current || !containerRef.current || viewMode === "tree") return;

    if (cyRef.current) {
      cyRef.current.destroy();
      cyRef.current = null;
    }

    const nodes = [];
    const edges = [];

    function traverse(n, parentId = null) {
      if (!n) return;
      const isTargetVar = activeVar && n.variable && n.variable.toLowerCase() === activeVar.toLowerCase();

      let label = n.name;
      if (n.meta && n.type !== "Program") {
        label += `\n${n.meta}`;
      }

      nodes.push({
        data: {
          id: n.id,
          label: label,
          nodeType: n.type,
          variable: n.variable || "",
          isTargetVar: !!isTargetVar,
        },
      });

      if (parentId) {
        edges.push({
          data: {
            id: `e_${parentId}_${n.id}`,
            source: parentId,
            target: n.id,
          },
        });
      }

      (n.children || []).forEach((c) => traverse(c, n.id));
    }

    traverse(treeRoot.current);

    const cy = cytoscape({
      container: containerRef.current,
      elements: [...nodes, ...edges],
      style: [
        {
          selector: "node",
          style: {
            width: "label",
            height: "label",
            padding: "12px 18px",
            label: "data(label)",
            "text-valign": "center",
            "text-halign": "center",
            "text-wrap": "wrap",
            "font-family": "JetBrains Mono, Consolas, monospace",
            "font-size": "11px",
            "line-height": 1.45,
            shape: "roundrectangle",
            "background-color": "#121124",
            "border-color": "#2c2a4a",
            "border-width": 1.5,
            color: "#e2e8f0",
            "transition-property": "border-color, background-color, box-shadow",
            "transition-duration": "0.2s",
          },
        },
        {
          selector: "node[nodeType = 'Program']",
          style: {
            "background-color": "#0d0c26",
            "border-color": "#818cf8",
            "border-width": 2,
            color: "#c7d2fe",
            "font-weight": "bold",
            "font-size": "13px",
          },
        },
        {
          selector: "node[nodeType = 'Assignment']",
          style: {
            "background-color": "#0a192f",
            "border-color": "#38bdf8",
            color: "#7dd3fc",
            "font-weight": "bold",
          },
        },
        {
          selector: "node[nodeType = 'Identifier']",
          style: {
            "background-color": "#071a12",
            "border-color": "#4ade80",
            color: "#86efac",
            "font-family": "JetBrains Mono, monospace",
          },
        },
        {
          selector: "node[nodeType = 'IntLiteral'], node[nodeType = 'FloatLiteral']",
          style: {
            "background-color": "#1f1406",
            "border-color": "#fb923c",
            color: "#fdba74",
          },
        },
        {
          selector: "node[nodeType = 'StringLiteral']",
          style: {
            "background-color": "#091b1f",
            "border-color": "#2dd4bf",
            color: "#99f6e4",
          },
        },
        {
          selector: "node[nodeType = 'PrintStatement']",
          style: {
            "background-color": "#1d1235",
            "border-color": "#c084fc",
            color: "#e9d5ff",
            "font-weight": "600",
          },
        },
        {
          selector: "node[nodeType = 'BinaryExpression']",
          style: {
            "background-color": "#1a0f28",
            "border-color": "#f472b6",
            color: "#fbcfe8",
          },
        },
        {
          selector: "node[nodeType = 'ForStatement'], node[nodeType = 'WhileStatement'], node[nodeType = 'IfStatement'], node[nodeType = 'ElifStatement'], node[nodeType = 'ElseStatement']",
          style: {
            "background-color": "#1f1807",
            "border-color": "#fbbf24",
            color: "#fde68a",
          },
        },
        {
          selector: "node[?isTargetVar]",
          style: {
            "border-color": "#fbbf24",
            "border-width": 3,
            "background-color": "#332400",
            color: "#fffbeb",
            "font-weight": "bold",
          },
        },
        {
          selector: "edge",
          style: {
            width: 2,
            "line-color": "#312e52",
            "target-arrow-color": "#4b4875",
            "target-arrow-shape": "triangle",
            "curve-style": "bezier",
            "arrow-scale": 0.85,
          },
        },
      ],
      layout: {
        name: "dagre",
        rankDir: "TB",
        nodeSep: 35,
        rankSep: 55,
        padding: 24,
        animate: false,
      },
      userZoomingEnabled: true,
      userPanningEnabled: true,
      boxSelectionEnabled: false,
    });

    cy.on("tap", "node", (evt) => {
      const node = evt.target;
      const v = node.data("variable");
      if (v && onSelectVar) {
        onSelectVar(v);
      }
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
  }, [r?.ast, viewMode, activeVar]);

  if (!r?.ast) {
    return (
      <div className="rp-empty">
        <span className="rp-empty-icon">🌲</span>
        <p>No Abstract Syntax Tree generated. Run code to parse.</p>
      </div>
    );
  }

  return (
    <div className="ast-container">
      {/* Top Controls Bar */}
      <div className="ast-toolbar">
        <div className="ast-stats-strip">
          <span className="ast-badge ast-badge-primary">
            <strong>{stats.count}</strong> AST Nodes
          </span>
          <span className="ast-badge">
            Depth <strong>{stats.depth}</strong>
          </span>
          <span className="ast-badge">
            <strong>{stats.leafCount}</strong> Terminals
          </span>
          {activeVar && (
            <span className="ast-badge ast-badge-active" title="Cross-stage tracked variable">
              ✨ Tracking: <strong>{activeVar}</strong>
            </span>
          )}
        </div>

        <div className="ast-actions">
          <div className="ast-view-toggle">
            <button
              className={`ast-toggle-btn ${viewMode === "both" ? "on" : ""}`}
              onClick={() => setViewMode("both")}
              title="Side-by-side Graph and Tree Explorer"
            >
              ◫ Split
            </button>
            <button
              className={`ast-toggle-btn ${viewMode === "graph" ? "on" : ""}`}
              onClick={() => setViewMode("graph")}
              title="Visual DAG Diagram"
            >
              🌲 Graph
            </button>
            <button
              className={`ast-toggle-btn ${viewMode === "tree" ? "on" : ""}`}
              onClick={() => setViewMode("tree")}
              title="Hierarchy Text View"
            >
              📄 Tree
            </button>
          </div>

          <button className="btn btn-ghost ast-btn-sm" onClick={handleCopy} title="Copy ASCII Tree to Clipboard">
            {copied ? "✓ Copied!" : "📋 Copy Tree"}
          </button>

          {viewMode !== "tree" && (
            <button
              className="btn btn-ghost ast-btn-sm"
              onClick={() => cyRef.current?.fit(cyRef.current.elements(), 30)}
              title="Fit Graph in View"
            >
              🔍 Fit
            </button>
          )}
        </div>
      </div>

      {/* Main Content Area */}
      <div className={`ast-content-split view-${viewMode}`}>
        {/* Left: Interactive Tree Explorer / ASCII view */}
        {(viewMode === "both" || viewMode === "tree") && (
          <div className="ast-tree-panel">
            <div className="ast-tree-header">
              <span className="ast-tree-title">Hierarchy Tree Explorer</span>
              <div className="ast-tree-ops">
                <input
                  type="text"
                  placeholder="Filter nodes…"
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  className="ast-search-input"
                />
                <button className="btn btn-ghost ast-tree-icon-btn" onClick={expandAll} title="Expand all">
                  + All
                </button>
                <button className="btn btn-ghost ast-tree-icon-btn" onClick={collapseAll} title="Collapse all">
                  − All
                </button>
              </div>
            </div>

            <div className="ast-tree-scroll">
              <TreeBranch
                node={treeRoot.current}
                collapsedNodes={collapsedNodes}
                onToggle={toggleCollapse}
                activeVar={activeVar}
                onSelectVar={onSelectVar}
                searchQuery={searchQuery}
                depth={0}
              />
            </div>
          </div>
        )}

        {/* Right: Cytoscape Visual Graph */}
        {(viewMode === "both" || viewMode === "graph") && (
          <div className="ast-graph-panel">
            <div className="graph-hint">Scroll to zoom · Drag to pan · Click identifier to track</div>
            <div ref={containerRef} className="ast-cy-canvas" />
          </div>
        )}
      </div>
    </div>
  );
}

/**
 * Interactive Collapsible Tree Branch Node Component
 */
function TreeBranch({ node, collapsedNodes, onToggle, activeVar, onSelectVar, searchQuery, depth }) {
  if (!node) return null;

  const isCollapsed = collapsedNodes.has(node.id);
  const hasChildren = node.children && node.children.length > 0;
  const isTargetVar = activeVar && node.variable && node.variable.toLowerCase() === activeVar.toLowerCase();

  const matchesSearch =
    !searchQuery ||
    node.name.toLowerCase().includes(searchQuery.toLowerCase()) ||
    (node.meta && node.meta.toLowerCase().includes(searchQuery.toLowerCase()));

  const getNodeClass = () => {
    switch (node.type) {
      case "Program": return "ast-node-prog";
      case "Assignment": return "ast-node-assign";
      case "Identifier": return "ast-node-ident";
      case "IntLiteral":
      case "FloatLiteral": return "ast-node-num";
      case "StringLiteral": return "ast-node-str";
      case "PrintStatement": return "ast-node-print";
      case "BinaryExpression": return "ast-node-binop";
      case "ForStatement":
      case "WhileStatement":
      case "IfStatement": return "ast-node-ctrl";
      default: return "ast-node-def";
    }
  };

  return (
    <div className={`ast-tree-item ${matchesSearch ? "" : "ast-tree-dim"}`} style={{ paddingLeft: depth > 0 ? 18 : 4 }}>
      <div className={`ast-tree-row ${isTargetVar ? "ast-tree-row-highlight" : ""}`}>
        {hasChildren ? (
          <button
            className={`ast-expander ${isCollapsed ? "collapsed" : ""}`}
            onClick={() => onToggle(node.id)}
            title={isCollapsed ? "Expand" : "Collapse"}
          >
            {isCollapsed ? "▶" : "▼"}
          </button>
        ) : (
          <span className="ast-expander-spacer">▪</span>
        )}

        <span
          className={`ast-node-pill ${getNodeClass()} ${node.variable ? "ast-node-clickable" : ""}`}
          onClick={() => node.variable && onSelectVar && onSelectVar(node.variable)}
          title={node.variable ? `Click to track '${node.variable}'` : ""}
        >
          {node.name}
        </span>

        {node.meta && <span className="ast-node-meta">{node.meta}</span>}
        {isTargetVar && <span className="ast-tracked-tag">✨ TRACKED</span>}
      </div>

      {!isCollapsed && hasChildren && (
        <div className="ast-tree-children">
          {node.children.map((child) => (
            <TreeBranch
              key={child.id}
              node={child}
              collapsedNodes={collapsedNodes}
              onToggle={onToggle}
              activeVar={activeVar}
              onSelectVar={onSelectVar}
              searchQuery={searchQuery}
              depth={depth + 1}
            />
          ))}
        </div>
      )}
    </div>
  );
}
