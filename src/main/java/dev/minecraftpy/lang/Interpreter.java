package dev.minecraftpy.lang;

import dev.minecraftpy.lang.Ast.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** Tree-walking interpreter for the Minecraft.py scripting language (Python-like, not real Python). */
public final class Interpreter {

    // ================= public surface =================
    public interface Host {
        boolean hasApi(String name);
        Object callApi(String name, List<Object> args, Map<String, Object> kw, int line);
        void print(String s);
        /** Called when the op budget for this tick is used up. Blocks until the next slot; throws Stopped to abort. */
        void yieldTick();
        default void line(int l) { }
        /** Source of a user module for "import name" (reference scripts), or null if there is none. */
        default String loadModule(String name) { return null; }
        /** Extra root variables visible to the script (e.g. the shared dict). */
        default Map<String, Object> globals() { return Map.of(); }
    }

    public static final class Stopped extends RuntimeException {
        public Stopped() { super("stopped", null, false, false); }
    }

    public record Tuple(List<Object> items) {
        @Override public String toString() { return repr(this); }
    }

    public record PyException(String type, String msg) {
        @Override public String toString() { return msg; }
    }

    public interface Fn { Object call(List<Object> a, Map<String, Object> k); }
    public record Native(String name, Fn fn) { }

    public static final class PyRange implements Iterable<Object> {
        final long start, stop, step;
        PyRange(long a, long b, long c) { start = a; stop = b; step = c; }
        long size() {
            if (step > 0) return stop > start ? (stop - start + step - 1) / step : 0;
            return start > stop ? (start - stop - step - 1) / -step : 0;
        }
        @Override public Iterator<Object> iterator() {
            return new Iterator<>() {
                long cur = start;
                public boolean hasNext() { return step > 0 ? cur < stop : cur > stop; }
                public Object next() { long v = cur; cur += step; return v; }
            };
        }
    }

    static final class ApiObj { }
    static final class Module {
        final String name;
        final Map<String, Object> attrs = new HashMap<>();
        Module(String n) { name = n; }
    }

    public int opsPerTick = 1000;
    public int maxDepth = 200;

    // ================= state =================
    private static final Object NO_DEFAULT = new Object();
    private final Host host;
    private final Scope root = new Scope(null);
    private final Map<String, Object> builtins = new HashMap<>();
    private final Map<String, Module> modules = new HashMap<>();
    private final Deque<PyError> handling = new ArrayDeque<>();
    private final Random rnd = new Random();
    private int ops, depth;

    private static final class Scope {
        final Map<String, Object> vars = new HashMap<>();
        final Scope parent;
        final Scope root;
        Set<String> globalNames;
        Scope(Scope parent) {
            this.parent = parent;
            this.root = parent == null ? this : parent.root;
        }
        void set(String n, Object v) {
            if (globalNames != null && globalNames.contains(n)) root.vars.put(n, v);
            else vars.put(n, v);
        }
    }

    private static final class Flow extends RuntimeException {
        Flow() { super(null, null, false, false); }
    }
    private static final class ReturnEx extends RuntimeException {
        final Object value;
        ReturnEx(Object v) { super(null, null, false, false); value = v; }
    }
    private static final Flow BREAK = new Flow(), CONTINUE = new Flow();

    private record Func(String name, List<Param> params, Object[] defaults, List<Stmt> body, Scope closure) { }

    public Interpreter(Host host) {
        this.host = host;
        root.vars.put("npc", new ApiObj());
        root.vars.put("North", "north");
        root.vars.put("East", "east");
        root.vars.put("South", "south");
        root.vars.put("West", "west");
        root.vars.putAll(host.globals());
        installBuiltins();
    }

    public void run(List<Stmt> program) {
        try {
            execBlock(program, root);
        } catch (ReturnEx | Flow f) {
            throw new PyError("SyntaxError", "'return'/'break' outside function or loop", 0);
        }
    }

    // ================= errors / types =================
    static PyError err(String type, String msg) { return new PyError(type, msg, 0); }

    public static String typeName(Object o) {
        if (o == null) return "NoneType";
        if (o instanceof Boolean) return "bool";
        if (o instanceof Long) return "int";
        if (o instanceof Double) return "float";
        if (o instanceof String) return "str";
        if (o instanceof List) return "list";
        if (o instanceof Tuple) return "tuple";
        if (o instanceof Map) return "dict";
        if (o instanceof PyRange) return "range";
        if (o instanceof Func || o instanceof Native) return "function";
        if (o instanceof ApiObj) return "npc";
        if (o instanceof Module) return "module";
        return "object";
    }

    private static boolean isNum(Object o) { return o instanceof Long || o instanceof Double || o instanceof Boolean; }
    private static double dbl(Object o) { return o instanceof Double d ? d : o instanceof Boolean b ? (b ? 1 : 0) : ((Long) o).doubleValue(); }
    private static long lng(Object o) { return o instanceof Long l ? l : o instanceof Boolean b ? (b ? 1 : 0) : (long) (double) (Double) o; }

    public static boolean truthy(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean b) return b;
        if (o instanceof Long l) return l != 0;
        if (o instanceof Double d) return d != 0;
        if (o instanceof String s) return !s.isEmpty();
        if (o instanceof List<?> l) return !l.isEmpty();
        if (o instanceof Tuple t) return !t.items().isEmpty();
        if (o instanceof Map<?, ?> m) return !m.isEmpty();
        if (o instanceof PyRange r) return r.size() > 0;
        return true;
    }

    // ================= str / repr / format =================
    public static String str(Object o) {
        return o instanceof String s ? s : repr(o);
    }

    static String fstr(double d) {
        if (Double.isNaN(d)) return "nan";
        if (Double.isInfinite(d)) return d > 0 ? "inf" : "-inf";
        if (d == Math.rint(d) && Math.abs(d) < 1e16) return (long) d + ".0";
        String s = Double.toString(d);
        if (s.contains("E")) {
            double a = Math.abs(d);
            if (a >= 1e-4 && a < 1e16) return new BigDecimal(s).toPlainString();
            return s.replace("E", "e");
        }
        return s;
    }

    public static String repr(Object o) {
        if (o == null) return "None";
        if (o instanceof Boolean b) return b ? "True" : "False";
        if (o instanceof Double d) return fstr(d);
        if (o instanceof String s) {
            String q = s.contains("'") && !s.contains("\"") ? "\"" : "'";
            return q + s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t").replace(q, "\\" + q) + q;
        }
        if (o instanceof List<?> l) {
            StringJoiner j = new StringJoiner(", ", "[", "]");
            for (Object x : l) j.add(repr(x));
            return j.toString();
        }
        if (o instanceof Tuple t) {
            if (t.items().size() == 1) return "(" + repr(t.items().get(0)) + ",)";
            StringJoiner j = new StringJoiner(", ", "(", ")");
            for (Object x : t.items()) j.add(repr(x));
            return j.toString();
        }
        if (o instanceof Map<?, ?> m) {
            StringJoiner j = new StringJoiner(", ", "{", "}");
            for (Map.Entry<?, ?> e : m.entrySet()) j.add(repr(e.getKey()) + ": " + repr(e.getValue()));
            return j.toString();
        }
        if (o instanceof PyRange r) return "range(" + r.start + ", " + r.stop + (r.step != 1 ? ", " + r.step : "") + ")";
        if (o instanceof PyException e) return e.msg();
        if (o instanceof Func f) return "<function " + f.name() + ">";
        if (o instanceof Native n) return "<built-in " + n.name() + ">";
        if (o instanceof ApiObj) return "<npc>";
        if (o instanceof Module m) return "<module '" + m.name + "'>";
        return String.valueOf(o);
    }

    static String formatSpec(Object v, String spec) {
        if (spec.isEmpty()) return str(v);
        int i = 0, n = spec.length();
        char fill = ' ', align = 0, sign = 0;
        if (n >= 2 && "<>^".indexOf(spec.charAt(1)) >= 0) { fill = spec.charAt(0); align = spec.charAt(1); i = 2; }
        else if ("<>^".indexOf(spec.charAt(0)) >= 0) { align = spec.charAt(0); i = 1; }
        if (i < n && (spec.charAt(i) == '+' || spec.charAt(i) == ' ')) sign = spec.charAt(i++);
        boolean zero = false;
        if (i < n && spec.charAt(i) == '0') { zero = true; i++; }
        int width = 0;
        while (i < n && Character.isDigit(spec.charAt(i))) width = width * 10 + (spec.charAt(i++) - '0');
        boolean comma = false;
        if (i < n && spec.charAt(i) == ',') { comma = true; i++; }
        int prec = -1;
        if (i < n && spec.charAt(i) == '.') {
            i++;
            prec = 0;
            while (i < n && Character.isDigit(spec.charAt(i))) prec = prec * 10 + (spec.charAt(i++) - '0');
        }
        char type = i < n ? spec.charAt(i) : 0;
        String body;
        boolean numeric = isNum(v) && !(v instanceof Boolean && type == 0);
        try {
            switch (type) {
                case 'f', 'F' -> {
                    if (!isNum(v)) throw err("ValueError", "Unknown format code 'f' for object of type '" + typeName(v) + "'");
                    body = fixed(dbl(v), prec < 0 ? 6 : prec, comma);
                }
                case 'e' -> body = String.format(Locale.ROOT, "%." + (prec < 0 ? 6 : prec) + "e", dbl(v));
                case 'd' -> {
                    if (v instanceof Double) throw err("ValueError", "Unknown format code 'd' for object of type 'float'");
                    body = String.format(Locale.ROOT, comma ? "%,d" : "%d", lng(v));
                }
                case 'x' -> body = Long.toHexString(lng(v));
                case 'X' -> body = Long.toHexString(lng(v)).toUpperCase(Locale.ROOT);
                case 'b' -> body = Long.toBinaryString(lng(v));
                case '%' -> body = String.format(Locale.ROOT, "%." + (prec < 0 ? 6 : prec) + "f%%", dbl(v) * 100);
                case 's' -> { body = str(v); if (prec >= 0 && body.length() > prec) body = body.substring(0, prec); numeric = false; }
                case 0 -> {
                    if (v instanceof Double d && prec >= 0) body = fixed(d, prec, comma);
                    else if (v instanceof Long l && comma) body = String.format(Locale.ROOT, "%,d", l);
                    else { body = str(v); if (v instanceof String && prec >= 0 && body.length() > prec) body = body.substring(0, prec); }
                }
                default -> throw err("ValueError", "Unknown format code '" + type + "'");
            }
        } catch (IllegalFormatException e) {
            throw err("ValueError", "bad format spec '" + spec + "'");
        }
        if (numeric && sign != 0 && !body.startsWith("-")) body = sign + body;
        if (width > body.length()) {
            int pad = width - body.length();
            if (zero && align == 0 && numeric) {
                int s = body.startsWith("-") || body.startsWith("+") ? 1 : 0;
                body = body.substring(0, s) + "0".repeat(pad) + body.substring(s);
            } else {
                if (align == 0) align = numeric ? '>' : '<';
                String f = String.valueOf(fill);
                body = switch (align) {
                    case '<' -> body + f.repeat(pad);
                    case '^' -> f.repeat(pad / 2) + body + f.repeat(pad - pad / 2);
                    default -> f.repeat(pad) + body;
                };
            }
        }
        return body;
    }

    private static String fixed(double d, int prec, boolean comma) {
        if (Double.isNaN(d) || Double.isInfinite(d)) return fstr(d);
        BigDecimal bd = new BigDecimal(d).setScale(prec, RoundingMode.HALF_EVEN);
        return comma ? String.format(Locale.ROOT, "%,." + prec + "f", bd) : bd.toPlainString();
    }

    private String percentFormat(String fmt, Object args) {
        List<Object> list = args instanceof Tuple t ? t.items() : Collections.singletonList(args);
        StringBuilder sb = new StringBuilder();
        int ai = 0, n = fmt.length();
        for (int i = 0; i < n; i++) {
            char c = fmt.charAt(i);
            if (c != '%') { sb.append(c); continue; }
            i++;
            if (i >= n) throw err("ValueError", "incomplete format");
            if (fmt.charAt(i) == '%') { sb.append('%'); continue; }
            boolean left = false, zero = false, plus = false;
            while (i < n && "-0+ ".indexOf(fmt.charAt(i)) >= 0) {
                char f = fmt.charAt(i++);
                if (f == '-') left = true; else if (f == '0') zero = true; else if (f == '+') plus = true;
            }
            StringBuilder w = new StringBuilder();
            while (i < n && Character.isDigit(fmt.charAt(i))) w.append(fmt.charAt(i++));
            String prec = "";
            if (i < n && fmt.charAt(i) == '.') {
                i++;
                StringBuilder pb = new StringBuilder(".");
                while (i < n && Character.isDigit(fmt.charAt(i))) pb.append(fmt.charAt(i++));
                prec = pb.toString();
            }
            if (i >= n) throw err("ValueError", "incomplete format");
            char conv = fmt.charAt(i);
            if (ai >= list.size()) throw err("TypeError", "not enough arguments for format string");
            Object v = list.get(ai++);
            String lf = left ? "<" : "", nf = lf + (plus ? "+" : "") + (zero && !left ? "0" : "");
            switch (conv) {
                case 's' -> sb.append(formatSpec(str(v), lf + w + prec + "s"));
                case 'r' -> sb.append(formatSpec(repr(v), lf + w + prec + "s"));
                case 'd', 'i' -> sb.append(formatSpec(v instanceof Double d ? (Object) (long) (double) d : v, nf + w + "d"));
                case 'f', 'F' -> sb.append(formatSpec(v, nf + w + prec + "f"));
                case 'x', 'X' -> sb.append(formatSpec(v, nf + w + conv));
                default -> throw err("ValueError", "unsupported format character '" + conv + "'");
            }
        }
        if (ai < list.size()) throw err("TypeError", "not all arguments converted during string formatting");
        return sb.toString();
    }

    private String strFormat(String fmt, List<Object> a, Map<String, Object> k) {
        StringBuilder sb = new StringBuilder();
        int auto = 0, n = fmt.length();
        for (int i = 0; i < n; i++) {
            char c = fmt.charAt(i);
            if (c == '{') {
                if (i + 1 < n && fmt.charAt(i + 1) == '{') { sb.append('{'); i++; continue; }
                int j = fmt.indexOf('}', i);
                if (j < 0) throw err("ValueError", "Single '{' encountered in format string");
                String field = fmt.substring(i + 1, j), spec = "";
                int colon = field.indexOf(':');
                if (colon >= 0) { spec = field.substring(colon + 1); field = field.substring(0, colon); }
                Object v;
                if (field.isEmpty()) {
                    if (auto >= a.size()) throw err("IndexError", "Replacement index " + auto + " out of range for positional args tuple");
                    v = a.get(auto++);
                } else if (Character.isDigit(field.charAt(0))) {
                    int idx = Integer.parseInt(field);
                    if (idx >= a.size()) throw err("IndexError", "Replacement index " + idx + " out of range for positional args tuple");
                    v = a.get(idx);
                } else {
                    if (!k.containsKey(field)) throw err("KeyError", "'" + field + "'");
                    v = k.get(field);
                }
                sb.append(formatSpec(v, spec));
                i = j;
            } else if (c == '}') {
                if (i + 1 < n && fmt.charAt(i + 1) == '}') i++;
                sb.append('}');
            } else sb.append(c);
        }
        return sb.toString();
    }

    // ================= equality / ordering =================
    static boolean eq(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (isNum(a) && isNum(b)) {
            if (a instanceof Double || b instanceof Double) return dbl(a) == dbl(b);
            return lng(a) == lng(b);
        }
        if (a instanceof List<?> x && b instanceof List<?> y) return listEq(x, y);
        if (a instanceof Tuple x && b instanceof Tuple y) return listEq(x.items(), y.items());
        return a.equals(b);
    }

    private static boolean listEq(List<?> x, List<?> y) {
        if (x.size() != y.size()) return false;
        for (int i = 0; i < x.size(); i++) if (!eq(x.get(i), y.get(i))) return false;
        return true;
    }

    static int cmp(Object a, Object b, String op) {
        if (isNum(a) && isNum(b)) {
            if (a instanceof Double || b instanceof Double) return Double.compare(dbl(a), dbl(b));
            return Long.compare(lng(a), lng(b));
        }
        if (a instanceof String x && b instanceof String y) return Integer.signum(x.compareTo(y));
        List<Object> la = null, lb = null;
        if (a instanceof List<?> x && b instanceof List<?> y) { la = new ArrayList<>(x); lb = new ArrayList<>(y); }
        else if (a instanceof Tuple x && b instanceof Tuple y) { la = x.items(); lb = y.items(); }
        if (la != null) {
            for (int i = 0; i < Math.min(la.size(), lb.size()); i++) {
                if (!eq(la.get(i), lb.get(i))) return cmp(la.get(i), lb.get(i), op);
            }
            return Integer.compare(la.size(), lb.size());
        }
        throw err("TypeError", "'" + op + "' not supported between instances of '" + typeName(a) + "' and '" + typeName(b) + "'");
    }

    private boolean contains(Object c, Object item) {
        if (c instanceof String s) {
            if (!(item instanceof String x)) throw err("TypeError", "'in <string>' requires string as left operand, not " + typeName(item));
            return s.contains(x);
        }
        if (c instanceof Map<?, ?> m) return m.containsKey(item);
        if (c instanceof PyRange r && item instanceof Long l) {
            long off = l - r.start;
            return r.step > 0 ? l >= r.start && l < r.stop && off % r.step == 0 : l <= r.start && l > r.stop && off % r.step == 0;
        }
        for (Object x : iter(c)) if (eq(x, item)) return true;
        return false;
    }

    // ================= iteration / indexing =================
    private Iterable<Object> iter(Object o) {
        if (o instanceof List<?> l) {
            @SuppressWarnings("unchecked") List<Object> lo = (List<Object>) l;
            return () -> new Iterator<>() {
                int i = 0;
                public boolean hasNext() { return i < lo.size(); }
                public Object next() { return lo.get(i++); }
            };
        }
        if (o instanceof Tuple t) return t.items();
        if (o instanceof PyRange r) return r;
        if (o instanceof String s) {
            List<Object> cs = new ArrayList<>();
            s.codePoints().forEach(cp -> cs.add(new String(Character.toChars(cp))));
            return cs;
        }
        if (o instanceof Map<?, ?> m) return new ArrayList<Object>(m.keySet());
        throw err("TypeError", "'" + typeName(o) + "' object is not iterable");
    }

    private List<Object> toList(Object o) {
        if (o instanceof List<?> l) { @SuppressWarnings("unchecked") List<Object> lo = (List<Object>) l; return new ArrayList<>(lo); }
        if (o instanceof Tuple t) return new ArrayList<>(t.items());
        List<Object> out = new ArrayList<>();
        for (Object x : iter(o)) {
            out.add(x);
            if (out.size() > 5_000_000) throw err("MemoryError", "sequence too large");
        }
        return out;
    }

    private static int fixIndex(long i, int n, String what) {
        if (i < 0) i += n;
        if (i < 0 || i >= n) throw err("IndexError", what + " index out of range");
        return (int) i;
    }

    private Object getItem(Object o, Object idx) {
        if (idx instanceof Slice) throw new IllegalStateException();
        if (o instanceof List<?> l) {
            if (!(idx instanceof Long) && !(idx instanceof Boolean)) throw err("TypeError", "list indices must be integers, not " + typeName(idx));
            return l.get(fixIndex(lng(idx), l.size(), "list"));
        }
        if (o instanceof Tuple t) {
            if (!(idx instanceof Long) && !(idx instanceof Boolean)) throw err("TypeError", "tuple indices must be integers, not " + typeName(idx));
            return t.items().get(fixIndex(lng(idx), t.items().size(), "tuple"));
        }
        if (o instanceof String s) {
            if (!(idx instanceof Long)) throw err("TypeError", "string indices must be integers, not " + typeName(idx));
            return String.valueOf(s.charAt(fixIndex((Long) idx, s.length(), "string")));
        }
        if (o instanceof Map<?, ?> m) {
            if (!m.containsKey(idx)) throw err("KeyError", repr(idx));
            return m.get(idx);
        }
        if (o instanceof PyRange r) {
            if (!(idx instanceof Long)) throw err("TypeError", "range indices must be integers");
            long i = (Long) idx;
            if (i < 0) i += r.size();
            if (i < 0 || i >= r.size()) throw err("IndexError", "range object index out of range");
            return r.start + i * r.step;
        }
        throw err("TypeError", "'" + typeName(o) + "' object is not subscriptable");
    }

    private Object sliceOf(Object o, Object lo, Object hi, Object st) {
        int n;
        if (o instanceof String s) n = s.length();
        else if (o instanceof List<?> l) n = l.size();
        else if (o instanceof Tuple t) n = t.items().size();
        else if (o instanceof PyRange r) { o = toList(r); n = ((List<?>) o).size(); }
        else throw err("TypeError", "'" + typeName(o) + "' object is not subscriptable");
        for (Object x : new Object[]{lo, hi, st}) if (x != null && !(x instanceof Long)) throw err("TypeError", "slice indices must be integers or None");
        long step = st == null ? 1 : (Long) st;
        if (step == 0) throw err("ValueError", "slice step cannot be zero");
        long start, stop;
        if (step > 0) {
            start = lo == null ? 0 : clamp(norm((Long) lo, n), 0, n);
            stop = hi == null ? n : clamp(norm((Long) hi, n), 0, n);
        } else {
            start = lo == null ? n - 1 : clamp(norm((Long) lo, n), -1, n - 1);
            stop = hi == null ? -1 : clamp(norm((Long) hi, n), -1, n - 1);
        }
        List<Integer> idx = new ArrayList<>();
        for (long i = start; step > 0 ? i < stop : i > stop; i += step) idx.add((int) i);
        if (o instanceof String s) {
            StringBuilder sb = new StringBuilder();
            for (int i : idx) sb.append(s.charAt(i));
            return sb.toString();
        }
        List<?> src = o instanceof List<?> l ? l : ((Tuple) o).items();
        List<Object> out = new ArrayList<>();
        for (int i : idx) out.add(src.get(i));
        return o instanceof Tuple ? new Tuple(out) : out;
    }

    private static long norm(long i, int n) { return i < 0 ? i + n : i; }
    private static long clamp(long v, long lo, long hi) { return Math.max(lo, Math.min(hi, v)); }

    @SuppressWarnings("unchecked")
    private void setItem(Object o, Object idx, Object v) {
        if (o instanceof List<?> l) {
            if (!(idx instanceof Long)) throw err("TypeError", "list indices must be integers, not " + typeName(idx));
            ((List<Object>) l).set(fixIndex((Long) idx, l.size(), "list assignment"), v);
        } else if (o instanceof Map<?, ?> m) {
            if (idx instanceof List || idx instanceof Map) throw err("TypeError", "unhashable type: '" + typeName(idx) + "'");
            ((Map<Object, Object>) m).put(idx, v);
        } else throw err("TypeError", "'" + typeName(o) + "' object does not support item assignment");
    }

    // ================= statements =================
    private void execBlock(List<Stmt> body, Scope s) {
        for (Stmt st : body) exec(st, s);
    }

    private void tick() {
        if (++ops >= opsPerTick) {
            ops = 0;
            host.yieldTick();
        }
    }

    private void exec(Stmt st, Scope s) {
        tick();
        host.line(st.line());
        try {
            execInner(st, s);
        } catch (PyError e) {
            throw e.withLine(st.line());
        } catch (StackOverflowError e) {
            throw new PyError("RecursionError", "maximum recursion depth exceeded", st.line());
        }
    }

    private void execInner(Stmt st, Scope s) {
        switch (st) {
            case ExprS e -> eval(e.e(), s);
            case Assign a -> {
                Object v = eval(a.value(), s);
                for (Expr t : a.targets()) assign(t, v, s);
            }
            case Aug a -> {
                if (a.target() instanceof Index ix) {
                    Object obj = eval(ix.obj(), s), idx = evalIndexKey(ix.idx(), s);
                    setItem(obj, idx, binop(a.op(), getItem(obj, idx), eval(a.value(), s)));
                } else {
                    Object cur = eval(a.target(), s);
                    Object rhs = eval(a.value(), s);
                    if (cur instanceof List<?> l && a.op().equals("+")) {
                        @SuppressWarnings("unchecked") List<Object> lo = (List<Object>) l;
                        lo.addAll(toList(rhs));
                    } else assign(a.target(), binop(a.op(), cur, rhs), s);
                }
            }
            case If i -> execBlock(truthy(eval(i.test(), s)) ? i.body() : i.orelse(), s);
            case While w -> {
                while (truthy(eval(w.test(), s))) {
                    tick();
                    try { execBlock(w.body(), s); }
                    catch (Flow f) { if (f == BREAK) break; }
                }
            }
            case For f -> {
                Object it = eval(f.iter(), s);
                for (Object x : iter(it)) {
                    tick();
                    assign(f.target(), x, s);
                    try { execBlock(f.body(), s); }
                    catch (Flow fl) { if (fl == BREAK) break; }
                }
            }
            case Def d -> {
                Object[] defs = new Object[d.params().size()];
                for (int i = 0; i < defs.length; i++) {
                    Expr de = d.params().get(i).def();
                    defs[i] = de == null ? NO_DEFAULT : eval(de, s);
                }
                s.set(d.name(), new Func(d.name(), d.params(), defs, d.body(), s));
            }
            case Return r -> throw new ReturnEx(r.v() == null ? null : eval(r.v(), s));
            case Break b -> throw BREAK;
            case Continue c -> throw CONTINUE;
            case Pass p -> { }
            case Global g -> {
                if (s.globalNames == null) s.globalNames = new HashSet<>();
                s.globalNames.addAll(g.names());
            }
            case Import im -> doImport(im, s);
            case Raise r -> {
                if (r.e() == null) {
                    if (handling.isEmpty()) throw err("RuntimeError", "No active exception to reraise");
                    throw handling.peek();
                }
                Expr ex = r.e();
                String type;
                String msg = "";
                if (ex instanceof Call c && c.fn() instanceof Name n) {
                    type = n.id();
                    if (!c.args().isEmpty()) msg = str(eval(c.args().get(0), s));
                } else if (ex instanceof Name n) {
                    type = n.id();
                } else {
                    Object v = eval(ex, s);
                    if (v instanceof PyException pe) { type = pe.type(); msg = pe.msg(); }
                    else throw err("TypeError", "exceptions must derive from BaseException");
                }
                throw err(type, msg);
            }
            case Try t -> {
                try {
                    try {
                        execBlock(t.body(), s);
                    } catch (PyError e) {
                        Handler h = null;
                        for (Handler hh : t.handlers()) if (matches(hh, e)) { h = hh; break; }
                        if (h == null) throw e;
                        if (h.var() != null) s.set(h.var(), new PyException(e.type, e.getMessage()));
                        handling.push(e);
                        try { execBlock(h.body(), s); } finally { handling.pop(); }
                    }
                } finally {
                    if (t.fin() != null) execBlock(t.fin(), s);
                }
            }
        }
    }

    private static boolean matches(Handler h, PyError e) {
        if (h.types().isEmpty()) return true;
        for (String t : h.types()) {
            if (t.equals(e.type) || t.equals("Exception") || t.equals("BaseException")) return true;
            if (t.equals("LookupError") && (e.type.equals("IndexError") || e.type.equals("KeyError"))) return true;
            if (t.equals("ArithmeticError") && (e.type.equals("ZeroDivisionError") || e.type.equals("OverflowError"))) return true;
        }
        return false;
    }

    private void doImport(Import im, Scope s) {
        Module m = module(im.module());
        if (m == null) throw err("ImportError", "No module named '" + im.module() + "'");
        if (im.names() == null) {
            s.set(im.alias() != null ? im.alias() : im.module(), m);
        } else {
            for (String n : im.names()) {
                if (!m.attrs.containsKey(n)) throw err("ImportError", "cannot import name '" + n + "' from '" + m.name + "'");
                s.set(n, m.attrs.get(n));
            }
        }
    }

    private Object evalIndexKey(Expr idx, Scope s) {
        return eval(idx, s);
    }

    private void assign(Expr target, Object v, Scope s) {
        switch (target) {
            case Name n -> s.set(n.id(), v);
            case Index ix -> setItem(eval(ix.obj(), s), eval(ix.idx(), s), v);
            case Attr a -> throw err("AttributeError", "cannot set attribute '" + a.name() + "'");
            case TupleLit tl -> unpack(tl.items(), v, s);
            case ListLit ll -> unpack(ll.items(), v, s);
            default -> throw err("SyntaxError", "cannot assign to expression");
        }
    }

    private void unpack(List<Expr> targets, Object v, Scope s) {
        List<Object> vals = toList(v);
        if (vals.size() != targets.size()) {
            throw err("ValueError", vals.size() > targets.size()
                    ? "too many values to unpack (expected " + targets.size() + ")"
                    : "not enough values to unpack (expected " + targets.size() + ", got " + vals.size() + ")");
        }
        for (int i = 0; i < targets.size(); i++) assign(targets.get(i), vals.get(i), s);
    }

    // ================= expressions =================
    private Object lookup(String id, Scope s, int line) {
        for (Scope c = s; c != null; c = c.parent) {
            Object v = c.vars.get(id);
            if (v != null || c.vars.containsKey(id)) return v;
        }
        Object b = builtins.get(id);
        if (b != null) return b;
        if (host.hasApi(id)) return new Native(id, (a, k) -> host.callApi(id, a, k, line));
        throw new PyError("NameError", "name '" + id + "' is not defined", line);
    }

    private Object eval(Expr e, Scope s) {
        return switch (e) {
            case Const c -> c.v();
            case Name n -> lookup(n.id(), s, n.line());
            case FStr f -> {
                StringBuilder sb = new StringBuilder();
                for (Object part : f.parts()) {
                    if (part instanceof String str) sb.append(str);
                    else {
                        FField ff = (FField) part;
                        sb.append(formatSpec(eval(ff.e(), s), ff.spec()));
                    }
                }
                yield sb.toString();
            }
            case Bin b -> {
                Object l = eval(b.l(), s), r = eval(b.r(), s);
                try { yield binop(b.op(), l, r); } catch (PyError pe) { throw pe.withLine(b.line()); }
            }
            case Un u -> {
                Object v = eval(u.e(), s);
                yield switch (u.op()) {
                    case "not" -> !truthy(v);
                    case "-" -> {
                        if (v instanceof Double d) yield -d;
                        if (isNum(v)) yield -lng(v);
                        throw new PyError("TypeError", "bad operand type for unary -: '" + typeName(v) + "'", u.line());
                    }
                    default -> {
                        if (!isNum(v)) throw new PyError("TypeError", "bad operand type for unary +: '" + typeName(v) + "'", u.line());
                        yield v instanceof Boolean ? (Object) lng(v) : v;
                    }
                };
            }
            case Logic l -> {
                Object a = eval(l.l(), s);
                if (l.and()) yield truthy(a) ? eval(l.r(), s) : a;
                yield truthy(a) ? a : eval(l.r(), s);
            }
            case Cmp c -> {
                Object left = eval(c.first(), s);
                boolean result = true;
                for (int i = 0; i < c.ops().size(); i++) {
                    Object right = eval(c.rest().get(i), s);
                    boolean r;
                    try { r = compare(c.ops().get(i), left, right); } catch (PyError pe) { throw pe.withLine(c.line()); }
                    if (!r) { result = false; break; }
                    left = right;
                }
                yield result;
            }
            case Cond c -> truthy(eval(c.test(), s)) ? eval(c.a(), s) : eval(c.b(), s);
            case Call c -> {
                Object fn = eval(c.fn(), s);
                List<Object> args = new ArrayList<>(c.args().size());
                for (Expr a : c.args()) args.add(eval(a, s));
                Map<String, Object> kw = c.kwNames().isEmpty() ? Map.of() : new LinkedHashMap<>();
                for (int i = 0; i < c.kwNames().size(); i++) kw.put(c.kwNames().get(i), eval(c.kwVals().get(i), s));
                try { yield callValue(fn, args, kw); } catch (PyError pe) { throw pe.withLine(c.line()); }
            }
            case Attr a -> {
                Object o = eval(a.obj(), s);
                try { yield getAttr(o, a.name(), a.line()); } catch (PyError pe) { throw pe.withLine(a.line()); }
            }
            case Index ix -> {
                Object o = eval(ix.obj(), s);
                try {
                    if (ix.idx() instanceof Slice sl) {
                        yield sliceOf(o, sl.lo() == null ? null : eval(sl.lo(), s), sl.hi() == null ? null : eval(sl.hi(), s),
                                sl.step() == null ? null : eval(sl.step(), s));
                    }
                    yield getItem(o, eval(ix.idx(), s));
                } catch (PyError pe) { throw pe.withLine(ix.line()); }
            }
            case Slice sl -> throw new PyError("SyntaxError", "invalid slice", sl.line());
            case ListLit l -> {
                List<Object> out = new ArrayList<>(l.items().size());
                for (Expr x : l.items()) out.add(eval(x, s));
                yield out;
            }
            case TupleLit t -> {
                List<Object> out = new ArrayList<>(t.items().size());
                for (Expr x : t.items()) out.add(eval(x, s));
                yield new Tuple(out);
            }
            case DictLit d -> {
                Map<Object, Object> m = new LinkedHashMap<>();
                for (int i = 0; i < d.keys().size(); i++) {
                    Object k = eval(d.keys().get(i), s);
                    if (k instanceof List || k instanceof Map) throw new PyError("TypeError", "unhashable type: '" + typeName(k) + "'", d.line());
                    m.put(k, eval(d.vals().get(i), s));
                }
                yield m;
            }
            case Comp c -> {
                List<Object> out = new ArrayList<>();
                Scope cs = new Scope(s);
                comp(c, 0, cs, out);
                yield out;
            }
            case Lambda l -> {
                Object[] defs = new Object[l.params().size()];
                for (int i = 0; i < defs.length; i++) {
                    Expr de = l.params().get(i).def();
                    defs[i] = de == null ? NO_DEFAULT : eval(de, s);
                }
                yield new Func("<lambda>", l.params(), defs, List.of(new Return(l.body(), l.line())), s);
            }
        };
    }

    private void comp(Comp c, int ci, Scope s, List<Object> out) {
        if (ci == c.clauses().size()) {
            out.add(eval(c.elt(), s));
            if (out.size() > 5_000_000) throw err("MemoryError", "sequence too large");
            return;
        }
        Clause cl = c.clauses().get(ci);
        for (Object x : iter(eval(cl.iter(), s))) {
            tick();
            assign(cl.target(), x, s);
            if (cl.cond() == null || truthy(eval(cl.cond(), s))) comp(c, ci + 1, s, out);
        }
    }

    private boolean compare(String op, Object a, Object b) {
        return switch (op) {
            case "==" -> eq(a, b);
            case "!=" -> !eq(a, b);
            case "<" -> cmp(a, b, "<") < 0;
            case ">" -> cmp(a, b, ">") > 0;
            case "<=" -> cmp(a, b, "<=") <= 0;
            case ">=" -> cmp(a, b, ">=") >= 0;
            case "in" -> contains(b, a);
            case "not in" -> !contains(b, a);
            case "is" -> same(a, b);
            case "is not" -> !same(a, b);
            default -> throw err("SyntaxError", "bad comparison");
        };
    }

    private static boolean same(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a instanceof Boolean || b instanceof Boolean) return a.equals(b);
        return false;
    }

    // ================= arithmetic =================
    private Object binop(String op, Object a, Object b) {
        if (op.equals("%") && a instanceof String fmt) return percentFormat(fmt, b);
        if (op.equals("+")) {
            if (a instanceof String x && b instanceof String y) return x + y;
            if (a instanceof List<?> x && b instanceof List<?> y) {
                List<Object> out = new ArrayList<>(x);
                out.addAll(y);
                return out;
            }
            if (a instanceof Tuple x && b instanceof Tuple y) {
                List<Object> out = new ArrayList<>(x.items());
                out.addAll(y.items());
                return new Tuple(out);
            }
        }
        if (op.equals("*")) {
            if ((a instanceof String || a instanceof List || a instanceof Tuple) && (b instanceof Long || b instanceof Boolean)) return repeat(a, lng(b));
            if ((b instanceof String || b instanceof List || b instanceof Tuple) && (a instanceof Long || a instanceof Boolean)) return repeat(b, lng(a));
        }
        if (!isNum(a) || !isNum(b)) {
            throw err("TypeError", "unsupported operand type(s) for " + op + ": '" + typeName(a) + "' and '" + typeName(b) + "'");
        }
        boolean ints = !(a instanceof Double) && !(b instanceof Double);
        if (ints) {
            long x = lng(a), y = lng(b);
            try {
                switch (op) {
                    case "+": return Math.addExact(x, y);
                    case "-": return Math.subtractExact(x, y);
                    case "*": return Math.multiplyExact(x, y);
                    case "/": if (y == 0) throw err("ZeroDivisionError", "division by zero"); return (double) x / y;
                    case "//": if (y == 0) throw err("ZeroDivisionError", "integer division or modulo by zero"); return Math.floorDiv(x, y);
                    case "%": if (y == 0) throw err("ZeroDivisionError", "integer modulo by zero"); return Math.floorMod(x, y);
                    case "**":
                        if (y < 0) return Math.pow(x, y);
                        long r = 1;
                        for (long i = 0; i < y; i++) {
                            r = Math.multiplyExact(r, x);
                            if (i > 70 && (x == 0 || x == 1)) break;
                        }
                        return r;
                    default: break;
                }
            } catch (ArithmeticException ex) {
                return switch (op) {
                    case "+" -> (double) x + y;
                    case "-" -> (double) x - y;
                    case "*" -> (double) x * y;
                    default -> Math.pow(x, y);
                };
            }
        }
        double x = dbl(a), y = dbl(b);
        return switch (op) {
            case "+" -> x + y;
            case "-" -> x - y;
            case "*" -> x * y;
            case "/" -> { if (y == 0) throw err("ZeroDivisionError", "float division by zero"); yield x / y; }
            case "//" -> { if (y == 0) throw err("ZeroDivisionError", "float floor division by zero"); yield Math.floor(x / y); }
            case "%" -> { if (y == 0) throw err("ZeroDivisionError", "float modulo by zero"); double m = x % y; yield m != 0 && (m < 0) != (y < 0) ? m + y : m; }
            case "**" -> Math.pow(x, y);
            default -> throw err("SyntaxError", "bad operator " + op);
        };
    }

    private Object repeat(Object seq, long n) {
        if (n < 0) n = 0;
        if (seq instanceof String s) {
            if ((long) s.length() * n > 1_000_000) throw err("MemoryError", "string too large");
            return s.repeat((int) n);
        }
        List<?> src = seq instanceof List<?> l ? l : ((Tuple) seq).items();
        if ((long) src.size() * n > 1_000_000) throw err("MemoryError", "sequence too large");
        List<Object> out = new ArrayList<>();
        for (long i = 0; i < n; i++) out.addAll(src);
        return seq instanceof Tuple ? new Tuple(out) : out;
    }

    // ================= calls =================
    private Object callValue(Object fn, List<Object> a, Map<String, Object> k) {
        tick();
        if (fn instanceof Native n) return n.fn().call(a, k);
        if (fn instanceof Func f) return callFunc(f, a, k);
        throw err("TypeError", "'" + typeName(fn) + "' object is not callable");
    }

    private Object callFunc(Func f, List<Object> a, Map<String, Object> k) {
        int np = f.params().size();
        if (a.size() > np) throw err("TypeError", f.name() + "() takes " + np + " positional argument" + (np == 1 ? "" : "s") + " but " + a.size() + " were given");
        Scope fs = new Scope(f.closure());
        int used = 0;
        for (int i = 0; i < np; i++) {
            String name = f.params().get(i).name();
            Object v;
            if (i < a.size()) {
                if (k.containsKey(name)) throw err("TypeError", f.name() + "() got multiple values for argument '" + name + "'");
                v = a.get(i);
            } else if (k.containsKey(name)) {
                v = k.get(name);
                used++;
            } else if (f.defaults()[i] != NO_DEFAULT) {
                v = f.defaults()[i];
                if (v instanceof List<?> l) { @SuppressWarnings("unchecked") List<Object> lo = (List<Object>) l; v = lo; }
            } else {
                throw err("TypeError", f.name() + "() missing required argument: '" + name + "'");
            }
            fs.vars.put(name, v);
        }
        if (used < k.size()) {
            for (String key : k.keySet()) {
                boolean known = false;
                for (Param p : f.params()) if (p.name().equals(key)) known = true;
                if (!known) throw err("TypeError", f.name() + "() got an unexpected keyword argument '" + key + "'");
            }
        }
        if (++depth > maxDepth) {
            depth--;
            throw err("RecursionError", "maximum recursion depth exceeded");
        }
        try {
            execBlock(f.body(), fs);
            return null;
        } catch (ReturnEx r) {
            return r.value;
        } catch (Flow fl) {
            throw err("SyntaxError", "'break'/'continue' outside loop");
        } finally {
            depth--;
        }
    }

    private Object getAttr(Object o, String name, int line) {
        if (o instanceof ApiObj) {
            if (!host.hasApi(name)) throw err("AttributeError", "'npc' object has no attribute '" + name + "'");
            return new Native(name, (a, k) -> host.callApi(name, a, k, line));
        }
        if (o instanceof Module m) {
            if (!m.attrs.containsKey(name)) throw err("AttributeError", "module '" + m.name + "' has no attribute '" + name + "'");
            return m.attrs.get(name);
        }
        if (o instanceof PyException pe) {
            if (name.equals("args")) return new Tuple(new ArrayList<>(List.of(pe.msg())));
            if (name.equals("message")) return pe.msg();
        }
        if (o instanceof String || o instanceof List || o instanceof Map || o instanceof Tuple) {
            if (!hasMethod(o, name)) throw err("AttributeError", "'" + typeName(o) + "' object has no attribute '" + name + "'");
            return new Native(name, (a, k) -> callMethod(o, name, a, k));
        }
        throw err("AttributeError", "'" + typeName(o) + "' object has no attribute '" + name + "'");
    }

    private static final Set<String> STR_M = Set.of("upper", "lower", "strip", "lstrip", "rstrip", "split", "join", "replace",
            "startswith", "endswith", "find", "count", "format", "isdigit", "isalpha", "title", "capitalize", "zfill", "ljust",
            "rjust", "center", "index", "splitlines");
    private static final Set<String> LIST_M = Set.of("append", "extend", "pop", "insert", "remove", "index", "count", "sort",
            "reverse", "copy", "clear");
    private static final Set<String> DICT_M = Set.of("get", "keys", "values", "items", "pop", "update", "setdefault", "copy", "clear");
    private static final Set<String> TUPLE_M = Set.of("index", "count");

    private static boolean hasMethod(Object o, String n) {
        if (o instanceof String) return STR_M.contains(n);
        if (o instanceof List) return LIST_M.contains(n);
        if (o instanceof Map) return DICT_M.contains(n);
        return TUPLE_M.contains(n);
    }

    private Object argOr(List<Object> a, int i, Object def) { return i < a.size() ? a.get(i) : def; }

    private void need(String fn, List<Object> a, int min, int max) {
        if (a.size() < min || a.size() > max) {
            throw err("TypeError", fn + "() takes " + (min == max ? "exactly " + min : "between " + min + " and " + max) + " argument" + (max == 1 ? "" : "s") + " (" + a.size() + " given)");
        }
    }

    private String strArg(String fn, List<Object> a, int i) {
        if (i >= a.size() || !(a.get(i) instanceof String s)) throw err("TypeError", fn + "() argument must be str");
        return s;
    }

    @SuppressWarnings("unchecked")
    private Object callMethod(Object o, String name, List<Object> a, Map<String, Object> k) {
        if (o instanceof String s) {
            switch (name) {
                case "upper": return s.toUpperCase(Locale.ROOT);
                case "lower": return s.toLowerCase(Locale.ROOT);
                case "strip": return a.isEmpty() ? s.strip() : stripChars(s, strArg(name, a, 0), true, true);
                case "lstrip": return a.isEmpty() ? s.stripLeading() : stripChars(s, strArg(name, a, 0), true, false);
                case "rstrip": return a.isEmpty() ? s.stripTrailing() : stripChars(s, strArg(name, a, 0), false, true);
                case "split": {
                    List<Object> out = new ArrayList<>();
                    if (a.isEmpty() || a.get(0) == null) {
                        for (String p : s.trim().split("\\s+")) if (!p.isEmpty()) out.add(p);
                        return out;
                    }
                    String sep = strArg(name, a, 0);
                    if (sep.isEmpty()) throw err("ValueError", "empty separator");
                    int i = 0, j;
                    while ((j = s.indexOf(sep, i)) >= 0) { out.add(s.substring(i, j)); i = j + sep.length(); }
                    out.add(s.substring(i));
                    return out;
                }
                case "splitlines": return new ArrayList<Object>(Arrays.asList((Object[]) s.split("\\R", -1)));
                case "join": {
                    need(name, a, 1, 1);
                    StringJoiner j = new StringJoiner(s);
                    for (Object x : iter(a.get(0))) {
                        if (!(x instanceof String xs)) throw err("TypeError", "sequence item: expected str instance, " + typeName(x) + " found");
                        j.add(xs);
                    }
                    return j.toString();
                }
                case "replace": need(name, a, 2, 3); return s.replace(strArg(name, a, 0), strArg(name, a, 1));
                case "startswith": return s.startsWith(strArg(name, a, 0));
                case "endswith": return s.endsWith(strArg(name, a, 0));
                case "find": return (long) s.indexOf(strArg(name, a, 0));
                case "index": {
                    int i = s.indexOf(strArg(name, a, 0));
                    if (i < 0) throw err("ValueError", "substring not found");
                    return (long) i;
                }
                case "count": {
                    String sub = strArg(name, a, 0);
                    if (sub.isEmpty()) return (long) s.length() + 1;
                    long c = 0;
                    for (int i = s.indexOf(sub); i >= 0; i = s.indexOf(sub, i + sub.length())) c++;
                    return c;
                }
                case "format": return strFormat(s, a, k);
                case "isdigit": return !s.isEmpty() && s.chars().allMatch(Character::isDigit);
                case "isalpha": return !s.isEmpty() && s.chars().allMatch(Character::isLetter);
                case "title": {
                    StringBuilder sb = new StringBuilder();
                    boolean up = true;
                    for (char c : s.toCharArray()) {
                        sb.append(up ? Character.toUpperCase(c) : Character.toLowerCase(c));
                        up = !Character.isLetter(c);
                    }
                    return sb.toString();
                }
                case "capitalize": return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(Locale.ROOT);
                case "zfill": {
                    int w = (int) lng(a.get(0));
                    return s.length() >= w ? s : "0".repeat(w - s.length()) + s;
                }
                case "ljust": return pad(s, (int) lng(a.get(0)), a.size() > 1 ? strArg(name, a, 1) : " ", 0);
                case "rjust": return pad(s, (int) lng(a.get(0)), a.size() > 1 ? strArg(name, a, 1) : " ", 2);
                case "center": return pad(s, (int) lng(a.get(0)), a.size() > 1 ? strArg(name, a, 1) : " ", 1);
                default: break;
            }
        } else if (o instanceof List<?> lraw) {
            List<Object> l = (List<Object>) lraw;
            switch (name) {
                case "append": need(name, a, 1, 1); l.add(a.get(0)); return null;
                case "extend": need(name, a, 1, 1); l.addAll(toList(a.get(0))); return null;
                case "insert": {
                    need(name, a, 2, 2);
                    long i = norm(lng(a.get(0)), l.size());
                    l.add((int) clamp(i, 0, l.size()), a.get(1));
                    return null;
                }
                case "pop": {
                    if (l.isEmpty()) throw err("IndexError", "pop from empty list");
                    return l.remove(a.isEmpty() ? l.size() - 1 : fixIndex(lng(a.get(0)), l.size(), "pop"));
                }
                case "remove": {
                    need(name, a, 1, 1);
                    for (int i = 0; i < l.size(); i++) if (eq(l.get(i), a.get(0))) { l.remove(i); return null; }
                    throw err("ValueError", "list.remove(x): x not in list");
                }
                case "index": {
                    need(name, a, 1, 1);
                    for (int i = 0; i < l.size(); i++) if (eq(l.get(i), a.get(0))) return (long) i;
                    throw err("ValueError", repr(a.get(0)) + " is not in list");
                }
                case "count": { long c = 0; for (Object x : l) if (eq(x, a.get(0))) c++; return c; }
                case "sort": sortList(l, k.get("key"), truthy(k.get("reverse"))); return null;
                case "reverse": Collections.reverse(l); return null;
                case "copy": return new ArrayList<>(l);
                case "clear": l.clear(); return null;
                default: break;
            }
        } else if (o instanceof Tuple t) {
            switch (name) {
                case "index": {
                    for (int i = 0; i < t.items().size(); i++) if (eq(t.items().get(i), a.get(0))) return (long) i;
                    throw err("ValueError", "tuple.index(x): x not in tuple");
                }
                case "count": { long c = 0; for (Object x : t.items()) if (eq(x, a.get(0))) c++; return c; }
                default: break;
            }
        } else if (o instanceof Map<?, ?> mraw) {
            Map<Object, Object> m = (Map<Object, Object>) mraw;
            switch (name) {
                case "get": need(name, a, 1, 2); return m.containsKey(a.get(0)) ? m.get(a.get(0)) : argOr(a, 1, null);
                case "keys": return new ArrayList<>(m.keySet());
                case "values": return new ArrayList<>(m.values());
                case "items": {
                    List<Object> out = new ArrayList<>();
                    for (Map.Entry<Object, Object> e : m.entrySet()) out.add(new Tuple(new ArrayList<>(Arrays.asList(e.getKey(), e.getValue()))));
                    return out;
                }
                case "pop": {
                    need(name, a, 1, 2);
                    if (m.containsKey(a.get(0))) return m.remove(a.get(0));
                    if (a.size() > 1) return a.get(1);
                    throw err("KeyError", repr(a.get(0)));
                }
                case "update": {
                    if (!a.isEmpty() && a.get(0) instanceof Map<?, ?> src) m.putAll((Map<Object, Object>) src);
                    m.putAll(k);
                    return null;
                }
                case "setdefault": {
                    if (!m.containsKey(a.get(0))) m.put(a.get(0), argOr(a, 1, null));
                    return m.get(a.get(0));
                }
                case "copy": return new LinkedHashMap<>(m);
                case "clear": m.clear(); return null;
                default: break;
            }
        }
        throw err("AttributeError", "'" + typeName(o) + "' object has no attribute '" + name + "'");
    }

    private static String stripChars(String s, String chars, boolean left, boolean right) {
        int i = 0, j = s.length();
        if (left) while (i < j && chars.indexOf(s.charAt(i)) >= 0) i++;
        if (right) while (j > i && chars.indexOf(s.charAt(j - 1)) >= 0) j--;
        return s.substring(i, j);
    }

    private static String pad(String s, int w, String fill, int mode) {
        if (fill.length() != 1) throw err("TypeError", "The fill character must be exactly one character long");
        int p = w - s.length();
        if (p <= 0) return s;
        return switch (mode) {
            case 0 -> s + fill.repeat(p);
            case 1 -> fill.repeat(p / 2) + s + fill.repeat(p - p / 2);
            default -> fill.repeat(p) + s;
        };
    }

    private void sortList(List<Object> l, Object key, boolean reverse) {
        if (key == null) {
            l.sort((x, y) -> reverse ? cmp(y, x, "<") : cmp(x, y, "<"));
            return;
        }
        List<Object[]> pairs = new ArrayList<>();
        for (Object x : l) pairs.add(new Object[]{callValue(key, new ArrayList<>(List.of(x == null ? "" : x)), Map.of()), x});
        pairs.sort((x, y) -> reverse ? cmp(y[0], x[0], "<") : cmp(x[0], y[0], "<"));
        l.clear();
        for (Object[] p : pairs) l.add(p[1]);
    }

    // ================= builtins =================
    private void def(String name, Fn fn) { builtins.put(name, new Native(name, fn)); }

    private Object toInt(Object v) {
        if (v instanceof Long) return v;
        if (v instanceof Boolean b) return b ? 1L : 0L;
        if (v instanceof Double d) {
            if (Double.isNaN(d) || Double.isInfinite(d)) throw err("ValueError", "cannot convert float " + fstr(d) + " to integer");
            return (long) (double) d;
        }
        if (v instanceof String s) {
            try { return Long.parseLong(s.trim().replace("_", "")); }
            catch (NumberFormatException e) { throw err("ValueError", "invalid literal for int() with base 10: " + repr(s)); }
        }
        throw err("TypeError", "int() argument must be a string or a number, not '" + typeName(v) + "'");
    }

    private Object toFloat(Object v) {
        if (v instanceof Double) return v;
        if (isNum(v)) return dbl(v);
        if (v instanceof String s) {
            try { return Double.parseDouble(s.trim()); }
            catch (NumberFormatException e) { throw err("ValueError", "could not convert string to float: " + repr(s)); }
        }
        throw err("TypeError", "float() argument must be a string or a number, not '" + typeName(v) + "'");
    }

    private Object minMax(String name, List<Object> a, Map<String, Object> k, boolean max) {
        List<Object> items = a.size() == 1 ? toList(a.get(0)) : a;
        if (items.isEmpty()) {
            if (k.containsKey("default")) return k.get("default");
            throw err("ValueError", name + "() arg is an empty sequence");
        }
        Object key = k.get("key");
        Object best = items.get(0);
        Object bestKey = key == null ? best : callValue(key, new ArrayList<>(List.of(best)), Map.of());
        for (int i = 1; i < items.size(); i++) {
            Object x = items.get(i);
            Object xk = key == null ? x : callValue(key, new ArrayList<>(List.of(x)), Map.of());
            int c = cmp(xk, bestKey, max ? ">" : "<");
            if (max ? c > 0 : c < 0) { best = x; bestKey = xk; }
        }
        return best;
    }

    private void installBuiltins() {
        def("print", (a, k) -> {
            String sep = k.containsKey("sep") ? str(k.get("sep")) : " ";
            StringJoiner j = new StringJoiner(sep);
            for (Object x : a) j.add(str(x));
            host.print(j.toString());
            return null;
        });
        def("len", (a, k) -> {
            need("len", a, 1, 1);
            Object o = a.get(0);
            if (o instanceof String s) return (long) s.length();
            if (o instanceof List<?> l) return (long) l.size();
            if (o instanceof Tuple t) return (long) t.items().size();
            if (o instanceof Map<?, ?> m) return (long) m.size();
            if (o instanceof PyRange r) return r.size();
            throw err("TypeError", "object of type '" + typeName(o) + "' has no len()");
        });
        def("range", (a, k) -> {
            need("range", a, 1, 3);
            for (Object x : a) if (!(x instanceof Long)) throw err("TypeError", "'" + typeName(x) + "' object cannot be interpreted as an integer");
            long start = a.size() == 1 ? 0 : (Long) a.get(0), stop = a.size() == 1 ? (Long) a.get(0) : (Long) a.get(1);
            long step = a.size() == 3 ? (Long) a.get(2) : 1;
            if (step == 0) throw err("ValueError", "range() arg 3 must not be zero");
            return new PyRange(start, stop, step);
        });
        def("str", (a, k) -> a.isEmpty() ? "" : str(a.get(0)));
        def("repr", (a, k) -> repr(a.get(0)));
        def("int", (a, k) -> a.isEmpty() ? (Object) 0L : toInt(a.get(0)));
        def("float", (a, k) -> a.isEmpty() ? (Object) 0.0 : toFloat(a.get(0)));
        def("bool", (a, k) -> !a.isEmpty() && truthy(a.get(0)));
        def("abs", (a, k) -> {
            need("abs", a, 1, 1);
            Object v = a.get(0);
            if (v instanceof Double d) return Math.abs(d);
            if (isNum(v)) return Math.abs(lng(v));
            throw err("TypeError", "bad operand type for abs(): '" + typeName(v) + "'");
        });
        def("min", (a, k) -> minMax("min", a, k, false));
        def("max", (a, k) -> minMax("max", a, k, true));
        def("sum", (a, k) -> {
            Object acc = a.size() > 1 ? a.get(1) : (Object) 0L;
            for (Object x : iter(a.get(0))) acc = binop("+", acc, x);
            return acc;
        });
        def("round", (a, k) -> {
            need("round", a, 1, 2);
            Object v = a.get(0);
            if (!isNum(v)) throw err("TypeError", "type " + typeName(v) + " doesn't define __round__ method");
            if (a.size() == 1 || a.get(1) == null) return (long) Math.rint(dbl(v));
            if (v instanceof Long) return v;
            int nd = (int) lng(a.get(1));
            return new BigDecimal(dbl(v)).setScale(nd, RoundingMode.HALF_EVEN).doubleValue();
        });
        def("sorted", (a, k) -> { List<Object> l = toList(a.get(0)); sortList(l, k.get("key"), truthy(k.get("reverse"))); return l; });
        def("list", (a, k) -> a.isEmpty() ? new ArrayList<>() : toList(a.get(0)));
        def("tuple", (a, k) -> new Tuple(a.isEmpty() ? new ArrayList<>() : toList(a.get(0))));
        def("dict", (a, k) -> {
            Map<Object, Object> m = new LinkedHashMap<>();
            if (!a.isEmpty()) {
                if (a.get(0) instanceof Map<?, ?> src) m.putAll(src);
                else for (Object pair : iter(a.get(0))) {
                    List<Object> kv = toList(pair);
                    if (kv.size() != 2) throw err("ValueError", "dictionary update sequence element has wrong length");
                    m.put(kv.get(0), kv.get(1));
                }
            }
            m.putAll(k);
            return m;
        });
        def("enumerate", (a, k) -> {
            long i = a.size() > 1 ? lng(a.get(1)) : 0;
            List<Object> out = new ArrayList<>();
            for (Object x : iter(a.get(0))) out.add(new Tuple(new ArrayList<>(Arrays.asList(i++, x))));
            return out;
        });
        def("zip", (a, k) -> {
            List<List<Object>> ls = new ArrayList<>();
            int n = Integer.MAX_VALUE;
            for (Object x : a) { List<Object> l = toList(x); ls.add(l); n = Math.min(n, l.size()); }
            List<Object> out = new ArrayList<>();
            if (ls.isEmpty()) return out;
            for (int i = 0; i < n; i++) {
                List<Object> row = new ArrayList<>();
                for (List<Object> l : ls) row.add(l.get(i));
                out.add(new Tuple(row));
            }
            return out;
        });
        def("reversed", (a, k) -> { List<Object> l = toList(a.get(0)); Collections.reverse(l); return l; });
        def("any", (a, k) -> { for (Object x : iter(a.get(0))) if (truthy(x)) return true; return false; });
        def("all", (a, k) -> { for (Object x : iter(a.get(0))) if (!truthy(x)) return false; return true; });
        def("ord", (a, k) -> (long) strArg("ord", a, 0).codePointAt(0));
        def("chr", (a, k) -> new String(Character.toChars((int) lng(a.get(0)))));
        def("divmod", (a, k) -> new Tuple(new ArrayList<>(Arrays.asList(binop("//", a.get(0), a.get(1)), binop("%", a.get(0), a.get(1))))));
        def("pow", (a, k) -> binop("**", a.get(0), a.get(1)));
        def("type", (a, k) -> typeName(a.get(0)));
        def("isinstance", (a, k) -> {
            String t = a.get(1) instanceof String s ? s : "";
            return typeName(a.get(0)).equals(t) || (t.equals("float") && a.get(0) instanceof Long);
        });
        for (String ex : List.of("Exception", "ValueError", "TypeError", "NpcError", "RuntimeError", "IndexError", "KeyError")) {
            def(ex, (a, k) -> new PyException(ex, a.isEmpty() ? "" : str(a.get(0))));
        }
        builtins.put("int_t", null);
        builtins.remove("int_t");

        Module math = new Module("math");
        math.attrs.put("pi", Math.PI);
        math.attrs.put("e", Math.E);
        math.attrs.put("inf", Double.POSITIVE_INFINITY);
        mathFn(math, "sqrt", Math::sqrt);
        mathFn(math, "sin", Math::sin);
        mathFn(math, "cos", Math::cos);
        mathFn(math, "tan", Math::tan);
        mathFn(math, "atan", Math::atan);
        mathFn(math, "exp", Math::exp);
        mathFn(math, "log10", Math::log10);
        mathFn(math, "fabs", Math::abs);
        math.attrs.put("log", new Native("log", (a, k) -> {
            double x = dbl(a.get(0));
            if (x <= 0) throw err("ValueError", "math domain error");
            return a.size() > 1 ? Math.log(x) / Math.log(dbl(a.get(1))) : Math.log(x);
        }));
        math.attrs.put("floor", new Native("floor", (a, k) -> (long) Math.floor(dbl(a.get(0)))));
        math.attrs.put("ceil", new Native("ceil", (a, k) -> (long) Math.ceil(dbl(a.get(0)))));
        math.attrs.put("atan2", new Native("atan2", (a, k) -> Math.atan2(dbl(a.get(0)), dbl(a.get(1)))));
        math.attrs.put("hypot", new Native("hypot", (a, k) -> Math.hypot(dbl(a.get(0)), dbl(a.get(1)))));
        math.attrs.put("pow", new Native("pow", (a, k) -> Math.pow(dbl(a.get(0)), dbl(a.get(1)))));
        modules.put("math", math);

        Module random = new Module("random");
        random.attrs.put("random", new Native("random", (a, k) -> rnd.nextDouble()));
        random.attrs.put("randint", new Native("randint", (a, k) -> {
            long lo = lng(a.get(0)), hi = lng(a.get(1));
            if (hi < lo) throw err("ValueError", "empty range for randint()");
            return lo + (long) (rnd.nextDouble() * (hi - lo + 1));
        }));
        random.attrs.put("uniform", new Native("uniform", (a, k) -> dbl(a.get(0)) + rnd.nextDouble() * (dbl(a.get(1)) - dbl(a.get(0)))));
        random.attrs.put("choice", new Native("choice", (a, k) -> {
            List<Object> l = toList(a.get(0));
            if (l.isEmpty()) throw err("IndexError", "Cannot choose from an empty sequence");
            return l.get(rnd.nextInt(l.size()));
        }));
        random.attrs.put("shuffle", new Native("shuffle", (a, k) -> {
            if (!(a.get(0) instanceof List<?> l)) throw err("TypeError", "shuffle() needs a list");
            Collections.shuffle(l, rnd);
            return null;
        }));
        modules.put("random", random);
    }

    private void mathFn(Module m, String name, java.util.function.DoubleUnaryOperator f) {
        m.attrs.put(name, new Native(name, (a, k) -> {
            need(name, a, 1, 1);
            if (!isNum(a.get(0))) throw err("TypeError", "must be real number, not " + typeName(a.get(0)));
            double x = dbl(a.get(0));
            if (name.equals("sqrt") && x < 0) throw err("ValueError", "math domain error");
            return f.applyAsDouble(x);
        }));
    }

    private Module module(String name) {
        Module m = modules.get(name);
        if (m != null) return m;
        String src = host.loadModule(name);
        if (src == null) return null;
        List<Stmt> prog;
        try {
            prog = Parser.parse(src);
        } catch (PyError e) {
            throw err("ImportError", "error in module '" + name + "': " + e.type + ": " + e.getMessage() + " (line " + e.line + ")");
        }
        m = new Module(name);
        modules.put(name, m); // registered first so circular imports do not recurse forever
        Scope ms = new Scope(root);
        try {
            execBlock(prog, ms);
        } catch (ReturnEx | Flow f) {
            throw err("SyntaxError", "'return'/'break' outside function or loop");
        }
        m.attrs.putAll(ms.vars);
        return m;
    }
}
