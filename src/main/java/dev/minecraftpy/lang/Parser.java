package dev.minecraftpy.lang;

import dev.minecraftpy.lang.Ast.*;
import dev.minecraftpy.lang.Lexer.FPart;
import dev.minecraftpy.lang.Lexer.T;
import dev.minecraftpy.lang.Lexer.Tok;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Recursive-descent parser for the Python-like language. */
public final class Parser {
    private static final Set<String> KW = Set.of("if", "elif", "else", "while", "for", "in", "def", "return", "break",
            "continue", "pass", "and", "or", "not", "is", "try", "except", "finally", "import", "from", "as", "global",
            "raise", "lambda");
    private static final Set<String> AUG = Set.of("+=", "-=", "*=", "/=", "//=", "%=", "**=");

    private final List<Tok> t;
    private int p;

    private Parser(List<Tok> t) {
        this.t = t;
    }

    public static List<Stmt> parse(String src) {
        Parser ps = new Parser(Lexer.lex(src));
        List<Stmt> out = new ArrayList<>();
        while (ps.cur().type() != T.EOF) ps.statement(out);
        return out;
    }

    // ---- token helpers ----
    private Tok cur() { return t.get(p); }
    private Tok peek(int n) { return t.get(Math.min(p + n, t.size() - 1)); }
    private boolean isOp(String s) { Tok k = cur(); return k.type() == T.OP && k.text().equals(s); }
    private boolean isKw(String s) { Tok k = cur(); return k.type() == T.NAME && k.text().equals(s); }
    private boolean acceptOp(String s) { if (isOp(s)) { p++; return true; } return false; }
    private boolean acceptKw(String s) { if (isKw(s)) { p++; return true; } return false; }
    private void expectOp(String s) { if (!acceptOp(s)) throw syntax("expected '" + s + "'"); }
    private void expectKw(String s) { if (!acceptKw(s)) throw syntax("expected '" + s + "'"); }
    private PyError syntax(String m) { return new PyError("SyntaxError", m, cur().line()); }

    private String ident() {
        Tok k = cur();
        if (k.type() != T.NAME || KW.contains(k.text())) throw syntax("invalid syntax");
        p++;
        return k.text();
    }

    private void endOfStatement() {
        if (cur().type() == T.NEWLINE) p++;
        else if (cur().type() != T.EOF) throw syntax("invalid syntax");
    }

    // ---- statements ----
    private void statement(List<Stmt> out) {
        Tok k = cur();
        if (k.type() == T.INDENT) throw syntax("unexpected indent");
        if (k.type() == T.DEDENT) throw syntax("unexpected unindent");
        if (k.type() == T.NAME) {
            switch (k.text()) {
                case "if" -> { out.add(ifStmt()); return; }
                case "while" -> { out.add(whileStmt()); return; }
                case "for" -> { out.add(forStmt()); return; }
                case "def" -> { out.add(defStmt()); return; }
                case "try" -> { out.add(tryStmt()); return; }
                default -> { }
            }
        }
        out.add(simple());
        endOfStatement();
    }

    private List<Stmt> block() {
        expectOp(":");
        List<Stmt> body = new ArrayList<>();
        if (cur().type() == T.NEWLINE) {
            p++;
            if (cur().type() != T.INDENT) throw syntax("expected an indented block");
            p++;
            while (cur().type() != T.DEDENT && cur().type() != T.EOF) statement(body);
            if (cur().type() == T.DEDENT) p++;
        } else {
            body.add(simple());
            endOfStatement();
        }
        return body;
    }

    private Stmt ifStmt() {
        int line = next().line();
        Expr test = expr();
        List<Stmt> body = block();
        List<Stmt> orelse = new ArrayList<>();
        if (isKw("elif")) orelse.add(ifStmt());
        else if (acceptKw("else")) orelse = block();
        return new If(test, body, orelse, line);
    }

    private Tok next() { return t.get(p++); }

    private Stmt whileStmt() {
        int line = next().line();
        Expr test = expr();
        return new While(test, block(), line);
    }

    private Stmt forStmt() {
        int line = next().line();
        Expr target = targetList();
        expectKw("in");
        Expr iter = exprList();
        return new For(target, iter, block(), line);
    }

    private Expr targetList() {
        int line = cur().line();
        Expr first = postfix();
        if (!isOp(",")) return first;
        List<Expr> items = new ArrayList<>();
        items.add(first);
        while (acceptOp(",")) {
            if (isKw("in")) break;
            items.add(postfix());
        }
        return new TupleLit(items, line);
    }

    private Stmt defStmt() {
        int line = next().line();
        String name = ident();
        expectOp("(");
        List<Param> params = params(")");
        expectOp(")");
        if (acceptOp("->")) expr();
        return new Def(name, params, block(), line);
    }

    private List<Param> params(String end) {
        List<Param> ps = new ArrayList<>();
        while (!isOp(end)) {
            String n = ident();
            if (end.equals(")") && acceptOp(":")) expr();
            Expr def = null;
            if (acceptOp("=")) def = expr();
            ps.add(new Param(n, def));
            if (!acceptOp(",")) break;
        }
        return ps;
    }

    private Stmt tryStmt() {
        int line = next().line();
        List<Stmt> body = block();
        List<Handler> hs = new ArrayList<>();
        List<Stmt> fin = null;
        while (isKw("except")) {
            p++;
            List<String> types = new ArrayList<>();
            String var = null;
            if (!isOp(":")) {
                if (acceptOp("(")) {
                    do { types.add(ident()); } while (acceptOp(","));
                    expectOp(")");
                } else types.add(ident());
                if (acceptKw("as")) var = ident();
            }
            hs.add(new Handler(types, var, block()));
        }
        if (acceptKw("finally")) fin = block();
        if (hs.isEmpty() && fin == null) throw syntax("expected 'except' or 'finally' block");
        return new Try(body, hs, fin, line);
    }

    private Stmt simple() {
        Tok k = cur();
        int line = k.line();
        if (k.type() == T.NAME) {
            switch (k.text()) {
                case "pass" -> { p++; return new Pass(line); }
                case "break" -> { p++; return new Break(line); }
                case "continue" -> { p++; return new Continue(line); }
                case "return" -> {
                    p++;
                    Expr v = cur().type() == T.NEWLINE || cur().type() == T.EOF ? null : exprList();
                    return new Return(v, line);
                }
                case "raise" -> {
                    p++;
                    Expr v = cur().type() == T.NEWLINE || cur().type() == T.EOF ? null : expr();
                    return new Raise(v, line);
                }
                case "global" -> {
                    p++;
                    List<String> names = new ArrayList<>();
                    do { names.add(ident()); } while (acceptOp(","));
                    return new Global(names, line);
                }
                case "import" -> {
                    p++;
                    String m = ident();
                    String alias = acceptKw("as") ? ident() : null;
                    return new Import(m, alias, null, line);
                }
                case "from" -> {
                    p++;
                    String m = ident();
                    expectKw("import");
                    List<String> names = new ArrayList<>();
                    do { names.add(ident()); } while (acceptOp(","));
                    return new Import(m, null, names, line);
                }
                default -> { }
            }
        }
        Expr first = exprList();
        if (isOp("=")) {
            List<Expr> targets = new ArrayList<>();
            targets.add(first);
            Expr val = null;
            while (acceptOp("=")) {
                Expr e = exprList();
                if (isOp("=")) targets.add(e);
                else val = e;
            }
            for (Expr tg : targets) checkTarget(tg, line);
            return new Assign(targets, val, line);
        }
        if (cur().type() == T.OP && AUG.contains(cur().text())) {
            String op = next().text();
            checkTarget(first, line);
            if (first instanceof TupleLit || first instanceof ListLit) throw new PyError("SyntaxError", "illegal expression for augmented assignment", line);
            return new Aug(first, op.substring(0, op.length() - 1), exprList(), line);
        }
        return new ExprS(first, line);
    }

    private void checkTarget(Expr e, int line) {
        if (e instanceof Name || e instanceof Attr || e instanceof Index) return;
        if (e instanceof TupleLit tl) { tl.items().forEach(x -> checkTarget(x, line)); return; }
        if (e instanceof ListLit ll) { ll.items().forEach(x -> checkTarget(x, line)); return; }
        throw new PyError("SyntaxError", "cannot assign to expression", line);
    }

    // ---- expressions ----
    private Expr exprList() {
        int line = cur().line();
        Expr e = expr();
        if (!isOp(",")) return e;
        List<Expr> items = new ArrayList<>();
        items.add(e);
        while (acceptOp(",")) {
            Tok k = cur();
            if (k.type() == T.NEWLINE || k.type() == T.EOF || isOp("=") || isOp(")") || isOp(":")) break;
            items.add(expr());
        }
        return new TupleLit(items, line);
    }

    private Expr expr() {
        if (isKw("lambda")) {
            int line = next().line();
            List<Param> ps = params(":");
            expectOp(":");
            return new Lambda(ps, expr(), line);
        }
        Expr a = orExpr();
        if (isKw("if")) {
            int line = next().line();
            Expr test = orExpr();
            expectKw("else");
            return new Cond(test, a, expr(), line);
        }
        return a;
    }

    private Expr orExpr() {
        Expr l = andExpr();
        while (isKw("or")) {
            int line = next().line();
            l = new Logic(false, l, andExpr(), line);
        }
        return l;
    }

    private Expr andExpr() {
        Expr l = notExpr();
        while (isKw("and")) {
            int line = next().line();
            l = new Logic(true, l, notExpr(), line);
        }
        return l;
    }

    private Expr notExpr() {
        if (isKw("not")) {
            int line = next().line();
            return new Un("not", notExpr(), line);
        }
        return comparison();
    }

    private Expr comparison() {
        Expr first = arith();
        List<String> ops = null;
        List<Expr> rest = null;
        int line = cur().line();
        while (true) {
            String op = null;
            Tok k = cur();
            if (k.type() == T.OP && (k.text().equals("==") || k.text().equals("!=") || k.text().equals("<")
                    || k.text().equals(">") || k.text().equals("<=") || k.text().equals(">="))) {
                op = k.text();
                p++;
            } else if (isKw("in")) {
                op = "in";
                p++;
            } else if (isKw("not") && peek(1).is(T.NAME, "in")) {
                op = "not in";
                p += 2;
            } else if (isKw("is")) {
                p++;
                op = acceptKw("not") ? "is not" : "is";
            }
            if (op == null) break;
            if (ops == null) { ops = new ArrayList<>(); rest = new ArrayList<>(); }
            ops.add(op);
            rest.add(arith());
        }
        return ops == null ? first : new Cmp(first, ops, rest, line);
    }

    private Expr arith() {
        Expr l = term();
        while (isOp("+") || isOp("-")) {
            Tok o = next();
            l = new Bin(o.text(), l, term(), o.line());
        }
        return l;
    }

    private Expr term() {
        Expr l = unary();
        while (isOp("*") || isOp("/") || isOp("//") || isOp("%")) {
            Tok o = next();
            l = new Bin(o.text(), l, unary(), o.line());
        }
        return l;
    }

    private Expr unary() {
        if (isOp("-") || isOp("+")) {
            Tok o = next();
            return new Un(o.text(), unary(), o.line());
        }
        return power();
    }

    private Expr power() {
        Expr b = postfix();
        if (isOp("**")) {
            Tok o = next();
            return new Bin("**", b, unary(), o.line());
        }
        return b;
    }

    private Expr postfix() {
        Expr e = atom();
        while (true) {
            Tok k = cur();
            if (isOp("(")) {
                p++;
                e = callArgs(e, k.line());
            } else if (isOp("[")) {
                p++;
                Expr idx = subscript();
                expectOp("]");
                e = new Index(e, idx, k.line());
            } else if (isOp(".")) {
                p++;
                Tok n = cur();
                if (n.type() != T.NAME) throw syntax("invalid syntax");
                p++;
                e = new Attr(e, n.text(), k.line());
            } else break;
        }
        return e;
    }

    private Expr callArgs(Expr fn, int line) {
        List<Expr> args = new ArrayList<>();
        List<String> kn = new ArrayList<>();
        List<Expr> kv = new ArrayList<>();
        while (!isOp(")")) {
            if (cur().type() == T.NAME && peek(1).is(T.OP, "=") && !KW.contains(cur().text())) {
                kn.add(next().text());
                p++;
                kv.add(expr());
            } else {
                if (!kn.isEmpty()) throw syntax("positional argument follows keyword argument");
                Expr a = expr();
                if (isKw("for")) a = new Comp(a, clauses(), line);
                args.add(a);
            }
            if (!acceptOp(",")) break;
        }
        expectOp(")");
        return new Call(fn, args, kn, kv, line);
    }

    private Expr subscript() {
        int line = cur().line();
        Expr lo = null;
        if (!isOp(":")) {
            lo = expr();
            if (isOp(",")) {
                List<Expr> items = new ArrayList<>();
                items.add(lo);
                while (acceptOp(",")) { if (isOp("]")) break; items.add(expr()); }
                return new TupleLit(items, line);
            }
            if (!isOp(":")) return lo;
        }
        expectOp(":");
        Expr hi = null, step = null;
        if (!isOp(":") && !isOp("]")) hi = expr();
        if (acceptOp(":") && !isOp("]")) step = expr();
        return new Slice(lo, hi, step, line);
    }

    private List<Clause> clauses() {
        List<Clause> cs = new ArrayList<>();
        while (isKw("for")) {
            p++;
            Expr target = targetList();
            expectKw("in");
            Expr iter = orExpr();
            Expr cond = null;
            while (isKw("if")) {
                int l = next().line();
                Expr c = orExpr();
                cond = cond == null ? c : new Logic(true, cond, c, l);
            }
            cs.add(new Clause(target, iter, cond));
        }
        return cs;
    }

    private Expr atom() {
        Tok k = cur();
        int line = k.line();
        switch (k.type()) {
            case NUMBER -> { p++; return new Const(k.value(), line); }
            case STRING -> {
                p++;
                StringBuilder sb = new StringBuilder(k.text());
                while (cur().type() == T.STRING) sb.append(next().text());
                return new Const(sb.toString(), line);
            }
            case FSTRING -> { p++; return fstring(k); }
            case NAME -> {
                switch (k.text()) {
                    case "True" -> { p++; return new Const(Boolean.TRUE, line); }
                    case "False" -> { p++; return new Const(Boolean.FALSE, line); }
                    case "None" -> { p++; return new Const(null, line); }
                    default -> { }
                }
                if (KW.contains(k.text())) throw syntax("invalid syntax");
                p++;
                return new Name(k.text(), line);
            }
            case OP -> {
                switch (k.text()) {
                    case "(" -> {
                        p++;
                        if (acceptOp(")")) return new TupleLit(new ArrayList<>(), line);
                        Expr e = expr();
                        if (isKw("for")) {
                            Expr c = new Comp(e, clauses(), line);
                            expectOp(")");
                            return c;
                        }
                        if (isOp(",")) {
                            List<Expr> items = new ArrayList<>();
                            items.add(e);
                            while (acceptOp(",")) { if (isOp(")")) break; items.add(expr()); }
                            expectOp(")");
                            return new TupleLit(items, line);
                        }
                        expectOp(")");
                        return e;
                    }
                    case "[" -> {
                        p++;
                        if (acceptOp("]")) return new ListLit(new ArrayList<>(), line);
                        Expr e = expr();
                        if (isKw("for")) {
                            Expr c = new Comp(e, clauses(), line);
                            expectOp("]");
                            return c;
                        }
                        List<Expr> items = new ArrayList<>();
                        items.add(e);
                        while (acceptOp(",")) { if (isOp("]")) break; items.add(expr()); }
                        expectOp("]");
                        return new ListLit(items, line);
                    }
                    case "{" -> {
                        p++;
                        List<Expr> ks = new ArrayList<>(), vs = new ArrayList<>();
                        while (!isOp("}")) {
                            ks.add(expr());
                            expectOp(":");
                            vs.add(expr());
                            if (!acceptOp(",")) break;
                        }
                        expectOp("}");
                        return new DictLit(ks, vs, line);
                    }
                    default -> { }
                }
            }
            default -> { }
        }
        throw syntax("invalid syntax");
    }

    @SuppressWarnings("unchecked")
    private Expr fstring(Tok k) {
        List<Object> parts = new ArrayList<>();
        for (Object o : (List<Object>) k.value()) {
            if (o instanceof String s) parts.add(s);
            else {
                FPart fp = (FPart) o;
                try {
                    Parser sub = new Parser(Lexer.lex("\n".repeat(Math.max(0, fp.line() - 1)) + fp.src()));
                    Expr e = sub.exprList();
                    if (sub.cur().type() != T.NEWLINE) throw sub.syntax("invalid syntax in f-string");
                    parts.add(new FField(e, fp.spec()));
                } catch (PyError e) {
                    throw new PyError(e.type, e.getMessage(), fp.line());
                }
            }
        }
        return new FStr(parts, k.line());
    }
}
