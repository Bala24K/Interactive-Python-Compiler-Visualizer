import React from "react";

export const PIPELINE_STAGES = [
  { id: "source", phase: "editor", tab: "editor", label: "Source", icon: "📄", desc: "Python-like input" },
  { id: "lexer", phase: "lexical", tab: "tokens", label: "Lexer", icon: "🔤", desc: "Token stream" },
  { id: "parser", phase: "syntax", tab: "parsetable", label: "Parser", icon: "📊", desc: "LL(1) grammar & table" },
  { id: "ast", phase: "syntax", tab: "ast", label: "AST", icon: "🌲", desc: "Decomposed Syntax Tree" },
  { id: "semantic", phase: "lexical", tab: "symtable", label: "Semantic", icon: "📋", desc: "Symbol Table & Types" },
  { id: "tacraw", phase: "ir", tab: "tacraw", label: "TAC", icon: "📝", desc: "Three-address code" },
  { id: "tacopt", phase: "ir", tab: "tacopt", label: "Optimizer", icon: "⚡", desc: "IR Fixed-point opt" },
  { id: "ssa", phase: "analysis", tab: "ssa", label: "SSA", icon: "Φ", desc: "Static single assignment" },
  { id: "cfg", phase: "syntax", tab: "cfg", label: "CFG", icon: "⬡", desc: "Control-flow graph" },
  { id: "dataflow", phase: "analysis", tab: "dataflow", label: "Data-Flow", icon: "▦", desc: "Liveness & Reaching Defs" },
  { id: "regalloc", phase: "analysis", tab: "regalloc", label: "Reg Alloc", icon: "◈", desc: "Interference & Coloring" },
  { id: "targetcode", phase: "codegen", tab: "targetcode", label: "Assembly", icon: "🖥", desc: "x86-64 Target code" },
  { id: "targetopt", phase: "codegen", tab: "targetopt", label: "Peephole", icon: "🔧", desc: "Peephole optimizer" },
  { id: "machinecode", phase: "codegen", tab: "machinecode", label: "Machine Code", icon: "⚙", desc: "Hex & Disassembly" },
  { id: "programoutput", phase: "output", tab: "programoutput", label: "Output", icon: "▶", desc: "Real execution via gcc" },
];

export default function PipelineNav({
  activeTab,
  onNavigate,
  result,
  loading,
  onOpenStats,
  activeVar,
}) {
  const getBadge = (stage) => {
    if (!result) return null;
    switch (stage.id) {
      case "lexer":
        return result.tokens?.length ? `${result.tokens.length}t` : null;
      case "parser":
        return result.parsingTable ? "LL(1)" : null;
      case "ast":
        return result.ast ? "✓" : null;
      case "semantic":
        return result.symbolTable?.length ? `${result.symbolTable.length}s` : null;
      case "tacraw":
        return result.tac?.length ? `${result.tac.length}i` : null;
      case "tacopt": {
        const saved = (result.tac?.length || 0) - (result.tacOptimized?.length || 0);
        return saved > 0 ? `-${saved}` : result.tacOptimized?.length ? "opt" : null;
      }
      case "ssa":
        return result.ssa?.blocks?.length ? `${result.ssa.blocks.length}b` : null;
      case "cfg":
        return result.cfg?.nodes?.length ? `${result.cfg.nodes.length}n` : null;
      case "dataflow":
        return result.dataFlow?.blocks?.length ? "DF" : null;
      case "regalloc":
        return result.registerAllocation ? `${Object.keys(result.registerAllocation.registerOf || {}).length}r` : null;
      case "targetcode":
        return result.targetCode?.length ? `${result.targetCode.length}l` : null;
      case "targetopt":
        return result.targetRemovedCount ? `-${result.targetRemovedCount}` : null;
      case "machinecode":
        return result.machineByteCountOptimized || result.machineByteCount
          ? `${result.machineByteCountOptimized || result.machineByteCount}B`
          : null;
      case "programoutput":
        return result.programOutput?.executed ? "✓" : null;
      default:
        return null;
    }
  };

  return (
    <div className="pipeline-bar-wrapper">
      <div className="pipeline-bar-header">
        <span className="pipeline-title">COMPILATION PIPELINE</span>
        <span className="pipeline-subtitle">Interactive stage navigator · Click any stage</span>
        
        <div className="pipeline-top-actions">
          {result && (
            <button className="btn btn-ghost pipeline-stats-btn" onClick={onOpenStats} title="Open Statistics Dashboard">
              📊 Statistics Dashboard
            </button>
          )}
        </div>
      </div>

      <div className="pipeline-track">
        {PIPELINE_STAGES.map((stage, idx) => {
          const isActive = activeTab === stage.tab;
          const badge = getBadge(stage);
          const isDone = !!result && !loading;

          return (
            <React.Fragment key={stage.id}>
              <button
                className={`pipeline-node ${isActive ? "active" : ""} ${isDone ? "done" : ""}`}
                onClick={() => onNavigate(stage.phase, stage.tab)}
                title={`${stage.label}: ${stage.desc}`}
              >
                <div className="pipeline-node-icon">{stage.icon}</div>
                <div className="pipeline-node-info">
                  <span className="pipeline-node-name">{stage.label}</span>
                  {badge && <span className="pipeline-node-badge">{badge}</span>}
                </div>
                {isActive && <div className="pipeline-active-indicator" />}
              </button>

              {idx < PIPELINE_STAGES.length - 1 && (
                <div className={`pipeline-arrow ${isDone ? "arrow-done" : ""}`}>
                  →
                </div>
              )}
            </React.Fragment>
          );
        })}
      </div>
    </div>
  );
}
