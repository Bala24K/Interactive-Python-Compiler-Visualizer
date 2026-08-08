package com.compiler;

import com.compiler.AST.*;
import com.compiler.TAC.*;

import java.util.List;

/**
 * TACGenerator: AST → TAC.Program
 *
 * Produces a flat list of three-address instructions from the parsed AST.
 * Temporaries are named _t0, _t1, … and labels are _L0, _L1, …
 *
 * Design decisions:
 * - One class, no sub-visitors: keeps the code compact and tightly coupled to
 * AST shape.
 * - Range-based for loops expand to RANGE_INIT + loop with ITER_HAS_NEXT /
 * ITER_NEXT.
 * - List literals are stored element-by-element into a base array temporary.
 * - print() with multiple args emits one PARAM per arg followed by a single
 * PRINT(count).
 */
public class TACGenerator {

    private final TAC.Program prog = new TAC.Program();
    private int tempCount = 0;
    private int labelCount = 0;

    // ── Entry point ────────────────────────────────────────────────────────────

    public static TAC.Program generate(ProgramNode program) {
        return new TACGenerator().run(program);
    }

    private TAC.Program run(ProgramNode p) {
        prog.add(Instr.comment("BEGIN"));
        emitStmts(p.statements);
        prog.add(Instr.comment("END"));
        return prog;
    }

    // ── Helpers ────────────────────────────────────────────────────────────────

    private String newTemp() {
        return "_t" + tempCount++;
    }

    private String newLabel() {
        return "_L" + labelCount++;
    }

    private void emit(Instr i) {
        prog.add(i);
    }

    // ── Statement dispatch ─────────────────────────────────────────────────────

    private void emitStmts(List<StmtNode> stmts) {
        for (StmtNode s : stmts)
            emitStmt(s);
    }

    private void emitStmt(StmtNode s) {
        if (s instanceof AssignStmtNode a) {
            emitAssign(a);
        } else if (s instanceof PrintStmtNode p) {
            emitPrint(p);
        } else if (s instanceof ForStmtNode f) {
            emitFor(f);
        } else if (s instanceof WhileStmtNode w) {
            emitWhile(w);
        } else if (s instanceof IfStmtNode i) {
            emitIf(i);
        } else if (s instanceof ExprStmtNode e) {
            // side-effect expression (e.g. bare function call)
            emitExpr(e.expr);
        }
        // ElifStmtNode / ElseStmtNode are never reached as top-level stmts
    }

    // ── Assignment ─────────────────────────────────────────────────────────────

    private void emitAssign(AssignStmtNode a) {
        emit(Instr.comment("line " + a.line + ": " + a.ident + " " + opStr(a.op) + " …"));
        String rhs = emitExpr(a.expr);

        switch (a.op) {
            case ASSIGN -> emit(Instr.copy(a.ident, rhs, a.line));
            case PLUS_ASSIGN -> {
                String t = newTemp();
                emit(Instr.binary(OpKind.ADD, t, a.ident, rhs, a.line));
                emit(Instr.copy(a.ident, t, a.line));
            }
            case MINUS_ASSIGN -> {
                String t = newTemp();
                emit(Instr.binary(OpKind.SUB, t, a.ident, rhs, a.line));
                emit(Instr.copy(a.ident, t, a.line));
            }
        }
    }

    // ── Print ──────────────────────────────────────────────────────────────────

    private void emitPrint(PrintStmtNode p) {
        emit(Instr.comment("line " + p.line + ": print(…)"));
        for (ExprNode arg : p.args) {
            String v = emitExpr(arg);
            emit(Instr.param(v, p.line));
        }
        emit(Instr.print(p.args.size(), p.line));
    }

    // ── For loop ───────────────────────────────────────────────────────────────

    private void emitFor(ForStmtNode f) {
        emit(Instr.comment("line " + f.line + ": for " + f.loopVar + " in …"));

        // Determine iterable: if it's range(…) emit RANGE_INIT, else treat as list/iter
        String iterVar;
        if (f.iterable instanceof RangeExprNode r) {
            iterVar = newTemp();
            String start = r.args.size() >= 1 ? emitExpr(r.args.get(0)) : "0";
            String stop = r.args.size() >= 2 ? emitExpr(r.args.get(1)) : start;
            String step = r.args.size() >= 3 ? emitExpr(r.args.get(2)) : "1";
            if (r.args.size() == 1) {
                // range(n) → range(0, n, 1)
                start = "0";
                stop = emitExpr(r.args.get(0));
            }
            emit(new Instr(OpKind.RANGE_INIT, iterVar, start, stop, f.line));
        } else {
            iterVar = emitExpr(f.iterable);
        }

        String loopLabel = newLabel();
        String exitLabel = newLabel();
        String hasNextTmp = newTemp();

        emit(Instr.label(loopLabel));
        emit(Instr.iterHasNext(hasNextTmp, iterVar, f.line));
        emit(Instr.ifFalse(hasNextTmp, exitLabel, f.line));
        // Advance iterator and bind loop variable
        emit(Instr.iterNext(f.loopVar, iterVar, f.line));

        emitStmts(f.body);

        emit(Instr.jump(loopLabel));
        emit(Instr.label(exitLabel));
    }

    // ── While loop ────────────────────────────────────────────────────────────

    private void emitWhile(WhileStmtNode w) {
        emit(Instr.comment("line " + w.line + ": while …"));
        String loopLabel = newLabel();
        String exitLabel = newLabel();

        emit(Instr.label(loopLabel));
        String cond = emitExpr(w.condition);
        emit(Instr.ifFalse(cond, exitLabel, w.line));

        emitStmts(w.body);

        emit(Instr.jump(loopLabel));
        emit(Instr.label(exitLabel));
    }

    // ── If / elif / else ──────────────────────────────────────────────────────

    private void emitIf(IfStmtNode i) {
        emit(Instr.comment("line " + i.line + ": if …"));
        String endLabel = newLabel(); // after the entire if-chain

        // First branch
        String nextLabel = (i.elifs.isEmpty() && i.elseStmt == null) ? endLabel : newLabel();
        String cond = emitExpr(i.condition);
        emit(Instr.ifFalse(cond, nextLabel, i.line));
        emitStmts(i.body);
        emit(Instr.jump(endLabel));

        // Elif branches
        for (int k = 0; k < i.elifs.size(); k++) {
            ElifStmtNode elif = i.elifs.get(k);
            emit(Instr.label(nextLabel));
            String elifNext = (k == i.elifs.size() - 1 && i.elseStmt == null)
                    ? endLabel
                    : newLabel();
            String elifCond = emitExpr(elif.condition);
            emit(Instr.ifFalse(elifCond, elifNext, elif.line));
            emitStmts(elif.body);
            emit(Instr.jump(endLabel));
            nextLabel = elifNext;
        }

        // Else
        if (i.elseStmt != null) {
            emit(Instr.label(nextLabel));
            emitStmts(i.elseStmt.body);
        }

        emit(Instr.label(endLabel));
    }

    // ── Expression evaluation — returns the name of the temp/var holding result ─

    /**
     * Emits instructions to evaluate {@code e} and returns the operand
     * (temporary or variable name) that holds the result.
     */
    private String emitExpr(ExprNode e) {
        if (e instanceof LiteralNode l) {
            // Inline literals as operands wherever possible (constant folding will
            // clean these up). For now always materialise into a temp so the TAC
            // stays in strict 3-address form.
            String t = newTemp();
            emit(Instr.loadImm(t, l.rawValue, l.line));
            return t;
        }

        if (e instanceof IdentNode id) {
            // Variable reference — use directly as operand.
            return id.name;
        }

        if (e instanceof BinOpNode b) {
            String left = emitExpr(b.left);
            String right = emitExpr(b.right);
            String dest = newTemp();
            OpKind op = mapOp(b.op);
            emit(Instr.binary(op, dest, left, right, b.line));
            return dest;
        }

        if (e instanceof ListLitNode ll) {
            // Emit each element; represent the list as its first-element address.
            // A future backend can replace this with actual array allocation.
            String arr = newTemp();
            emit(Instr.comment("list literal → " + arr));
            for (int k = 0; k < ll.elements.size(); k++) {
                String val = emitExpr(ll.elements.get(k));
                // ARRAY_STORE: arr[k] = val
                emit(new Instr(OpKind.ARRAY_STORE, val, arr, String.valueOf(k), ll.line));
            }
            return arr;
        }

        if (e instanceof IndexNode idx) {
            String base = emitExpr(idx.base);
            String index = emitExpr(idx.index);
            String dest = newTemp();
            emit(Instr.arrayLoad(dest, base, index, idx.line));
            return dest;
        }

        if (e instanceof RangeExprNode r) {
            // range() used as a standalone expression (not in for-loop)
            String iterVar = newTemp();
            String start = r.args.size() >= 1 ? emitExpr(r.args.get(0)) : "0";
            String stop = r.args.size() >= 2 ? emitExpr(r.args.get(1)) : start;
            if (r.args.size() == 1) {
                start = "0";
                stop = emitExpr(r.args.get(0));
            }
            emit(new Instr(OpKind.RANGE_INIT, iterVar, start, stop, r.line));
            return iterVar;
        }

        // Fallback
        String t = newTemp();
        emit(Instr.loadImm(t, "?", 0));
        return t;
    }

    // ── Op mapping ─────────────────────────────────────────────────────────────

    private static OpKind mapOp(String op) {
        return switch (op) {
            case "+" -> OpKind.ADD;
            case "-" -> OpKind.SUB;
            case "*" -> OpKind.MUL;
            case "/" -> OpKind.DIV;
            case "%" -> OpKind.MOD;
            case "==" -> OpKind.EQ;
            case "!=" -> OpKind.NEQ;
            case "<" -> OpKind.LT;
            case "<=" -> OpKind.LE;
            case ">" -> OpKind.GT;
            case ">=" -> OpKind.GE;
            default -> OpKind.ADD;
        };
    }

    private static String opStr(AST.AssignOp op) {
        return switch (op) {
            case ASSIGN -> "=";
            case PLUS_ASSIGN -> "+=";
            case MINUS_ASSIGN -> "-=";
        };
    }
}