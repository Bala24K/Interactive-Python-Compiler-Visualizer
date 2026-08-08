import { useRef } from "react";
import MonacoEditor from "@monaco-editor/react";

export const CODE_PRESETS = [
  {
    id: "user_give_take",
    label: "give - take arithmetic",
    code: `give = 100\ntake = 33\nprint("I love futa")\nprint(give-take)\n`,
  },
  {
    id: "for_loop",
    label: "For Loop & Sum",
    code: `total = 0\nfor i in range(1, 11):\n    total += i\nprint("Sum is:", total)\n`,
  },
  {
    id: "conditionals",
    label: "If / Elif / Else",
    code: `x = 42\nif x > 50:\n    print("Large")\nelif x > 20:\n    print("Medium")\nelse:\n    print("Small")\n`,
  },
  {
    id: "list_iter",
    label: "List Literals",
    code: `items = [10, 20, 30]\nprint("Second item:", items[1])\n`,
  },
  {
    id: "while_loop",
    label: "While Countdown",
    code: `n = 5\nwhile n > 0:\n    print("Tick", n)\n    n -= 1\nprint("Done!")\n`,
  },
];

export const DEFAULT_CODE = CODE_PRESETS[0].code;

export default function Editor({ code, onChange, onCompile, loading, activeVar }) {
  const fileRef = useRef();

  function handleUpload(e) {
    const file = e.target.files[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = (ev) => onChange(ev.target.result);
    reader.readAsText(file);
    e.target.value = "";
  }

  function onMount(editor, monaco) {
    monaco.languages.register({ id: "pylite" });
    monaco.languages.setMonarchTokensProvider("pylite", {
      keywords: ["for", "in", "print", "range", "True", "False", "if", "elif", "else", "while"],
      tokenizer: {
        root: [
          [/#.*$/, "comment"],
          [/"[^"]*"|'[^']*'/, "string"],
          [/\b(True|False)\b/, "constant"],
          [/\b(for|in|print|range|if|elif|else|while)\b/, "keyword"],
          [/\b\d+\.\d+\b/, "number.float"],
          [/\b\d+\b/, "number"],
          [/[a-zA-Z_]\w*/, "identifier"],
          [/[+\-*/]=?/, "operator"],
          [/[(){}\[\],:.]/, "delimiter"],
        ],
      },
    });

    monaco.editor.defineTheme("compiler-dark", {
      base: "vs-dark",
      inherit: true,
      rules: [
        { token: "comment", foreground: "4b5675", fontStyle: "italic" },
        { token: "string", foreground: "a5d6ff" },
        { token: "keyword", foreground: "c084fc", fontStyle: "bold" },
        { token: "constant", foreground: "818cf8" },
        { token: "number", foreground: "fb923c" },
        { token: "number.float", foreground: "fb923c" },
        { token: "identifier", foreground: "e2e8f0" },
        { token: "operator", foreground: "f472b6" },
        { token: "delimiter", foreground: "94a3b8" },
      ],
      colors: {
        "editor.background": "#0a0a12",
        "editor.foreground": "#e2e8f0",
        "editorLineNumber.foreground": "#2e2c4a",
        "editorLineNumber.activeForeground": "#64748b",
        "editor.lineHighlightBackground": "#0f0e1a",
        "editorCursor.foreground": "#818cf8",
        "editor.selectionBackground": "#1e1b4b",
        "editorIndentGuide.background1": "#1e1c2e",
        "editorIndentGuide.activeBackground1": "#2d2b45",
        "editorGutter.background": "#0a0a12",
        "editor.lineHighlightBorder": "#0f0e1a",
      },
    });

    monaco.editor.setTheme("compiler-dark");
    editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.Enter, onCompile);

    // Placeholder decoration
    const deco = editor.createDecorationsCollection([]);
    const update = () => {
      if (editor.getValue().trim() === "") {
        deco.set([
          {
            range: new monaco.Range(1, 1, 1, 1),
            options: {
              isWholeLine: true,
              before: {
                content: "  # Write or upload your code, then press ▶ Run…",
                inlineClassName: "monaco-placeholder",
              },
            },
          },
        ]);
      } else {
        deco.clear();
      }
    };
    update();
    editor.onDidChangeModelContent(update);
  }

  return (
    <div style={{ display: "flex", flexDirection: "column", height: "100%", overflow: "hidden" }}>
      <div className="pane-head">
        <div className="pane-title-group">
          <span className="pane-dot" />
          <strong>editor.py</strong>
          <span className="pane-hint">Ctrl + Enter to run</span>
        </div>

        {/* Code Presets Selector */}
        <div className="preset-selector-wrap">
          <span className="preset-label">Presets:</span>
          <select
            className="preset-select"
            onChange={(e) => {
              const selected = CODE_PRESETS.find((p) => p.id === e.target.value);
              if (selected) onChange(selected.code);
            }}
            defaultValue="user_give_take"
          >
            {CODE_PRESETS.map((p) => (
              <option key={p.id} value={p.id}>
                {p.label}
              </option>
            ))}
          </select>
        </div>

        <div className="pane-actions">
          <input ref={fileRef} type="file" accept=".py,.txt" style={{ display: "none" }} onChange={handleUpload} />
          <button className="btn btn-ghost" style={{ fontSize: 12, padding: "5px 11px" }} onClick={() => fileRef.current.click()}>
            📂 Upload .py
          </button>
        </div>
      </div>

      <div className="monaco-wrapper">
        <MonacoEditor
          language="pylite"
          value={code}
          onChange={(val) => onChange(val ?? "")}
          onMount={onMount}
          options={{
            fontSize: 14,
            fontFamily: "'JetBrains Mono','Fira Code',Consolas,monospace",
            fontLigatures: true,
            lineHeight: 23,
            minimap: { enabled: false },
            scrollBeyondLastLine: false,
            wordWrap: "on",
            renderLineHighlight: "gutter",
            cursorBlinking: "smooth",
            cursorSmoothCaretAnimation: "on",
            smoothScrolling: true,
            padding: { top: 16, bottom: 16 },
            renderWhitespace: "boundary",
            tabSize: 4,
            insertSpaces: true,
            bracketPairColorization: { enabled: true },
            guides: { indentation: true, bracketPairs: true },
            overviewRulerLanes: 0,
            scrollbar: { verticalScrollbarSize: 5, horizontalScrollbarSize: 5 },
          }}
          theme="compiler-dark"
        />
      </div>
    </div>
  );
}