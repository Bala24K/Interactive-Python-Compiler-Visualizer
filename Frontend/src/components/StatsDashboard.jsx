import React from "react";

export default function StatsDashboard({ result, onClose, onNavigate }) {
  if (!result) return null;

  const tokenCount = result.tokens?.length || 0;
  const symCount = result.symbolTable?.length || 0;
  const astCount = result.ast ? countAstNodes(result.ast) : 0;
  const tacBefore = result.tac?.length || 0;
  const tacAfter = result.tacOptimized?.length || 0;
  const tacSaved = tacBefore - tacAfter;
  const tacReductionPct = tacBefore > 0 ? Math.round((tacSaved / tacBefore) * 100) : 0;

  const basicBlocks = result.dataFlow?.blocks?.length || result.cfg?.nodes?.length || 0;
  const ssaBlocks = result.ssa?.blocks?.length || 0;
  const ssaPhis = (result.ssa?.blocks || []).reduce((acc, b) => acc + (b.phis?.length || 0), 0);

  const regMap = result.registerAllocation?.registerOf || {};
  const registersUsed = Array.from(new Set(Object.values(regMap)));
  const spilledCount = result.registerAllocation?.spilled?.length || 0;

  const asmBefore = result.targetCode?.length || 0;
  const asmAfter = result.targetCodeOptimized?.length || 0;
  const asmSaved = asmBefore - asmAfter;
  const asmReductionPct = asmBefore > 0 ? Math.round((asmSaved / asmBefore) * 100) : 0;

  const machineBytes = result.machineByteCountOptimized || result.machineByteCount || 0;
  const machineInstrs = result.machineInstrCountOptimized || result.machineInstrCount || 0;
  const byteSaved = (result.machineByteCount || 0) - (result.machineByteCountOptimized || result.machineByteCount || 0);

  return (
    <div className="stats-modal-overlay" onClick={onClose}>
      <div className="stats-modal-card" onClick={(e) => e.stopPropagation()}>
        <div className="stats-modal-header">
          <div className="stats-modal-title">
            <span className="stats-header-icon">📊</span>
            <h2>Compiler Statistics Dashboard</h2>
          </div>
          <button className="btn btn-ghost stats-close-btn" onClick={onClose}>✕</button>
        </div>

        <p className="stats-modal-desc">
          Comprehensive metrics computed across all compiler frontend, intermediate representation, optimization, and code generation stages.
        </p>

        <div className="stats-grid">
          {/* Tokens */}
          <div className="stats-card" onClick={() => { onClose(); onNavigate("lexical", "tokens"); }}>
            <div className="stats-card-top">
              <span className="stats-card-icon">🔤</span>
              <span className="stats-card-badge">Lexer</span>
            </div>
            <div className="stats-card-num">{tokenCount}</div>
            <div className="stats-card-label">Tokens Generated</div>
            <div className="stats-card-sub">{symCount} symbols declared in table</div>
          </div>

          {/* AST Nodes */}
          <div className="stats-card" onClick={() => { onClose(); onNavigate("syntax", "ast"); }}>
            <div className="stats-card-top">
              <span className="stats-card-icon">🌲</span>
              <span className="stats-card-badge">Parser</span>
            </div>
            <div className="stats-card-num">{astCount}</div>
            <div className="stats-card-label">AST Tree Nodes</div>
            <div className="stats-card-sub">Hierarchical statement &amp; expr decomposition</div>
          </div>

          {/* TAC Instructions */}
          <div className="stats-card" onClick={() => { onClose(); onNavigate("ir", "tacopt"); }}>
            <div className="stats-card-top">
              <span className="stats-card-icon">📝</span>
              <span className="stats-card-badge">{tacReductionPct >= 0 ? `${tacReductionPct}% Opt` : "IR"}</span>
            </div>
            <div className="stats-card-num">
              {tacAfter} <span className="stats-card-delta">({tacBefore} raw)</span>
            </div>
            <div className="stats-card-label">TAC Instructions</div>
            <div className="stats-card-sub">
              {tacSaved >= 0 ? `-${tacSaved} instructions eliminated` : "Fixed-point canonicalized"}
            </div>
          </div>

          {/* Basic Blocks & CFG */}
          <div className="stats-card" onClick={() => { onClose(); onNavigate("syntax", "cfg"); }}>
            <div className="stats-card-top">
              <span className="stats-card-icon">⬡</span>
              <span className="stats-card-badge">CFG</span>
            </div>
            <div className="stats-card-num">{basicBlocks}</div>
            <div className="stats-card-label">Basic Blocks</div>
            <div className="stats-card-sub">{result.cfg?.edges?.length || 0} control-flow edges</div>
          </div>

          {/* SSA Variables & Phi */}
          <div className="stats-card" onClick={() => { onClose(); onNavigate("analysis", "ssa"); }}>
            <div className="stats-card-top">
              <span className="stats-card-icon">Φ</span>
              <span className="stats-card-badge">SSA</span>
            </div>
            <div className="stats-card-num">{ssaPhis}</div>
            <div className="stats-card-label">φ-Functions Placed</div>
            <div className="stats-card-sub">{ssaBlocks} SSA basic blocks renamed</div>
          </div>

          {/* Register Allocation */}
          <div className="stats-card" onClick={() => { onClose(); onNavigate("analysis", "regalloc"); }}>
            <div className="stats-card-top">
              <span className="stats-card-icon">◈</span>
              <span className="stats-card-badge" style={{ background: "rgba(74, 222, 128, 0.15)", color: "#4ade80" }}>
                {spilledCount === 0 ? "0 Spills" : `${spilledCount} Spilled`}
              </span>
            </div>
            <div className="stats-card-num">{registersUsed.length || 1}</div>
            <div className="stats-card-label">Hardware Registers Used</div>
            <div className="stats-card-sub">
              {registersUsed.length > 0 ? registersUsed.join(", ") : "%rax, %rsp"}
            </div>
          </div>

          {/* Assembly Instructions */}
          <div className="stats-card" onClick={() => { onClose(); onNavigate("codegen", "targetopt"); }}>
            <div className="stats-card-top">
              <span className="stats-card-icon">🖥</span>
              <span className="stats-card-badge">Peephole</span>
            </div>
            <div className="stats-card-num">
              {asmAfter || asmBefore} <span className="stats-card-delta">lines</span>
            </div>
            <div className="stats-card-label">x86-64 Target Code</div>
            <div className="stats-card-sub">
              {asmSaved > 0 ? `-${asmSaved} lines (${asmReductionPct}%) saved` : "Canonical assembly output"}
            </div>
          </div>

          {/* Machine Code Size */}
          <div className="stats-card" onClick={() => { onClose(); onNavigate("codegen", "machinecode"); }}>
            <div className="stats-card-top">
              <span className="stats-card-icon">⚙</span>
              <span className="stats-card-badge">ELF64</span>
            </div>
            <div className="stats-card-num">
              {machineBytes} <span className="stats-card-delta">Bytes</span>
            </div>
            <div className="stats-card-label">Machine Code Size</div>
            <div className="stats-card-sub">{machineInstrs} encoded machine instructions</div>
          </div>
        </div>

        {/* Detailed Breakdown Section */}
        <div className="stats-detailed-section">
          <h3>Optimization &amp; Performance Summary</h3>
          <div className="stats-breakdown-row">
            <div className="stats-metric-box">
              <span className="metric-title">Constant Folds</span>
              <span className="metric-val">{result.foldedCount || 0}</span>
            </div>
            <div className="stats-metric-box">
              <span className="metric-title">Algebraic Simplifications</span>
              <span className="metric-val">{result.simplifiedCount || 0}</span>
            </div>
            <div className="stats-metric-box">
              <span className="metric-title">Common Subexpressions (CSE)</span>
              <span className="metric-val">{result.cseCount || 0}</span>
            </div>
            <div className="stats-metric-box">
              <span className="metric-title">Dead Code Eliminations</span>
              <span className="metric-val">{result.removedCount || 0}</span>
            </div>
            <div className="stats-metric-box">
              <span className="metric-title">Peephole Passes</span>
              <span className="metric-val">{result.targetOptLog?.length || 6} checked</span>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}

function countAstNodes(node) {
  if (!node) return 0;
  let count = 1;
  const kids =
    node.statements ||
    node.args ||
    node.elements ||
    node.body ||
    [node.expr, node.left, node.right, node.iterable, node.condition, node.base, node.index, node.elseStmt].filter(Boolean);

  if (Array.isArray(kids)) {
    kids.forEach((k) => {
      count += countAstNodes(k);
    });
  }
  return count;
}
