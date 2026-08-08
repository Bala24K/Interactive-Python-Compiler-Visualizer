import { useState, useRef, useCallback, useEffect } from "react";
import Editor, { DEFAULT_CODE } from "./components/Editor.jsx";
import ResultPanel, { PHASES } from "./components/ResultPanel.jsx";
import PipelineNav from "./components/PipelineNav.jsx";
import VariableTracker, { extractVariables } from "./components/VariableTracker.jsx";
import StatsDashboard from "./components/StatsDashboard.jsx";

const API = "/api";
const PHASE = { IDLE: "idle", RUNNING: "running", DONE: "done" };

export default function App() {
  const [code, setCode] = useState(DEFAULT_CODE);
  const [result, setResult] = useState(null);
  const [phase, setPhase] = useState(PHASE.IDLE);
  const [apiStatus, setApiStatus] = useState("unknown");
  const [leftWidth, setLeftWidth] = useState(48);

  // Navigation & Cross-stage tracking states
  const [activePhase, setActivePhase] = useState("syntax");
  const [activeTab, setActiveTab] = useState("ast");
  const [activeVar, setActiveVar] = useState("give"); // Default track 'give' on load
  const [hoveredRegister, setHoveredRegister] = useState(null);
  const [showStatsModal, setShowStatsModal] = useState(false);

  // Check health and run initial compilation
  useEffect(() => {
    setApiStatus("loading");
    fetch(`${API}/health`)
      .then((r) => r.json())
      .then((d) => {
        setApiStatus(d.node === "ok" && d.java === "ok" ? "ok" : "warn");
        // Trigger initial compilation so workbench is immediately populated
        doCompile(DEFAULT_CODE);
      })
      .catch(() => {
        setApiStatus("error");
        doCompile(DEFAULT_CODE);
      });
  }, []);

  const doCompile = useCallback(async (sourceCode) => {
    if (!sourceCode || !sourceCode.trim()) return;
    setPhase(PHASE.RUNNING);
    try {
      const res = await fetch(`${API}/compile`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ code: sourceCode }),
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || "Compile failed");
      setResult(data);
    } catch (err) {
      setResult({
        tokens: [],
        symbolTable: [],
        ast: null,
        cfg: null,
        firstFollow: null,
        parsingTable: null,
        lexerErrors: [],
        parserErrors: [{ message: err.message, line: 0, phase: "network" }],
      });
    } finally {
      setPhase(PHASE.DONE);
    }
  }, []);

  const compile = useCallback(() => {
    doCompile(code);
  }, [code, doCompile]);

  // Stage navigation from Pipeline Breadcrumbs
  const handleNavigateStage = (phaseId, tabId) => {
    setActivePhase(phaseId);
    setActiveTab(tabId);
  };

  // Dragging split pane
  const dragging = useRef(false);
  const wrapRef = useRef(null);

  const onDragStart = useCallback((e) => {
    e.preventDefault();
    dragging.current = true;
    document.body.style.cursor = "col-resize";
    document.body.style.userSelect = "none";
  }, []);

  useEffect(() => {
    const move = (e) => {
      if (!dragging.current || !wrapRef.current) return;
      const rect = wrapRef.current.getBoundingClientRect();
      const pct = ((e.clientX - rect.left) / rect.width) * 100;
      setLeftWidth(Math.min(72, Math.max(28, pct)));
    };
    const up = () => {
      if (!dragging.current) return;
      dragging.current = false;
      document.body.style.cursor = "";
      document.body.style.userSelect = "";
    };
    window.addEventListener("mousemove", move);
    window.addEventListener("mouseup", up);
    return () => {
      window.removeEventListener("mousemove", move);
      window.removeEventListener("mouseup", up);
    };
  }, []);

  const errCount = result
    ? (result.lexerErrors?.length || 0) + (result.parserErrors?.length || 0)
    : 0;

  const variables = extractVariables(result);

  const statusLabel =
    {
      ok: "Services online",
      warn: "Java unreachable",
      error: "Middleware down",
      loading: "Connecting…",
      unknown: "",
    }[apiStatus] || "";

  return (
    <div className="app">
      {/* Top Main Navigation Header */}
      <header className="header">
        <div className="header-brand">
          <div className="header-icon">
            <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2">
              <polyline points="16 18 22 12 16 6" />
              <polyline points="8 6 2 12 8 18" />
            </svg>
          </div>
          <span className="header-title">Compiler IDE &amp; Analyzer</span>
          <span className="header-lang">Python-lite → x86-64</span>
        </div>

        <div className="header-spacer" />

        <div className="header-right">
          <div className={`status-dot-wrap ${apiStatus}`}>
            <div className="status-dot" />
            <span className="status-label">{statusLabel}</span>
          </div>

          <button
            className="btn btn-ghost stats-top-btn"
            onClick={() => setShowStatsModal(true)}
            title="Open Complete Compiler Statistics"
          >
            📊 Metrics
          </button>

          <button
            className="run-btn"
            onClick={compile}
            disabled={phase === PHASE.RUNNING || !code.trim()}
          >
            {phase === PHASE.RUNNING ? (
              <>
                <span className="run-spin" />
                Compiling…
              </>
            ) : (
              <>
                <span className="run-icon">▶</span>
                Run Compiler
              </>
            )}
          </button>
        </div>
      </header>

      {/* Interactive Pipeline Stage Navigator */}
      <PipelineNav
        activeTab={activeTab}
        onNavigate={handleNavigateStage}
        result={result}
        loading={phase === PHASE.RUNNING}
        onOpenStats={() => setShowStatsModal(true)}
        activeVar={activeVar}
      />

      {/* Cross-Stage Variable Tracker Bar */}
      <VariableTracker
        variables={variables}
        activeVar={activeVar}
        onSelectVar={setActiveVar}
        result={result}
        onNavigateToStage={handleNavigateStage}
      />

      {/* Main Split Workbench Area */}
      <div className="workspace" ref={wrapRef}>
        <div className="output-pane" style={{ width: `${leftWidth}%` }}>
          <ResultPanel
            result={result}
            loading={phase === PHASE.RUNNING}
            defaultPhase={errCount > 0 ? "diagnostics" : activePhase}
            activePhase={activePhase}
            setActivePhase={setActivePhase}
            activeTab={activeTab}
            setActiveTab={setActiveTab}
            activeVar={activeVar}
            onSelectVar={setActiveVar}
            hoveredRegister={hoveredRegister}
            setHoveredRegister={setHoveredRegister}
          />
        </div>

        <div className="divider" onMouseDown={onDragStart} />

        <div className="editor-pane">
          <Editor
            code={code}
            onChange={(newCode) => {
              setCode(newCode);
            }}
            onCompile={compile}
            loading={phase === PHASE.RUNNING}
            activeVar={activeVar}
          />

          {phase === PHASE.DONE && result && (
            <div className={`compile-bar ${errCount > 0 ? "compile-bar-err" : "compile-bar-ok"}`}>
              <div className="compile-bar-icon">{errCount > 0 ? "✕" : "✓"}</div>
              <div className="compile-bar-text">
                <span className="compile-bar-title">
                  {errCount > 0
                    ? `${errCount} error${errCount > 1 ? "s" : ""} found`
                    : "Compilation completed successfully"}
                </span>
                <span className="compile-bar-meta">
                  {result.tokens?.length || 0} tokens · {result.symbolTable?.length || 0} symbols ·{" "}
                  {result.targetCodeOptimized?.length || result.targetCode?.length || 0} asm lines
                </span>
              </div>
            </div>
          )}
        </div>
      </div>

      {/* Modal Statistics Dashboard */}
      {showStatsModal && (
        <StatsDashboard
          result={result}
          onClose={() => setShowStatsModal(false)}
          onNavigate={handleNavigateStage}
        />
      )}
    </div>
  );
}