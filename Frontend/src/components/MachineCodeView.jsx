import React, { useState } from "react";

// Known x86-64 opcode byte definitions and explanations
const OPCODE_DATABASE = {
  "48": { name: "REX.W Prefix", desc: "Sets 64-bit operand size (0100 1 0 0 0 in binary: W=1 indicates 64-bit ALU/MOV operation)." },
  "89": { name: "MOV r/m64, r64", desc: "Moves a 64-bit register value into a register or memory location specified by ModR/M." },
  "8b": { name: "MOV r64, r/m64", desc: "Loads a 64-bit value from memory/register into the target destination register." },
  "b8": { name: "MOV imm32 to r32/r64", desc: "Loads a 32-bit immediate constant into %eax (which automatically zero-extends into %rax)." },
  "83": { name: "ALU imm8 Extension", desc: "Executes sign-extended 8-bit immediate operation on 64-bit register (SUB/ADD/CMP)." },
  "29": { name: "SUB r/m64, r64", desc: "Subtracts source 64-bit register from destination register." },
  "01": { name: "ADD r/m64, r64", desc: "Adds source 64-bit register into destination register." },
  "31": { name: "XOR r/m64, r64", desc: "Bitwise XOR. When applied to identical registers (e.g. %rax, %rax), clears register to 0 in 1 cycle." },
  "e8": { name: "CALL rel32", desc: "Pushes return address to stack and calls procedure at 32-bit relative signed offset." },
  "c9": { name: "LEAVE", desc: "High-level procedure cleanup: executes mov %rbp, %rsp followed by pop %rbp." },
  "c3": { name: "RET", desc: "Pops return address from stack and returns control back to the caller." },
  "55": { name: "PUSH %rbp", desc: "Pushes standard x86-64 base pointer register onto the stack." },
  "5d": { name: "POP %rbp", desc: "Restores saved base pointer from stack." },
  "e5": { name: "ModR/M (%rsp, %rbp)", desc: "Mod 11 [Direct Register], Reg 100 [%rsp], R/M 101 [%rbp]." },
  "ec": { name: "ModR/M Stack Operands", desc: "Mod 11 [Direct Register], Opcode Extension /5 (SUB), R/M 100 [%rsp]." },
  "d0": { name: "ModR/M (%rdx, %rax)", desc: "Mod 11 [Direct Register], Reg 010 [%rdx], R/M 000 [%rax]." },
  "c0": { name: "ModR/M (%rax, %rax)", desc: "Mod 11 [Direct Register], Reg 000 [%rax], R/M 000 [%rax]." },
};

export default function MachineCodeView({ r, hoveredRegister }) {
  const [viewMode, setViewMode] = useState("optimized"); // "optimized" | "raw"
  const [activeByte, setActiveByte] = useState(null);

  const optLines = r?.machineCodeOptimized || r?.machineCode || [];
  const rawLines = r?.machineCode || [];
  const optBytes = r?.machineByteCountOptimized || r?.machineByteCount || 0;
  const rawBytes = r?.machineByteCount || 0;
  const optInstrs = r?.machineInstrCountOptimized || r?.machineInstrCount || 0;
  const rawInstrs = r?.machineInstrCount || 0;

  const activeLines = viewMode === "optimized" ? optLines : rawLines;
  const activeBytesCount = viewMode === "optimized" ? optBytes : rawBytes;
  const activeInstrsCount = viewMode === "optimized" ? optInstrs : rawInstrs;
  const byteDelta = rawBytes - optBytes;

  if (!activeLines.length) {
    return (
      <div className="rp-empty">
        <span className="rp-empty-icon">⚙</span>
        <p>No machine code binary generated.</p>
      </div>
    );
  }

  return (
    <div className="tac-wrap">
      {/* Top Machine Code Stats */}
      <div className="opt-stats">
        <Stat n={activeBytesCount} label={viewMode === "optimized" ? "Resultant Bytes" : "Raw Bytes"} />
        <Stat n={activeInstrsCount} label="Instructions" />
        {byteDelta > 0 && <Stat n={`-${byteDelta}B`} label="Size Saved" color="#34d399" />}
        <Stat n="x86-64" label="Architecture" />
        <Stat n="ELF64" label="Format" />
      </div>

      {/* Interactive Legend & Column Header Bar */}
      <div className="mc-legend-header">
        <div className="mc-legend-col mc-col-num">#</div>
        <div className="mc-legend-col mc-col-addr">
          <span className="mc-col-badge">VIRTUAL ADDRESS</span>
          <span className="mc-col-hint">ELF .text 0x401000 base</span>
        </div>
        <div className="mc-legend-col mc-col-hex">
          <span className="mc-col-badge">HEX BYTES (OPCODE)</span>
          <span className="mc-col-hint">Hover byte for opcode explanation</span>
        </div>
        <div className="mc-legend-col mc-col-dis">
          <span className="mc-col-badge">DISASSEMBLY</span>
          <span className="mc-col-hint">AT&amp;T x86-64 Mnemonic</span>
        </div>

        {r?.machineCodeOptimized && (
          <div className="mc-toggle-wrap">
            <TogglePill
              value={viewMode}
              options={[
                { value: "optimized", label: "⚡ Resultant" },
                { value: "raw", label: "📄 Raw" },
              ]}
              onChange={setViewMode}
            />
          </div>
        )}
      </div>

      {/* Byte Inspector Tooltip Card if hovering an opcode */}
      {activeByte && (
        <div className="mc-byte-tooltip-card">
          <div className="mc-byte-top">
            <span className="mc-byte-hex-badge">{activeByte.byte.toUpperCase()}</span>
            <strong>{activeByte.info.name}</strong>
          </div>
          <p className="mc-byte-desc">{activeByte.info.desc}</p>
        </div>
      )}

      {/* Assembly Hex + Disassembly Listing */}
      <div className="tac-listing mc-listing">
        {activeLines.map((ln, i) => {
          const parts = parseMcLine(ln);
          const isRegHovered = hoveredRegister && parts && parts.dis.includes(hoveredRegister);

          return (
            <div key={i} className={`tac-line ${getLineClass(ln)} ${isRegHovered ? "tac-line-target" : ""}`}>
              <span className="tac-num">{i + 1}</span>

              {parts ? (
                <div className="tac-text mc-split-row">
                  <span className="mc-addr-cell">{parts.addr}:</span>

                  {/* Interactive Byte Chips */}
                  <span className="mc-hex-cell">
                    {parts.bytes.map((b, byteIdx) => {
                      const lower = b.toLowerCase();
                      const info = OPCODE_DATABASE[lower] || {
                        name: `Immediate / Displacement Byte (0x${b.toUpperCase()})`,
                        desc: `Operand immediate constant or relative address offset encoded in little-endian order.`,
                      };

                      return (
                        <span
                          key={byteIdx}
                          className="mc-byte-chip"
                          onMouseEnter={() => setActiveByte({ byte: b, info })}
                          onMouseLeave={() => setActiveByte(null)}
                        >
                          {b}
                        </span>
                      );
                    })}
                  </span>

                  <span className="mc-dis-cell">{parts.dis}</span>
                </div>
              ) : (
                <span className="tac-text">{ln}</span>
              )}
            </div>
          );
        })}
      </div>
    </div>
  );
}

function parseMcLine(ln) {
  const m = ln.match(/^\s+([0-9a-f]{8}):\s+((?:[0-9a-f]{2}\s)+)\s+(.*)/i);
  if (!m) return null;
  const bytes = m[2].trim().split(/\s+/);
  return { addr: m[1], bytes, dis: m[3].trim() };
}

function getLineClass(ln) {
  const t = ln.trim();
  if (t.startsWith("#")) return "tac-comment";
  if (/^[0-9a-f]{8}\s*$/.test(t) || t.endsWith(":")) return "tac-label";
  if (/\s+(jmp|j[a-z]+)\s/.test(t)) return "tac-jump";
  if (/\s+(call|ret|leave)\s*/.test(t)) return "asm-call";
  if (/\s+nop\s/.test(t)) return "tac-comment";
  return "mc-line";
}

function Stat({ n, label, color }) {
  return (
    <div className="opt-stat">
      <span className="opt-num" style={color ? { color } : undefined}>{n}</span>
      <span className="opt-label">{label}</span>
    </div>
  );
}

function TogglePill({ value, options, onChange }) {
  return (
    <div className="toggle-pill">
      {options.map((o) => (
        <button
          key={o.value}
          className={`toggle-pill-btn ${value === o.value ? "on" : ""}`}
          onClick={() => onChange(o.value)}
        >
          {o.label}
        </button>
      ))}
    </div>
  );
}
