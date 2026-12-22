package dev.minecraftpy.lang;

import java.util.List;

/** Syntax tree for the Minecraft.py scripting language. */
public final class Ast {
    private Ast() {}

    public sealed interface Expr {}

    public record Const(Object v, int line) implements Expr {}
    public record Name(String id, int line) implements Expr {}
    public record FField(Expr e, String spec) {}
    /** parts: String or FField */
    public record FStr(List<Object> parts, int line) implements Expr {}
    public record Bin(String op, Expr l, Expr r, int line) implements Expr {}
    public record Un(String op, Expr e, int line) implements Expr {}
    public record Logic(boolean and, Expr l, Expr r, int line) implements Expr {}
    public record Cmp(Expr first, List<String> ops, List<Expr> rest, int line) implements Expr {}
    public record Call(Expr fn, List<Expr> args, List<String> kwNames, List<Expr> kwVals, int line) implements Expr {}
    public record Attr(Expr obj, String name, int line) implements Expr {}
    public record Index(Expr obj, Expr idx, int line) implements Expr {}
    public record Slice(Expr lo, Expr hi, Expr step, int line) implements Expr {}
    public record ListLit(List<Expr> items, int line) implements Expr {}
    public record TupleLit(List<Expr> items, int line) implements Expr {}
    public record DictLit(List<Expr> keys, List<Expr> vals, int line) implements Expr {}
    public record Clause(Expr target, Expr iter, Expr cond) {}
    public record Comp(Expr elt, List<Clause> clauses, int line) implements Expr {}
    public record Cond(Expr test, Expr a, Expr b, int line) implements Expr {}
    public record Param(String name, Expr def) {}
    public record Lambda(List<Param> params, Expr body, int line) implements Expr {}

    public sealed interface Stmt { int line(); }

    public record ExprS(Expr e, int line) implements Stmt {}
    public record Assign(List<Expr> targets, Expr value, int line) implements Stmt {}
    public record Aug(Expr target, String op, Expr value, int line) implements Stmt {}
    public record If(Expr test, List<Stmt> body, List<Stmt> orelse, int line) implements Stmt {}
    public record While(Expr test, List<Stmt> body, int line) implements Stmt {}
    public record For(Expr target, Expr iter, List<Stmt> body, int line) implements Stmt {}
    public record Def(String name, List<Param> params, List<Stmt> body, int line) implements Stmt {}
    public record Return(Expr v, int line) implements Stmt {}
    public record Break(int line) implements Stmt {}
    public record Continue(int line) implements Stmt {}
    public record Pass(int line) implements Stmt {}
    public record Global(List<String> names, int line) implements Stmt {}
    /** import m [as a]  (names == null)   or   from m import a, b  (names != null) */
    public record Import(String module, String alias, List<String> names, int line) implements Stmt {}
    public record Handler(List<String> types, String var, List<Stmt> body) {}
    public record Try(List<Stmt> body, List<Handler> handlers, List<Stmt> fin, int line) implements Stmt {}
    public record Raise(Expr e, int line) implements Stmt {}
}
