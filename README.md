# Interactive Python Compiler & Visualizer

A full-stack, end-to-end interactive compiler and educational visualization workbench that compiles a Python-like language down to x86-64 machine code, rendering every stage of the compilation pipeline in real time.

---

## 🌟 Overview

This project provides an interactive laboratory for understanding modern compiler architecture. As code is written in the Monaco-based IDE, the compiler executes a full multi-stage pipeline—from lexical analysis to native ELF64 machine code encoding and sandboxed GCC execution—exposing intermediate data structures and visual graphs at each step.

```
Source Code
    │
    ▼
[ Lexer ] ───► Tokens & Lexical Diagnostics
    │
    ▼
[ Parser ] ──► LL(1) Parse Table, FIRST/FOLLOW Sets & Hierarchical AST
    │
    ▼
[ Semantic Analysis ] ──► Scoped Symbol Table & Type System
    │
    ▼
[ TAC Generator ] ──► Three-Address Code (Raw IR)
    │
    ▼
[ IR Optimizer ] ──► Fixed-point Constant Folding, Algebraic Simp., Copy Prop., CSE
    │
    ▼
[ Control Flow & SSA ] ──► Basic Blocks, Dominance Frontiers, φ-Placement & Renaming
    │
    ▼
[ Data-Flow Analysis ] ──► DEF, USE, LIVE-IN, LIVE-OUT, REACH-IN, REACH-OUT
    │
    ▼
[ Register Allocator ] ──► Chaitin-Briggs Graph Coloring & Live Interval Ranges
    │
    ▼
[ Code Generator ] ──► x86-64 AT&T Assembly Emission
    │
    ▼
[ Peephole Optimizer ] ──► 7-Rule Target Assembly Optimizer
    │
    ▼
[ Machine Code Encoder ] ──► x86-64 Opcode Encoding, Hex Byte Stream & Disassembly
    │
    ▼
[ Native Execution ] ──► GCC Assembly, Linking & Real Program Execution
```

---

## 🚀 Key Features

### 🌲 1. Hierarchical AST Visualization
* **Split View**: Side-by-side **Cytoscape DAG Graph** and **Collapsible Hierarchy Tree Explorer**.
* **Clean Node Breakdown**: Decomposes statements into explicit AST nodes (`Assignment` → `Identifier` + `IntLiteral`, `BinaryExpression`, `PrintStatement`, `ForStatement`, `WhileStatement`, `IfStatement`).
* **Interactive Operations**: One-click **Copy ASCII Tree**, node search/filtering, and variable highlighting.

### 🧭 2. Interactive 15-Stage Pipeline Navigator
* Persistent breadcrumb navigation bar tracking all 15 stages:
  `Source → Lexer → Parser → AST → Semantic → TAC → Optimizer → SSA → CFG → Data-Flow → Reg Alloc → Assembly → Peephole → Machine Code → Output`.
* Live badges showing item counts (e.g. `14 tokens`, `9 AST nodes`, `8 TAC instrs`, `-25% opt`, `0 spills`, `144 B`).

### ✨ 3. Cross-Stage Variable Tracking & Lifecycle Matrix
* Click any variable in the editor, AST, or tracker bar to trace it end-to-end:
  $$\text{Source Code} \longrightarrow \text{Token} \longrightarrow \text{Symbol Table} \longrightarrow \text{AST} \longrightarrow \text{TAC} \longrightarrow \text{SSA Version} \longrightarrow \text{Live Range} \longrightarrow \text{CPU Register} \longrightarrow \text{x86-64 Instruction}$$
* Highlights the variable simultaneously across every pipeline tab.

### ⬡ 4. Interactive Control Flow Graph (CFG) & Dominator Trees
* Cytoscape-powered CFG with basic blocks, condition diamonds, and loop back-edges.
* Clicking any block highlights:
  * **Immediate Dominator ($idom$)**
  * **Dominance Frontier ($DF$)**
  * **Predecessors & Successors**
* Toggleable **Dominator Tree Hierarchy** graph.

### ▦ 5. Full Data-Flow Analysis Matrix
* Replaces simple summaries with explicit computation cards and a comparison matrix:
  * **$\text{DEF}$**: Variables assigned in block $B$
  * **$\text{USE}$**: Variables read before assignment in block $B$
  * **$\text{LIVE-IN}$**: $\text{LiveIn}(B) = \text{Use}(B) \cup (\text{LiveOut}(B) \setminus \text{Def}(B))$
  * **$\text{LIVE-OUT}$**: $\text{LiveOut}(B) = \bigcup_{S \in \text{Succ}(B)} \text{LiveIn}(S)$
  * **$\text{REACH-IN}$**: $\text{ReachIn}(B) = \bigcup_{P \in \text{Pred}(B)} \text{ReachOut}(P)$
  * **$\text{REACH-OUT}$**: $\text{ReachOut}(B) = \text{Gen}(B) \cup (\text{ReachIn}(B) \setminus \text{Kill}(B))$

### ◈ 6. Register Allocation & Liveness Workbench
* **Register Hover Highlight**: Hovering any hardware register (`%rax`, `%r10`, `%rdx`, `%rbx`, etc.) highlights all assembly instructions and interference graph nodes utilizing it.
* **Variable Live Ranges Gantt Chart**: Visual timeline of variable intervals across TAC instruction indices.
* **Animated Graph Coloring Simulator**: Step-by-step interactive visualizer for Chaitin-Briggs graph coloring ($\text{Simplify} \to \text{Spill} \to \text{Select}$).

### ⚡ 7. Optimization Diff & Peephole Rules Audit
* **Side-by-Side Diffs**: Before vs. After diff for both **TAC** and **Assembly** with net $\%$ instruction reduction.
* **Peephole Rules Audit**: Evaluates 7 target architectural rules (Redundant MOV, MOV-MOV Chain, Strength Reduction, Dead NOPs, Redundant Zero-Extension, Jump-to-Next, Load-After-Store) and explains why code is already optimal when 0 passes are needed.

### ⚙ 8. Machine Code & Opcode Byte Inspector
* Address (`0x401000`), Hex Bytes, and Disassembly layout.
* Interactive tooltips explaining opcode components (REX.W prefix `48`, `mov` opcode `89`, ModR/M byte `e5`, and little-endian immediate bytes `64 00 00 00` = `100`).

### 📊 9. Compiler Statistics Dashboard
* Global modal summarizing metrics across all phases: Tokens count, AST node count, TAC instruction reduction, basic blocks, SSA variables, hardware registers used, spills ($0$ spills), and machine code binary size.

---

## 🛠 Tech Stack

| Layer | Technologies |
| :--- | :--- |
| **Frontend** | React 18, Vite, Monaco Editor, Cytoscape.js, Cytoscape-Dagre, Vanilla CSS |
| **Middleware** | Node.js, Express, Axios, Multer, CORS |
| **Backend** | Java 17+, Spring Boot, Jackson, Maven, GCC |

---

## 📂 Project Structure

```
.
├── CompilerBackend/                # Java Spring Boot Compiler Core
│   ├── src/main/java/com/compiler/
│   │   ├── AST.java                # AST node hierarchy definitions
│   │   ├── Lexer.java              # Tokenizer & lexical error detector
│   │   ├── Parser.java             # LL(1) grammar, FIRST/FOLLOW, parse table
│   │   ├── SymbolTable.java        # Scoped symbol table & type checking
│   │   ├── TAC.java & TACGen.java  # Three-Address Code generator
│   │   ├── Optimizer.java          # IR fixed-point optimizations
│   │   ├── CFG.java                # Control flow graph builder
│   │   ├── DataFlowAnalysis.java   # Liveness & reaching definitions
│   │   ├── SSA.java                # SSA dominator tree, DF, φ-placement
│   │   ├── RegisterAllocator.java  # Interference graph & Chaitin coloring
│   │   ├── TargetCode.java & Gen   # x86-64 assembly emitter
│   │   ├── TargetOptimizer.java    # 7-pass peephole optimizer
│   │   ├── MachineCode.java        # x86-64 binary encoder
│   │   ├── ProgramRunner.java      # GCC assembly & sandboxed execution
│   │   └── Main.java / Server.java # Spring Boot REST endpoints
│   └── pom.xml
│
├── Frontend/                       # React + Vite Interactive IDE
│   ├── src/
│   │   ├── components/
│   │   │   ├── Editor.jsx          # Monaco IDE with syntax rules & presets
│   │   │   ├── PipelineNav.jsx     # 15-stage interactive breadcrumbs
│   │   │   ├── VariableTracker.jsx # Cross-stage variable tracking & lifecycle
│   │   │   ├── ASTView.jsx         # Decomposed AST graph & tree explorer
│   │   │   ├── CFGView.jsx         # CFG & Dominator tree visualizer
│   │   │   ├── DataFlowView.jsx    # DEF/USE/LIVE-IN/LIVE-OUT matrix
│   │   │   ├── RegAllocView.jsx    # Register coloring, live range timeline
│   │   │   ├── OptimizationDiffView.jsx # Side-by-side Before/After diff
│   │   │   ├── PeepholeView.jsx    # 7-rule peephole audit catalog
│   │   │   ├── MachineCodeView.jsx # Opcode byte tooltips & hex breakdown
│   │   │   ├── SSAView.jsx         # SSA explanation & phi placements
│   │   │   ├── StatsDashboard.jsx  # Metrics dashboard modal
│   │   │   └── ResultPanel.jsx     # Master workbench & tab coordinator
│   │   ├── App.jsx & App.css
│   │   └── main.jsx
│   ├── index.html
│   ├── vite.config.js
│   └── package.json
│
├── MiddleWare/                     # Node.js Express API Proxy
│   ├── index.js                    # Route forwarding, uploads, health check
│   └── package.json
│
└── .gitignore                      # Clean repository filter
```

---

## 🚦 Getting Started

### Prerequisites
* **Java 17+** and **Maven**
* **Node.js 18+** and **npm**
* **GCC** (optional, for native x86-64 execution)

### 1. Clone the Repository
```bash
git clone https://github.com/Bala24K/Interactive-Python-Compiler-Visualizer.git
cd Interactive-Python-Compiler-Visualizer
```

### 2. Start the Backend (Java / Spring Boot)
```bash
cd CompilerBackend
mvn spring-boot:run
```
*Backend runs on `http://localhost:7070`*

### 3. Start the Middleware (Node.js)
```bash
cd ../MiddleWare
npm install
npm start
```
*Middleware runs on `http://localhost:3001`*

### 4. Start the Frontend (React / Vite)
```bash
cd ../Frontend
npm install
npm run dev
```
*Open `http://localhost:5173` in your browser.*

---

## 📝 Example Code

Try running this code in the editor to see the full decomposition, constant folding, and register allocation:

```python
give = 100
take = 33
print("I love futa")
print(give - take)
```

Or test loop accumulation and control flow:

```python
total = 0
for i in range(1, 11):
    total += i
print("Sum 1..10 is:", total)
```

---

## 📄 License

This project is open-source and available under the [MIT License](LICENSE).
