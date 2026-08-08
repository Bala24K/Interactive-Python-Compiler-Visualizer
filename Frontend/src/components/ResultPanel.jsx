import React, { useState, useEffect } from "react";
import ASTView from "./ASTView.jsx";
import CFGView from "./CFGView.jsx";
import DataFlowView from "./DataFlowView.jsx";
import RegAllocView from "./RegAllocView.jsx";
import OptimizationDiffView from "./OptimizationDiffView.jsx";
import PeepholeView from "./PeepholeView.jsx";
import MachineCodeView from "./MachineCodeView.jsx";
import SSAView from "./SSAView.jsx";

// ─── Compiler Phase Definitions ──────────────────────────────────────────────
export const PHASES = [
  {
    id: "lexical",
    label: "Lexical",
    icon: (
      <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
        <path d="M12 20h9"/><path d="M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z"/>
      </svg>
    ),
    desc: "Tokenisation & Symbol Table",
    color: "#818cf8",
    tabs: [
      { id: "tokens", label: "Tokens", icon: "🔤", desc: "Token stream" },
      { id: "symtable", label: "Sym Table", icon: "📋", desc: "Variable declarations" },
    ],
  },
  {
    id: "syntax",
    label: "Syntax",
    icon: (
      <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
        <circle cx="12" cy="12" r="3"/><line x1="12" y1="2" x2="12" y2="5"/><line x1="12" y1="19" x2="12" y2="22"/>
        <line x1="4.22" y1="4.22" x2="6.34" y2="6.34"/><line x1="17.66" y1="17.66" x2="19.78" y2="19.78"/>
        <line x1="2" y1="12" x2="5" y2="12"/><line x1="19" y1="12" x2="22" y2="12"/>
      </svg>
    ),
    desc: "Parsing & Grammar Analysis",
    color: "#22d3ee",
    tabs: [
      { id: "ast", label: "AST", icon: "🌲", desc: "Abstract Syntax Tree (Graph & Hierarchy)" },
      { id: "cfg", label: "CFG", icon: "⬡", desc: "Control Flow Graph & Dominator Tree" },
      { id: "firstfollow", label: "First / Follow", icon: "∑", desc: "FIRST & FOLLOW sets" },
      { id: "parsetable", label: "Parse Table", icon: "📊", desc: "LL(1) parsing table" },
    ],
  },
  {
    id: "ir",
    label: "IR & Opt",
    icon: (
      <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
        <polygon points="13 2 3 14 12 14 11 22 21 10 12 10 13 2"/>
      </svg>
    ),
    desc: "Intermediate Code & Optimisation",
    color: "#f59e0b",
    tabs: [
      { id: "tacraw", label: "Raw TAC", icon: "📝", desc: "Three-address code, pre-optimisation" },
      { id: "tacopt", label: "Optimized TAC", icon: "⚡", desc: "Before vs After optimization diff" },
    ],
  },
  {
    id: "analysis",
    label: "Analysis",
    icon: (
      <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
        <circle cx="6" cy="6" r="2.5"/><circle cx="18" cy="6" r="2.5"/><circle cx="12" cy="18" r="2.5"/>
        <line x1="8" y1="7" x2="16" y2="7"/><line x1="7" y1="8.5" x2="11" y2="16"/><line x1="17" y1="8.5" x2="13" y2="16"/>
      </svg>
    ),
    desc: "SSA, Data-Flow & Register Allocation",
    color: "#a78bfa",
    tabs: [
      { id: "ssa", label: "SSA", icon: "Φ", desc: "Static Single Assignment form" },
      { id: "dataflow", label: "Data-Flow", icon: "▦", desc: "DEF, USE, LIVE-IN, LIVE-OUT, REACH-IN" },
      { id: "regalloc", label: "Register Alloc", icon: "◈", desc: "Interference graph & coloring" },
    ],
  },
  {
    id: "codegen",
    label: "Code Gen",
    icon: (
      <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
        <rect x="4" y="4" width="16" height="16" rx="2"/><rect x="9" y="9" width="6" height="6"/>
        <line x1="9" y1="2" x2="9" y2="4"/><line x1="15" y1="2" x2="15" y2="4"/>
        <line x1="9" y1="20" x2="9" y2="22"/><line x1="15" y1="20" x2="15" y2="22"/>
      </svg>
    ),
    desc: "Assembly & Machine Code",
    color: "#4ade80",
    tabs: [
      { id: "targetcode", label: "Assembly", icon: "🖥", desc: "x86-64 AT&T syntax" },
      { id: "targetopt", label: "Peephole Opt", icon: "🔧", desc: "Peephole rules audit & diff" },
      { id: "machinecode", label: "Machine Code", icon: "⚙", desc: "Address, hex & opcode byte tooltips" },
    ],
  },
  {
    id: "output",
    label: "Output",
    icon: (
      <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
        <polyline points="4 17 10 11 4 5"/><line x1="12" y1="19" x2="20" y2="19"/>
      </svg>
    ),
    desc: "Assemble, link & run via gcc",
    color: "#22d3ee",
    tabs: [
      { id: "programoutput", label: "Program Output", icon: "▶", desc: "Sandboxed execution output" },
    ],
  },
  {
    id: "diagnostics",
    label: "Errors",
    icon: (
      <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2">
        <path d="M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"/>
        <line x1="12" y1="9" x2="12" y2="13"/><line x1="12" y1="17" x2="12.01" y2="17"/>
      </svg>
    ),
    desc: "Lexer & Parser errors",
    color: "#f87171",
    tabs: [
      { id: "errors", label: "Errors", icon: "⚠", desc: "All diagnostics" },
    ],
  },
];

export default function ResultPanel({
  result,
  loading,
  defaultPhase = "lexical",
  activePhase,
  setActivePhase,
  activeTab,
  setActiveTab,
  activeVar,
  onSelectVar,
  hoveredRegister,
  setHoveredRegister,
}) {
  const currentPhase = PHASES.find((p) => p.id === activePhase) || PHASES[0];
  const tab = activeTab || currentPhase.tabs[0].id;

  const errCount = result
    ? (result.lexerErrors?.length || 0) + (result.parserErrors?.length || 0)
    : 0;

  const handlePhaseClick = (phaseId) => {
    const ph = PHASES.find((p) => p.id === phaseId);
    if (!ph) return;
    setActivePhase(phaseId);
    setActiveTab(ph.tabs[0].id);
  };

  // ── Ready state ────────────────────────────────────────────────────────────
  if (!loading && !result) {
    return (
      <div className="rp-root">
        <PhaseSidebar activePhase={activePhase} onPhase={handlePhaseClick} errCount={errCount} result={result} />
        <div className="rp-content">
          <div className="rp-ready">
            <div className="rp-ready-icon">
              <svg width="32" height="32" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.5">
                <polyline points="16 18 22 12 16 6"/><polyline points="8 6 2 12 8 18"/>
              </svg>
            </div>
            <p className="rp-ready-title">Compiler Workbench Ready</p>
            <p className="rp-ready-sub">
              Press <kbd>▶ Run</kbd> or <kbd>Ctrl + Enter</kbd> to compile and visualize every compiler stage in real time.
            </p>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="rp-root">
      <PhaseSidebar activePhase={activePhase} onPhase={handlePhaseClick} errCount={errCount} result={result} />

      <div className="rp-content">
        {/* Sub-tab strip for current phase */}
        <div className="rp-subtabs">
          {currentPhase.tabs.map((t) => (
            <button
              key={t.id}
              className={`rp-subtab ${tab === t.id ? "rp-subtab-on" : ""}`}
              onClick={() => setActiveTab(t.id)}
              style={tab === t.id ? { "--phase-color": currentPhase.color } : {}}
            >
              <span className="rp-subtab-icon">{t.icon}</span>
              <span className="rp-subtab-label">{t.label}</span>
            </button>
          ))}
        </div>

        {/* Panel body */}
        <div className="rp-body">
          {loading && (
            <div className="rp-loading">
              <div className="rp-spinner" />
              <span>Compiling pipeline…</span>
            </div>
          )}

          {!loading && result && (
            <div className="rp-anim" key={tab}>
              {tab === "tokens" && <TokensTab r={result} activeVar={activeVar} onSelectVar={onSelectVar} />}
              {tab === "symtable" && <SymTab r={result} activeVar={activeVar} onSelectVar={onSelectVar} />}
              {tab === "ast" && <ASTView r={result} activeVar={activeVar} onSelectVar={onSelectVar} />}
              {tab === "cfg" && <CFGView r={result} />}
              {tab === "firstfollow" && <FFTab r={result} />}
              {tab === "parsetable" && <ParseTab r={result} />}
              {tab === "tacraw" && <TACRawTab r={result} activeVar={activeVar} onSelectVar={onSelectVar} />}
              {tab === "tacopt" && <OptimizationDiffView r={result} mode="tac" />}
              {tab === "ssa" && <SSAView r={result} activeVar={activeVar} onSelectVar={onSelectVar} />}
              {tab === "dataflow" && <DataFlowView r={result} activeVar={activeVar} onSelectVar={onSelectVar} />}
              {tab === "regalloc" && (
                <RegAllocView
                  r={result}
                  activeVar={activeVar}
                  onSelectVar={onSelectVar}
                  hoveredRegister={hoveredRegister}
                  setHoveredRegister={setHoveredRegister}
                />
              )}
              {tab === "targetcode" && (
                <TargetCodeTab r={result} hoveredRegister={hoveredRegister} activeVar={activeVar} />
              )}
              {tab === "targetopt" && (
                <div className="targetopt-container">
                  <PeepholeView r={result} />
                  <OptimizationDiffView r={result} mode="asm" />
                </div>
              )}
              {tab === "machinecode" && <MachineCodeView r={result} hoveredRegister={hoveredRegister} />}
              {tab === "programoutput" && <ProgramOutputTab r={result} />}
              {tab === "errors" && <ErrorsTab r={result} />}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}

// ─── Phase Sidebar ────────────────────────────────────────────────────────────
function PhaseSidebar({ activePhase, onPhase, errCount, result }) {
  return (
    <nav className="phase-nav">
      <div className="phase-nav-label">Phases</div>
      {PHASES.map((ph, i) => {
        const isActive = activePhase === ph.id;
        const badge = ph.id === "diagnostics" && errCount > 0 ? errCount : null;
        const tokenBadge = ph.id === "lexical" && result?.tokens?.length > 0 ? result.tokens.length : null;
        const outputOk =
          ph.id === "output" && result?.programOutput
            ? result.programOutput.assembled && result.programOutput.executed && result.programOutput.exitCode === 0
            : null;

        return (
          <button
            key={ph.id}
            className={`phase-btn ${isActive ? "phase-btn-on" : ""}`}
            onClick={() => onPhase(ph.id)}
            style={{ "--ph-color": ph.color }}
            title={ph.desc}
          >
            <span className="phase-num">{i + 1}</span>
            <span className="phase-btn-icon">{ph.icon}</span>
            <span className="phase-btn-text">
              <span className="phase-btn-label">{ph.label}</span>
              <span className="phase-btn-desc">{ph.desc}</span>
            </span>
            {badge && <span className="phase-badge phase-badge-err">{badge}</span>}
            {tokenBadge && <span className="phase-badge">{tokenBadge}</span>}
            {outputOk !== null && (
              <span className={`phase-badge ${outputOk ? "phase-badge-ok" : "phase-badge-err"}`}>
                {outputOk ? "✓" : "✗"}
              </span>
            )}
            {isActive && <span className="phase-active-bar" />}
          </button>
        );
      })}
    </nav>
  );
}

// ─── Shared Helper ───────────────────────────────────────────────────────────
function Empty({ icon = "⬜", msg }) {
  return (
    <div className="rp-empty">
      <span className="rp-empty-icon">{icon}</span>
      <p>{msg}</p>
    </div>
  );
}

function ttCls(type) {
  if (!type) return "tt-def";
  if (type === "IDENT") return "tt-ident";
  if (["INT_LIT", "FLOAT_LIT", "STRING_LIT", "BOOL_LIT"].includes(type)) return "tt-lit";
  if (["FOR", "IN", "PRINT", "RANGE"].includes(type)) return "tt-kw";
  if (["IF", "ELSE", "ELIF", "WHILE"].includes(type)) return "tt-cond-kw";
  if (["EQ", "NEQ", "LT", "LE", "GT", "GE"].includes(type)) return "tt-cond-op";
  if (["PLUS", "MINUS", "STAR", "SLASH", "MOD", "ASSIGN", "PLUS_ASSIGN", "MINUS_ASSIGN"].includes(type))
    return "tt-op";
  if (
    ["NEWLINE", "INDENT", "DEDENT", "EOF", "LPAREN", "RPAREN", "LBRACKET", "RBRACKET", "COMMA", "COLON"].includes(type)
  )
    return "tt-struct";
  return "tt-def";
}

// ─── TOKENS TAB ───────────────────────────────────────────────────────────────
function TokensTab({ r, activeVar, onSelectVar }) {
  const tokens = r?.tokens || [];
  if (!tokens.length) return <Empty icon="🔤" msg="No tokens produced." />;

  return (
    <table className="dtable">
      <thead>
        <tr>
          <th>#</th>
          <th>Type</th>
          <th>Value</th>
          <th>Line</th>
        </tr>
      </thead>
      <tbody>
        {tokens.map((t, i) => {
          const isTarget = activeVar && t.value && t.value.toLowerCase() === activeVar.toLowerCase();
          return (
            <tr
              key={i}
              className={isTarget ? "row-highlight-var" : ""}
              onClick={() => t.type === "IDENT" && onSelectVar && onSelectVar(t.value)}
              style={t.type === "IDENT" ? { cursor: "pointer" } : {}}
            >
              <td className="lnum">{i + 1}</td>
              <td>
                <span className={`tt ${ttCls(t.type)}`}>{t.type}</span>
              </td>
              <td>
                <code className={`tval ${isTarget ? "tval-tracked" : ""}`}>
                  {t.value === "\\n" ? "↵" : t.value || "—"}
                </code>
              </td>
              <td className="lnum">{t.line}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}

// ─── SYMBOL TABLE TAB ─────────────────────────────────────────────────────────
function SymTab({ r, activeVar, onSelectVar }) {
  const e = r?.symbolTable || [];
  if (!e.length) return <Empty icon="📋" msg="No variables declared." />;

  return (
    <table className="dtable">
      <thead>
        <tr>
          <th>#</th>
          <th>Name</th>
          <th>Type</th>
          <th>Scope</th>
          <th>Line</th>
        </tr>
      </thead>
      <tbody>
        {e.map((s, i) => {
          const isTarget = activeVar && s.name.toLowerCase() === activeVar.toLowerCase();
          return (
            <tr
              key={i}
              className={isTarget ? "row-highlight-var" : ""}
              onClick={() => onSelectVar && onSelectVar(s.name)}
              style={{ cursor: "pointer" }}
            >
              <td className="lnum">{i + 1}</td>
              <td>
                <code className={`sname ${isTarget ? "sname-tracked" : ""}`}>{s.name}</code>
              </td>
              <td>
                <span className={`tbadge tb-${s.type}`}>{s.type}</span>
              </td>
              <td>
                <span className={`scbadge sc${Math.min(s.scopeLevel, 2)}`}>
                  {s.scopeLevel === 0 ? "global" : `loop · ${s.scopeLevel}`}
                </span>
              </td>
              <td className="lnum">{s.declarationLine}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}

// ─── FIRST / FOLLOW TAB ───────────────────────────────────────────────────────
function FFTab({ r }) {
  if (!r?.firstFollow) return <Empty icon="∑" msg="First/Follow sets not available." />;
  const { first, follow } = r.firstFollow;
  return (
    <>
      <FFSection title="FIRST Sets" sets={first} />
      <FFSection title="FOLLOW Sets" sets={follow} />
    </>
  );
}

function FFSection({ title, sets }) {
  return (
    <div className="ff-section">
      <h3>{title}</h3>
      {Object.entries(sets || {}).map(([nt, toks]) => (
        <div key={nt} className="ff-row">
          <span className="ff-nt">{nt}</span>
          <span className="ff-arr">→</span>
          <div className="ff-set">
            {[...toks].map((tok) => (
              <span key={tok} className={`fftok ${tok === "ε" ? "eps" : tok === "$" ? "eof" : ""}`}>
                {tok}
              </span>
            ))}
          </div>
        </div>
      ))}
    </div>
  );
}

// ─── PARSE TABLE TAB ──────────────────────────────────────────────────────────
const GRAMMAR = [
  [0, "program", ["stmt_list"]],
  [1, "stmt_list", ["stmt", "stmt_list"]],
  [2, "stmt_list", ["ε"]],
  [3, "stmt", ["assign_stmt"]],
  [4, "stmt", ["print_stmt"]],
  [5, "stmt", ["for_stmt"]],
  [6, "stmt", ["while_stmt"]],
  [7, "stmt", ["if_stmt"]],
  [8, "assign_stmt", ["IDENT", "assign_op", "expr", "NEWLINE"]],
  [9, "assign_op", ["ASSIGN"]],
  [10, "assign_op", ["PLUS_ASSIGN"]],
  [11, "assign_op", ["MINUS_ASSIGN"]],
  [12, "print_stmt", ["PRINT", "LPAREN", "expr_list", "RPAREN", "NEWLINE"]],
  [13, "for_stmt", ["FOR", "IDENT", "IN", "expr", "COLON", "NEWLINE", "INDENT", "stmt_list", "DEDENT"]],
  [14, "expr_list", ["expr", "expr_list_tail"]],
  [15, "expr_list_tail", ["COMMA", "expr", "expr_list_tail"]],
  [16, "expr_list_tail", ["ε"]],
  [17, "expr", ["term", "expr_prime"]],
  [18, "expr_prime", ["PLUS", "term", "expr_prime"]],
  [19, "expr_prime", ["MINUS", "term", "expr_prime"]],
  [20, "expr_prime", ["ε"]],
  [21, "term", ["factor", "term_prime"]],
  [22, "term_prime", ["STAR", "factor", "term_prime"]],
  [23, "term_prime", ["SLASH", "factor", "term_prime"]],
  [24, "term_prime", ["ε"]],
  [25, "factor", ["LPAREN", "expr", "RPAREN"]],
  [26, "factor", ["IDENT", "factor_tail"]],
  [27, "factor_tail", ["LBRACKET", "expr", "RBRACKET"]],
  [28, "factor_tail", ["ε"]],
  [29, "factor", ["literal"]],
  [30, "literal", ["INT_LIT"]],
  [31, "literal", ["FLOAT_LIT"]],
  [32, "literal", ["STRING_LIT"]],
  [33, "literal", ["BOOL_LIT"]],
  [34, "literal", ["list_lit"]],
  [35, "list_lit", ["LBRACKET", "list_contents"]],
  [36, "list_contents", ["expr_list", "RBRACKET"]],
  [37, "list_contents", ["RBRACKET"]],
  [38, "range_stmt", ["RANGE", "LPAREN", "expr_list", "RPAREN"]],
  [39, "factor", ["range_stmt"]],
  [40, "expr_prime", ["EQ", "term", "expr_prime"]],
  [41, "expr_prime", ["NEQ", "term", "expr_prime"]],
  [42, "expr_prime", ["LT", "term", "expr_prime"]],
  [43, "expr_prime", ["LE", "term", "expr_prime"]],
  [44, "expr_prime", ["GT", "term", "expr_prime"]],
  [45, "expr_prime", ["GE", "term", "expr_prime"]],
  [46, "condition_stmt", ["IDENT", "condition_op", "expr", "NEWLINE"]],
  [47, "condition_op", ["EQ"]],
  [48, "condition_op", ["NEQ"]],
  [49, "condition_op", ["LT"]],
  [50, "condition_op", ["LE"]],
  [51, "condition_op", ["GT"]],
  [52, "condition_op", ["GE"]],
  [53, "while_stmt", ["WHILE", "expr", "COLON", "NEWLINE", "INDENT", "stmt_list", "DEDENT"]],
  [54, "term_prime", ["MOD", "factor", "term_prime"]],
  [55, "if_stmt", ["IF", "expr", "COLON", "NEWLINE", "INDENT", "stmt_list", "DEDENT", "optional_else"]],
  [56, "optional_else", ["elif_stmt"]],
  [57, "optional_else", ["else_stmt"]],
  [58, "optional_else", ["ε"]],
  [59, "elif_stmt", ["ELIF", "expr", "COLON", "NEWLINE", "INDENT", "stmt_list", "DEDENT", "optional_else"]],
  [60, "else_stmt", ["ELSE", "COLON", "NEWLINE", "INDENT", "stmt_list", "DEDENT"]],
];

const NT_SET = new Set([
  "program", "stmt_list", "stmt", "assign_stmt", "assign_op", "condition_stmt", "condition_op",
  "print_stmt", "for_stmt", "while_stmt", "range_stmt", "if_stmt", "elif_stmt", "else_stmt", "optional_else",
  "expr_list", "expr_list_tail", "expr", "expr_prime", "term", "term_prime",
  "factor", "factor_tail", "literal", "list_lit", "list_contents",
]);

function ParseTab({ r }) {
  if (!r?.parsingTable) return <Empty icon="📊" msg="Parsing table not available." />;
  const { table, conflicts } = r.parsingTable;
  const nts = Object.keys(table || {});
  const tSet = new Set();
  Object.values(table || {}).forEach((row) => Object.keys(row || {}).forEach((t) => tSet.add(t)));
  const terms = [...tSet].sort();

  return (
    <>
      {conflicts?.length > 0 && (
        <div className="conflict-box">⚠ {conflicts.length} LL(1) conflict(s): {conflicts.join(" | ")}</div>
      )}
      <p className="sec-label">Grammar Productions</p>
      <div className="glist">
        {GRAMMAR.map(([idx, lhs, rhs]) => (
          <div key={idx} className="grule">
            <span className="gnum">P{idx}</span>
            <span className="glhs">{lhs}</span>
            <span className="garr">→</span>
            <span>
              {rhs.map((s, i) => (
                <span
                  key={i}
                  style={{
                    color: NT_SET.has(s) ? "var(--cyan)" : s === "ε" ? "var(--yellow)" : "var(--orange)",
                    marginRight: 6,
                    fontFamily: "var(--mono)",
                    fontSize: 12,
                  }}
                >
                  {s}
                </span>
              ))}
            </span>
          </div>
        ))}
      </div>
      <p className="sec-label" style={{ marginTop: 22 }}>LL(1) Parsing Table</p>
      <div className="ptable-wrap">
        <table className="ptable">
          <thead>
            <tr>
              <th>NT \ T</th>
              {terms.map((t) => (
                <th key={t}>{t}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {nts.map((nt) => (
              <tr key={nt}>
                <td>{nt}</td>
                {terms.map((t) => {
                  const p = table[nt]?.[t];
                  return (
                    <td key={t} className={p ? "hit" : ""}>
                      {p ? `P${p.index}` : ""}
                    </td>
                  );
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}

// ─── RAW TAC TAB ─────────────────────────────────────────────────────────────
function TACRawTab({ r, activeVar, onSelectVar }) {
  const lines = r?.tac || [];
  if (!lines.length) return <Empty icon="📝" msg="No TAC generated." />;

  return (
    <div className="tac-wrap">
      <div className="tac-header">
        <span className="tac-count">{lines.length} instructions</span>
        <span className="tac-note">Straight out of the TAC generator, before any optimization</span>
      </div>
      <div className="tac-listing">
        {lines.map((ln, i) => {
          const isTarget = activeVar && ln.toLowerCase().includes(activeVar.toLowerCase());
          return (
            <div key={i} className={`tac-line ${tacLineClass(ln)} ${isTarget ? "tac-line-target" : ""}`}>
              <span className="tac-num">{i + 1}</span>
              <span className="tac-text">{ln}</span>
            </div>
          );
        })}
      </div>
    </div>
  );
}

function tacLineClass(ln) {
  const t = ln.trim();
  if (t.startsWith("#")) return "tac-comment";
  if (!t.startsWith(" ") && t.endsWith(":")) return "tac-label";
  if (t.startsWith("goto") || t.startsWith("if") || t.startsWith("ifFalse")) return "tac-jump";
  if (t.includes("print")) return "tac-print";
  if (t.includes("param")) return "tac-param";
  if (t.includes("range(") || t.includes("hasNext") || t.includes("next(")) return "tac-iter";
  return "tac-instr";
}

// ─── TARGET CODE TAB ──────────────────────────────────────────────────────────
function TargetCodeTab({ r, hoveredRegister, activeVar }) {
  const lines = r?.targetCode || [];
  const allocLog = r?.regAllocLog || [];
  if (!lines.length) return <Empty icon="🖥" msg="No target code generated." />;

  return (
    <div className="tac-wrap">
      {allocLog.length > 0 && <OptLog entries={allocLog} title="Register allocation pass" icon="⟶" />}
      <div className="tac-header">
        <span className="tac-count">{lines.length} lines</span>
        <span className="tac-note">x86-64 AT&amp;T syntax — before peephole optimisation</span>
      </div>
      <div className="tac-listing">
        {lines.map((ln, i) => {
          const isRegHovered = hoveredRegister && ln.includes(hoveredRegister);
          return (
            <div key={i} className={`tac-line ${asmLineClass(ln)} ${isRegHovered ? "tac-line-target" : ""}`}>
              <span className="tac-num">{i + 1}</span>
              <span className="tac-text">{ln}</span>
            </div>
          );
        })}
      </div>
    </div>
  );
}

function asmLineClass(ln) {
  const t = ln.trim();
  if (t.startsWith("#")) return "tac-comment";
  if (t.startsWith(".")) return "asm-directive";
  if (!t.startsWith("\t") && t.endsWith(":")) return "tac-label";
  if (/^\s*(jmp|je|jne|jl|jle|jg|jge|jb|ja|jz|jnz)\b/.test(t)) return "tac-jump";
  if (/^\s*(call|ret|leave)\b/.test(t)) return "asm-call";
  if (/^\s*(push|pop)\b/.test(t)) return "asm-stack";
  if (/^\s*mov/.test(t)) return "asm-mov";
  if (/^\s*(add|sub|imul|idiv|xor|and|or|neg|cqto)\b/.test(t)) return "asm-arith";
  if (/^\s*(cmp|test|set[a-z]+)\b/.test(t)) return "asm-cmp";
  return "tac-instr";
}

// ─── PROGRAM OUTPUT TAB ───────────────────────────────────────────────────────
function ProgramOutputTab({ r }) {
  const p = r?.programOutput;
  if (!p) return <Empty icon="▶" msg="Program was not executed." />;

  const ok = p.assembled && p.executed && p.exitCode === 0;
  const exitLabel = p.assembled ? "Program Exit Code" : "gcc Exit Code";
  const hasStdout = p.stdout && p.stdout.trim().length > 0;
  const hasStderr = p.stderr && p.stderr.trim().length > 0;

  return (
    <div className="analysis-wrap">
      <div className="opt-stats">
        <Stat n={p.assembled ? "✓" : "✗"} label="Assembled" color={p.assembled ? "var(--green)" : "var(--red)"} />
        <Stat n={p.executed ? "✓" : "✗"} label="Executed" color={p.executed ? "var(--green)" : "var(--red)"} />
        <Stat n={p.exitCode ?? "—"} label={exitLabel} color={p.exitCode === 0 ? "var(--green)" : "var(--red)"} />
        <Stat n={`${p.tookMillis ?? 0}ms`} label="Run Time" />
      </div>

      <p className="sec-label">
        Real execution: the optimized assembly is assembled &amp; linked with <code>gcc</code>, then executed in a sandboxed process.
      </p>

      {p.command && (
        <div className="term-box">
          <div className="term-title">command</div>
          <pre className="term-stdout">{p.command}</pre>
        </div>
      )}

      {p.error && (
        <div className="term-box term-box-error">
          <div className="term-title">⚠ {p.error}</div>
        </div>
      )}

      {hasStdout && (
        <div className="term-box">
          <div className="term-title">stdout</div>
          <pre className="term-stdout">{p.stdout}</pre>
        </div>
      )}
      {!hasStdout && p.executed && (
        <div className="term-box">
          <div className="term-title">stdout</div>
          <pre className="term-stdout">(no output)</pre>
        </div>
      )}

      {hasStderr && (
        <div className="term-box term-box-error">
          <div className="term-title">stderr{p.assembled ? "" : " (from gcc)"}</div>
          <pre className="term-stderr">{p.stderr}</pre>
        </div>
      )}
    </div>
  );
}

// ─── ERRORS TAB ───────────────────────────────────────────────────────────────
function ErrorsTab({ r }) {
  const lex = r?.lexerErrors || [];
  const parser = r?.parserErrors || [];

  if (!lex.length && !parser.length) {
    return (
      <div className="ok-banner">
        <span style={{ fontSize: 22 }}>✅</span>
        <div>
          <strong>No errors found</strong>
          <div style={{ fontSize: 12, marginTop: 3, opacity: 0.75 }}>All pipeline stages parsed and verified successfully.</div>
        </div>
      </div>
    );
  }

  return (
    <div className="elist">
      {lex.map((e, i) => (
        <div key={`l${i}`} className="eitem lexer">
          <span className="ephase">Lexer</span>
          <div className="ebody">
            <div className="emsg">{e.message}</div>
            <div className="eline">Line {e.line}</div>
          </div>
        </div>
      ))}
      {parser.map((e, i) => (
        <div key={`p${i}`} className={`eitem ${e.phase || "syntax"}`}>
          <span className="ephase">{e.phase || "syntax"}</span>
          <div className="ebody">
            <div className="emsg">{e.message}</div>
            <div className="eline">Line {e.line}</div>
          </div>
        </div>
      ))}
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
          <span className="opt-log-icon">{icon}</span>
          {e}
        </div>
      ))}
    </div>
  );
}