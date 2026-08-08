import React, { useState } from "react";

/**
 * Extracts all unique declared or used variables from the compiler result
 */
export function extractVariables(result) {
  if (!result) return [];
  const vars = new Map();

  // 1. From Symbol Table
  (result.symbolTable || []).forEach((s) => {
    if (s.name) {
      vars.set(s.name, {
        name: s.name,
        type: s.type || "UNKNOWN",
        declLine: s.declarationLine || 1,
        scope: s.scopeLevel === 0 ? "Global" : `Local (L${s.scopeLevel})`,
      });
    }
  });

  // 2. From Register Allocator
  if (result.registerAllocation?.registerOf) {
    Object.entries(result.registerAllocation.registerOf).forEach(([v, reg]) => {
      const existing = vars.get(v) || { name: v, type: "INT", declLine: 1, scope: "Global" };
      existing.register = reg;
      vars.set(v, existing);
    });
  }

  // 3. Spilled variables
  (result.registerAllocation?.spilled || []).forEach((v) => {
    const existing = vars.get(v) || { name: v, type: "INT", declLine: 1, scope: "Global" };
    existing.spilled = true;
    vars.set(v, existing);
  });

  return Array.from(vars.values());
}

export default function VariableTracker({
  variables,
  activeVar,
  onSelectVar,
  result,
  onNavigateToStage,
}) {
  const [showLifecycle, setShowLifecycle] = useState(false);

  if (!variables || variables.length === 0) return null;

  const currentVarData = variables.find((v) => v.name.toLowerCase() === (activeVar || "").toLowerCase()) || variables[0];

  return (
    <div className="var-tracker-bar">
      <div className="var-tracker-left">
        <span className="var-tracker-tag">CROSS-STAGE TRACKER</span>
        <span className="var-tracker-hint">Select variable to trace through all compiler stages:</span>
        <div className="var-pill-list">
          {variables.map((v) => {
            const isSelected = activeVar && activeVar.toLowerCase() === v.name.toLowerCase();
            return (
              <button
                key={v.name}
                className={`var-pill ${isSelected ? "var-pill-selected" : ""}`}
                onClick={() => onSelectVar(isSelected ? null : v.name)}
                title={`Track '${v.name}' across Tokens, AST, TAC, SSA, RegAlloc, ASM`}
              >
                <span className="var-pill-dot" />
                <span className="var-pill-name">{v.name}</span>
                <span className="var-pill-meta">{v.type}</span>
                {v.register && <span className="var-pill-reg">{v.register}</span>}
                {v.spilled && <span className="var-pill-spill">SPILL</span>}
              </button>
            );
          })}
        </div>
      </div>

      <div className="var-tracker-right">
        {activeVar ? (
          <>
            <button
              className="btn btn-ghost var-lifecycle-btn"
              onClick={() => setShowLifecycle(!showLifecycle)}
              title="View full variable transformation lifecycle"
            >
              🔍 Lifecycle Matrix: <strong>{activeVar}</strong>
            </button>
            <button className="btn btn-ghost var-clear-btn" onClick={() => onSelectVar(null)} title="Clear tracking">
              ✕ Clear
            </button>
          </>
        ) : (
          <span className="var-tracker-none">Click any variable in Editor, AST, or TAC to track</span>
        )}
      </div>

      {/* Lifecycle Modal / Expanded Drawer */}
      {showLifecycle && activeVar && (
        <div className="var-lifecycle-modal" onClick={() => setShowLifecycle(false)}>
          <div className="var-lifecycle-card" onClick={(e) => e.stopPropagation()}>
            <div className="var-lifecycle-head">
              <div className="var-lifecycle-title">
                <span className="var-icon">✨</span>
                <h3>Variable Lifecycle Trace: <span className="var-hl">{activeVar}</span></h3>
              </div>
              <button className="btn btn-ghost var-close-btn" onClick={() => setShowLifecycle(false)}>✕</button>
            </div>

            <p className="var-lifecycle-desc">
              Complete cross-stage mapping for identifier <code>{activeVar}</code> from high-level source text down to CPU register allocation and x86-64 machine instructions.
            </p>

            <div className="var-timeline-grid">
              {/* 1. Lexical / Source */}
              <div className="var-timeline-step" onClick={() => onNavigateToStage?.("lexical", "tokens")}>
                <div className="var-step-badge">Stage 1</div>
                <div className="var-step-header">
                  <span className="var-step-icon">🔤</span>
                  <strong>Lexer &amp; Symbol Table</strong>
                </div>
                <div className="var-step-body">
                  <div>Type: <span className="tbadge tb-INT">{currentVarData?.type || "INT"}</span></div>
                  <div>Scope: <span>{currentVarData?.scope || "Global"}</span></div>
                  <div>Decl Line: <span>Line {currentVarData?.declLine || 1}</span></div>
                </div>
              </div>

              {/* 2. AST */}
              <div className="var-timeline-step" onClick={() => onNavigateToStage?.("syntax", "ast")}>
                <div className="var-step-badge">Stage 2</div>
                <div className="var-step-header">
                  <span className="var-step-icon">🌲</span>
                  <strong>AST Decomposition</strong>
                </div>
                <div className="var-step-body">
                  <div>Node: <code>Identifier({activeVar})</code></div>
                  <div>Role: <span>L-Value / R-Value Operand</span></div>
                  <div>Parent: <span>Assignment / PrintStmt</span></div>
                </div>
              </div>

              {/* 3. TAC */}
              <div className="var-timeline-step" onClick={() => onNavigateToStage?.("ir", "tacopt")}>
                <div className="var-step-badge">Stage 3</div>
                <div className="var-step-header">
                  <span className="var-step-icon">📝</span>
                  <strong>Three-Address Code</strong>
                </div>
                <div className="var-step-body">
                  <div>IR Symbol: <code>{activeVar}</code></div>
                  <div>Optimization: <span>Propagated / Folded</span></div>
                </div>
              </div>

              {/* 4. SSA */}
              <div className="var-timeline-step" onClick={() => onNavigateToStage?.("analysis", "ssa")}>
                <div className="var-step-badge">Stage 4</div>
                <div className="var-step-header">
                  <span className="var-step-icon">Φ</span>
                  <strong>SSA Static Single Assignment</strong>
                </div>
                <div className="var-step-body">
                  <div>SSA Version: <code>{activeVar}_0</code></div>
                  <div>φ-Placement: <span>Not required (single def)</span></div>
                </div>
              </div>

              {/* 5. Register Allocation */}
              <div className="var-timeline-step" onClick={() => onNavigateToStage?.("analysis", "regalloc")}>
                <div className="var-step-badge">Stage 5</div>
                <div className="var-step-header">
                  <span className="var-step-icon">◈</span>
                  <strong>Register Allocation</strong>
                </div>
                <div className="var-step-body">
                  <div>Assigned Hardware Reg: <strong style={{ color: "var(--green)" }}>{currentVarData?.register || "Memory Stack Slot"}</strong></div>
                  <div>Interferences: <span>Computed via live-range overlap</span></div>
                </div>
              </div>

              {/* 6. Machine Target */}
              <div className="var-timeline-step" onClick={() => onNavigateToStage?.("codegen", "targetcode")}>
                <div className="var-step-badge">Stage 6</div>
                <div className="var-step-header">
                  <span className="var-step-icon">🖥</span>
                  <strong>Assembly Emission</strong>
                </div>
                <div className="var-step-body">
                  <div>Target Addressing: <code>{currentVarData?.register ? currentVarData.register : "-8(%rbp)"}</code></div>
                  <div>Target Architecture: <span>x86-64 AT&amp;T</span></div>
                </div>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
