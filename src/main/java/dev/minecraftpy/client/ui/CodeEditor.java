package dev.minecraftpy.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.minecraftpy.lang.Parser;
import dev.minecraftpy.lang.PyError;
import dev.minecraftpy.script.ApiSpec;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A code editor for the Minecraft.py language: syntax colours, selection, undo/redo, auto-indent, auto-pairing,
 * autocomplete with signatures, live syntax diagnostics and "currently running line" highlighting.
 */
public final class CodeEditor {
    public static final int LH = 11;

    private static final int C_DEFAULT = 0xFFD4D4D4, C_KEYWORD = 0xFFC586C0, C_CONST = 0xFF569CD6, C_STRING = 0xFFCE9178,
            C_NUMBER = 0xFFB5CEA8, C_COMMENT = 0xFF6A9955, C_FUNC = 0xFFDCDCAA, C_BUILTIN = 0xFF4FC1FF, C_API = 0xFF4EC9B0,
            C_NPC = 0xFF9CDCFE, C_BRACE = 0xFFFFD700;

    private static final Set<String> KEYWORDS = Set.of("and", "as", "break", "continue", "def", "elif", "else", "except",
            "finally", "for", "from", "global", "if", "import", "in", "is", "lambda", "not", "or", "pass", "raise", "return",
            "try", "while");
    private static final Set<String> CONSTS = Set.of("True", "False", "None", "North", "East", "South", "West");
    private static final Map<String, String> BUILTINS = Map.ofEntries(
            Map.entry("print", "print(*values, sep=' ')"), Map.entry("len", "len(x)"), Map.entry("range", "range(stop) | range(start, stop, step)"),
            Map.entry("str", "str(x)"), Map.entry("int", "int(x)"), Map.entry("float", "float(x)"), Map.entry("bool", "bool(x)"),
            Map.entry("abs", "abs(x)"), Map.entry("min", "min(a, b, ...) | min(iterable, key=f)"), Map.entry("max", "max(a, b, ...) | max(iterable, key=f)"),
            Map.entry("sum", "sum(iterable, start=0)"), Map.entry("round", "round(x, digits=None)"),
            Map.entry("sorted", "sorted(iterable, key=None, reverse=False)"), Map.entry("list", "list(iterable)"),
            Map.entry("tuple", "tuple(iterable)"), Map.entry("dict", "dict(pairs)"), Map.entry("enumerate", "enumerate(iterable, start=0)"),
            Map.entry("zip", "zip(a, b, ...)"), Map.entry("reversed", "reversed(seq)"), Map.entry("any", "any(iterable)"),
            Map.entry("all", "all(iterable)"), Map.entry("ord", "ord(ch)"), Map.entry("chr", "chr(n)"),
            Map.entry("divmod", "divmod(a, b)"), Map.entry("pow", "pow(a, b)"), Map.entry("type", "type(x)"),
            Map.entry("isinstance", "isinstance(x, 'int')"), Map.entry("repr", "repr(x)"));
    private static final List<String> MATH = List.of("sqrt", "floor", "ceil", "sin", "cos", "tan", "atan", "atan2", "exp", "log",
            "log10", "hypot", "pow", "fabs", "pi", "e", "inf");
    private static final List<String> RANDOM = List.of("randint", "random", "choice", "uniform", "shuffle");

    private record Seg(String t, int color) {}
    private record Snap(String text, int row, int col) {}
    private record Item(String name, String detail, int color, boolean call) {}

    // ---- text model
    private final List<String> lines = new ArrayList<>();
    private int row, col, arow, acol;
    private long version;
    private final Deque<Snap> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private String lastKind = "";
    private long lastUndoTime;
    private long lastEdit = System.currentTimeMillis();
    private boolean diagDirty = true;
    private String diagMsg;
    private int diagLine;
    public boolean dirty;

    // ---- view state
    private int scrollY, scrollX;
    private int bx, by, bw, bh, codeX, codeW, codeH, gutterW;
    private boolean draggingSel, draggingBar, draggingHBar;
    private int hMax, hGrab;
    private int barGrab;
    private long blinkBase = System.currentTimeMillis();
    private long cacheVersion = -1;
    private final List<List<Seg>> cache = new ArrayList<>();
    private final List<Integer> startState = new ArrayList<>();
    private int maxLineW;

    // ---- completion
    private List<Item> comp = List.of();
    private int compSel, compScroll, compStart;

    /** Called for editor-level commands: "run" or "save". */
    public java.util.function.Consumer<String> commands = c -> { };

    public CodeEditor(String text) {
        setText(text);
        dirty = false;
    }

    // ================================================================ model

    public void setText(String text) {
        lines.clear();
        for (String l : text.replace("\r", "").split("\n", -1)) lines.add(l.replace("\t", "    "));
        if (lines.isEmpty()) lines.add("");
        row = col = arow = acol = 0;
        undo.clear();
        redo.clear();
        version++;
        diagDirty = true;
        scrollY = scrollX = 0;
        closeCompletion();
    }

    public String text() { return String.join("\n", lines); }

    /** Replaces the text with a collaborator's version but keeps the cursor (and scroll position) where the user was working. */
    public void applyRemote(String newText) {
        String old = text();
        int off = 0;
        for (int r = 0; r < row && r < lines.size(); r++) off += lines.get(r).length() + 1;
        off += col;
        int aoff = 0;
        for (int r = 0; r < arow && r < lines.size(); r++) aoff += lines.get(r).length() + 1;
        aoff += acol;
        int noff = dev.minecraftpy.script.TextMerge.shiftOffset(old, newText, off);
        int naoff = dev.minecraftpy.script.TextMerge.shiftOffset(old, newText, aoff);
        lines.clear();
        for (String l : newText.replace("\r", "").split("\n", -1)) lines.add(l.replace("\t", "    "));
        if (lines.isEmpty()) lines.add("");
        int[] c = toRowCol(noff), a = toRowCol(naoff);
        row = c[0];
        col = c[1];
        arow = a[0];
        acol = a[1];
        undo.clear();
        redo.clear();
        version++;
        diagDirty = true;
        closeCompletion();
    }

    private int[] toRowCol(int offset) {
        int rem = Math.max(0, offset);
        for (int r = 0; r < lines.size(); r++) {
            int len = lines.get(r).length();
            if (rem <= len) return new int[]{r, rem};
            rem -= len + 1;
        }
        return new int[]{lines.size() - 1, lines.get(lines.size() - 1).length()};
    }

    /** Recently executed lines (line -> millis), set by the screen before render. */
    public java.util.Map<Integer, Long> flash = java.util.Map.of();

    public int lineCount() { return lines.size(); }

    /** Text of a line (1-based), or "" when out of range. */
    public String lineText(int line) { return line >= 1 && line <= lines.size() ? lines.get(line - 1).strip() : ""; }

    public int cursorRow() { return row + 1; }

    public int cursorCol() { return col + 1; }

    public String diagnostic() { return diagMsg; }

    public int diagnosticLine() { return diagLine; }

    private boolean hasSel() { return row != arow || col != acol; }

    private int[] selOrdered() {
        if (row < arow || (row == arow && col <= acol)) return new int[]{row, col, arow, acol};
        return new int[]{arow, acol, row, col};
    }

    private String selectedText() {
        if (!hasSel()) return "";
        int[] s = selOrdered();
        if (s[0] == s[2]) return lines.get(s[0]).substring(s[1], s[3]);
        StringBuilder sb = new StringBuilder(lines.get(s[0]).substring(s[1]));
        for (int r = s[0] + 1; r < s[2]; r++) sb.append('\n').append(lines.get(r));
        return sb.append('\n').append(lines.get(s[2]), 0, s[3]).toString();
    }

    private void begin(String kind) {
        long now = System.currentTimeMillis();
        boolean merge = (kind.equals("type") || kind.equals("del")) && kind.equals(lastKind) && now - lastUndoTime < 900;
        if (!merge) {
            undo.push(new Snap(text(), row, col));
            while (undo.size() > 200) undo.removeLast();
        }
        redo.clear();
        lastKind = kind;
        lastUndoTime = now;
    }

    private void changed() {
        version++;
        lastEdit = System.currentTimeMillis();
        diagDirty = true;
        dirty = true;
        arow = row;
        acol = col;
        reveal();
        blinkBase = lastEdit;
    }

    private boolean deleteSelection() {
        if (!hasSel()) return false;
        int[] s = selOrdered();
        String first = lines.get(s[0]), last = lines.get(s[2]);
        lines.set(s[0], first.substring(0, s[1]) + last.substring(s[3]));
        for (int r = s[2]; r > s[0]; r--) lines.remove(r);
        row = arow = s[0];
        col = acol = s[1];
        return true;
    }

    private void insert(String s, String kind) {
        begin(kind);
        deleteSelection();
        String[] parts = s.replace("\r", "").replace("\t", "    ").split("\n", -1);
        String cur = lines.get(row), before = cur.substring(0, col), after = cur.substring(col);
        if (parts.length == 1) {
            lines.set(row, before + parts[0] + after);
            col += parts[0].length();
        } else {
            lines.set(row, before + parts[0]);
            for (int i = 1; i < parts.length - 1; i++) lines.add(row + i, parts[i]);
            lines.add(row + parts.length - 1, parts[parts.length - 1] + after);
            row += parts.length - 1;
            col = parts[parts.length - 1].length();
        }
        changed();
    }

    /** Inserts text at the cursor (used by the docs panel). */
    public void insertText(String s) { insert(s, "paste"); }

    public void gotoLine(int line) {
        row = Math.max(0, Math.min(lines.size() - 1, line - 1));
        col = lines.get(row).length() - lines.get(row).stripLeading().length();
        arow = row;
        acol = col;
        reveal();
    }

    private void restore(Snap s) {
        String t = s.text();
        lines.clear();
        lines.addAll(List.of(t.split("\n", -1)));
        row = Math.min(s.row(), lines.size() - 1);
        col = Math.min(s.col(), lines.get(row).length());
        arow = row;
        acol = col;
        version++;
        diagDirty = true;
        dirty = true;
        lastKind = "";
        closeCompletion();
        reveal();
    }

    // ================================================================ highlighting

    private void rebuildCache() {
        if (cacheVersion == version) return;
        cacheVersion = version;
        cache.clear();
        startState.clear();
        int state = 0;
        for (String l : lines) {
            startState.add(state);
            List<Seg> segs = new ArrayList<>();
            state = highlight(l, state, segs);
            cache.add(segs);
        }
    }

    /** state: 0 normal, 1 inside ''' string, 2 inside """ string. Returns the state at the end of the line. */
    private static int highlight(String s, int state, List<Seg> out) {
        int n = s.length(), i = 0;
        String prevWord = "";
        char prevSig = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (state != 0) {
                String close = state == 1 ? "'''" : "\"\"\"";
                int j = s.indexOf(close, i);
                if (j < 0) {
                    out.add(new Seg(s.substring(i), C_STRING));
                    return state;
                }
                out.add(new Seg(s.substring(i, j + 3), C_STRING));
                i = j + 3;
                state = 0;
                continue;
            }
            if (c == '#') {
                out.add(new Seg(s.substring(i), C_COMMENT));
                return 0;
            }
            boolean fprefix = (c == 'f' || c == 'F') && i + 1 < n && (s.charAt(i + 1) == '"' || s.charAt(i + 1) == '\'');
            if (c == '"' || c == '\'' || fprefix) {
                int start = i;
                if (fprefix) i++;
                char q = s.charAt(i);
                if (s.startsWith("" + q + q + q, i)) {
                    int j = s.indexOf("" + q + q + q, i + 3);
                    if (j < 0) {
                        out.add(new Seg(s.substring(start), C_STRING));
                        return q == '\'' ? 1 : 2;
                    }
                    out.add(new Seg(s.substring(start, j + 3), C_STRING));
                    i = j + 3;
                } else {
                    int j = i + 1;
                    while (j < n && s.charAt(j) != q) j += s.charAt(j) == '\\' ? 2 : 1;
                    j = Math.min(n, j + 1);
                    String lit = s.substring(start, j);
                    if (fprefix && lit.indexOf('{') >= 0) splitFString(lit, out);
                    else out.add(new Seg(lit, C_STRING));
                    i = j;
                }
                prevSig = '"';
                continue;
            }
            if (Character.isDigit(c) || (c == '.' && i + 1 < n && Character.isDigit(s.charAt(i + 1)))) {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '.' || s.charAt(j) == '_')) j++;
                out.add(new Seg(s.substring(i, j), C_NUMBER));
                i = j;
                prevSig = '1';
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) j++;
                String w = s.substring(i, j);
                int k = j;
                while (k < n && s.charAt(k) == ' ') k++;
                boolean call = k < n && s.charAt(k) == '(';
                int color;
                if (KEYWORDS.contains(w)) color = C_KEYWORD;
                else if (CONSTS.contains(w)) color = C_CONST;
                else if (prevSig == '.') {
                    if (prevWord.equals("npc") && ApiSpec.has(w)) color = C_API;
                    else color = call ? C_FUNC : C_NPC;
                } else if (w.equals("npc") || w.equals("math") || w.equals("random")) color = C_CONST;
                else if (prevWord.equals("def")) color = C_FUNC;
                else if (ApiSpec.has(w) && call) color = C_API;
                else if (BUILTINS.containsKey(w) && call) color = C_BUILTIN;
                else color = call ? C_FUNC : C_DEFAULT;
                out.add(new Seg(w, color));
                prevWord = w;
                prevSig = 'w';
                i = j;
                continue;
            }
            int color = "()[]{}".indexOf(c) >= 0 ? C_BRACE : C_DEFAULT;
            if (c == ' ') {
                int j = i;
                while (j < n && s.charAt(j) == ' ') j++;
                out.add(new Seg(s.substring(i, j), C_DEFAULT));
                i = j;
                continue;
            }
            out.add(new Seg(String.valueOf(c), color));
            if (c != ' ') prevSig = c;
            i++;
        }
        return state;
    }

    private static void splitFString(String lit, List<Seg> out) {
        int i = 0, n = lit.length();
        StringBuilder cur = new StringBuilder();
        while (i < n) {
            char c = lit.charAt(i);
            if (c == '{' && i + 1 < n && lit.charAt(i + 1) == '{') { cur.append("{{"); i += 2; continue; }
            if (c == '{') {
                int j = lit.indexOf('}', i);
                if (j < 0) break;
                if (cur.length() > 0) { out.add(new Seg(cur.toString(), C_STRING)); cur.setLength(0); }
                out.add(new Seg("{", C_BRACE));
                out.add(new Seg(lit.substring(i + 1, j), C_NPC));
                out.add(new Seg("}", C_BRACE));
                i = j + 1;
                continue;
            }
            cur.append(c);
            i++;
        }
        if (i < n) cur.append(lit, i, n);
        if (cur.length() > 0) out.add(new Seg(cur.toString(), C_STRING));
    }

    private boolean inStringOrComment(int r, int c) {
        rebuildCache();
        int state = startState.get(r);
        if (state != 0) return true;
        String s = lines.get(r);
        char q = 0;
        for (int i = 0; i < Math.min(c, s.length()); i++) {
            char ch = s.charAt(i);
            if (q != 0) {
                if (ch == '\\') i++;
                else if (ch == q) q = 0;
            } else if (ch == '"' || ch == '\'') q = ch;
            else if (ch == '#') return true;
        }
        return q != 0;
    }

    // ================================================================ geometry helpers

    private int colAt(String line, int px, Font f) {
        int x = 0;
        for (int i = 0; i < line.length(); i++) {
            int cw = f.width(String.valueOf(line.charAt(i)));
            if (px < x + cw / 2) return i;
            x += cw;
        }
        return line.length();
    }

    private int xOf(String line, int c, Font f) {
        return f.width(line.substring(0, Math.min(c, line.length())));
    }

    private void reveal() {
        revealPending = true;
    }

    private boolean revealPending;

    private void doReveal(Font f) {
        revealPending = false;
        int top = row * LH, bottom = top + LH;
        if (top < scrollY) scrollY = top;
        if (bottom > scrollY + codeH) scrollY = bottom - codeH;
        int cx = xOf(lines.get(row), col, f);
        if (cx < scrollX) scrollX = Math.max(0, cx - 20);
        if (cx > scrollX + codeW - 14) scrollX = cx - codeW + 40;
    }

    // ================================================================ render

    /** Text zoom shared by every script editor (Ctrl+scroll changes it). */
    public static float scale = 1f;
    private int ox, oy; // screen origin of the editor; mouse positions are mapped from screen to the scaled editor space

    private double vx(double mx) { return ox + (mx - ox) / scale; }

    private double vy(double my) { return oy + (my - oy) / scale; }

    public void render(GuiGraphicsExtractor g, Font f, int x, int y, int w, int h, boolean focused, int runLine, int errLine, String errMsg) {
        ox = x;
        oy = y;
        if (scale == 1f) {
            renderScaled(g, f, x, y, w, h, focused, runLine, errLine, errMsg);
            return;
        }
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale, scale);
        g.pose().translate(-x, -y);
        renderScaled(g, f, x, y, Math.round(w / scale), Math.round(h / scale), focused, runLine, errLine, errMsg);
        g.pose().popMatrix();
    }

    private void renderScaled(GuiGraphicsExtractor g, Font f, int x, int y, int w, int h, boolean focused, int runLine, int errLine, String errMsg) {
        bx = x; by = y; bw = w; bh = h;
        rebuildCache();
        long now = System.currentTimeMillis();
        if (diagDirty && now - lastEdit > 350) updateDiagnostics();

        gutterW = f.width(String.valueOf(Math.max(9, lines.size()))) + 22;
        codeX = x + gutterW;
        codeW = w - gutterW - 7;
        codeH = h - 7;
        if (revealPending) doReveal(f);
        int totalH = lines.size() * LH;
        scrollY = Math.max(0, Math.min(scrollY, Math.max(0, totalH - codeH + LH * 2)));
        maxLineW = 0;
        for (String l : lines) maxLineW = Math.max(maxLineW, f.width(l));
        scrollX = Math.max(0, Math.min(scrollX, Math.max(0, maxLineW - codeW + 40)));

        g.fill(x, y, x + w, y + h, Ui.CODE_BG);
        g.fill(x, y, x + gutterW - 3, y + h, 0xFF0A0D13);
        g.fill(x + gutterW - 3, y, x + gutterW - 2, y + h, Ui.EDGE);

        int first = scrollY / LH, last = Math.min(lines.size() - 1, (scrollY + codeH) / LH);
        int spaceW = f.width(" ");
        int[] sel = selOrdered();
        boolean hasSel = hasSel();
        int errShown = errLine > 0 ? errLine : (diagMsg != null ? diagLine : 0);
        String errText = errLine > 0 ? errMsg : diagMsg;

        g.enableScissor(codeX, y, codeX + codeW, y + codeH);
        for (int r = first; r <= last; r++) {
            int ly = y + r * LH - scrollY;
            String line = lines.get(r);
            int tx = codeX - scrollX + 4;
            if (r == row && !hasSel) g.fill(codeX, ly, codeX + codeW, ly + LH, 0x12FFFFFF);
            Long fl = flash.get(r + 1);
            if (fl != null) {
                long age = System.currentTimeMillis() - fl;
                if (age < 900) g.fill(codeX, ly, codeX + codeW, ly + LH, (int) (0x44 * (1 - age / 900.0)) << 24 | 0x38BDF8);
            }
            if (r + 1 == runLine) {
                g.fill(codeX, ly, codeX + codeW, ly + LH, 0x3338BDF8);
                g.fill(codeX, ly, codeX + 2, ly + LH, Ui.ACCENT);
            }
            if (r + 1 == errShown) g.fill(codeX, ly, codeX + codeW, ly + LH, 0x30F87171);
            // indent guides
            int lead = line.length() - line.stripLeading().length();
            for (int k = 4; k <= lead; k += 4) {
                int gx = tx + spaceW * (k - 4) + 1;
                g.fill(gx, ly, gx + 1, ly + LH, 0x1EFFFFFF);
            }
            // selection
            if (hasSel && r >= sel[0] && r <= sel[2]) {
                int c1 = r == sel[0] ? sel[1] : 0, c2 = r == sel[2] ? sel[3] : line.length();
                int sx1 = tx + xOf(line, c1, f), sx2 = tx + xOf(line, c2, f) + (r < sel[2] ? 4 : 0);
                g.fill(sx1, ly, sx2, ly + LH, focused ? 0x663B82F6 : 0x40708090);
            }
            // text
            int cx = tx;
            for (Seg s : cache.get(r)) {
                if (cx + 200 > codeX - 40 && cx < codeX + codeW) g.text(f, s.t(), cx, ly + 1, s.color(), false);
                cx += f.width(s.t());
            }
            if (r + 1 == errShown) {
                for (int sx = tx; sx < Math.min(cx, codeX + codeW); sx += 2) g.fill(sx, ly + LH - 2 + ((sx / 2) % 2), sx + 2, ly + LH - 1 + ((sx / 2) % 2), Ui.RED);
                if (errText != null) g.text(f, "  \u25CF " + errText, cx + 4, ly + 1, 0xFFB45A5A, false);
            }
        }
        // bracket match
        int[] match = matchingBracket(f);
        if (match != null) {
            for (int k = 0; k < 4; k += 2) {
                int mr = match[k], mc = match[k + 1];
                String l = lines.get(mr);
                int mx1 = codeX - scrollX + 4 + xOf(l, mc, f), my1 = y + mr * LH - scrollY;
                g.outline(mx1 - 1, my1, f.width(String.valueOf(l.charAt(mc))) + 2, LH, 0xAAFFD700);
            }
        }
        // caret
        if (focused && ((now - blinkBase) / 530) % 2 == 0) {
            int cx = codeX - scrollX + 4 + xOf(lines.get(row), col, f), cy = y + row * LH - scrollY;
            g.fill(cx, cy, cx + 1, cy + LH, 0xFFFFFFFF);
        }
        g.disableScissor();

        // gutter
        g.enableScissor(x, y, x + gutterW - 2, y + codeH);
        for (int r = first; r <= last; r++) {
            int ly = y + r * LH - scrollY;
            boolean cur = r == row;
            String num = String.valueOf(r + 1);
            g.text(f, num, x + gutterW - 7 - f.width(num), ly + 1, cur ? Ui.TEXT : Ui.FAINT, false);
            if (r + 1 == runLine) Ui.tri(g, x + 3, ly + 1, 9, Ui.ACCENT);
            else if (r + 1 == errShown) {
                g.fill(x + 3, ly + 2, x + 10, ly + 9, Ui.RED);
                g.text(f, "!", x + 5, ly + 1, 0xFF1A0000, false);
            }
        }
        g.disableScissor();

        // scrollbars
        if (totalH + LH * 2 > codeH) {
            int th = Math.max(16, (int) ((long) codeH * codeH / (totalH + LH * 2)));
            int ty = y + (int) ((long) scrollY * (codeH - th) / Math.max(1, totalH + LH * 2 - codeH));
            g.fill(x + w - 6, y, x + w, y + codeH, 0x30000000);
            g.fill(x + w - 5, ty, x + w - 1, ty + th, draggingBar ? Ui.ACCENT : 0xFF3A4560);
        }
        hMax = maxLineW + 40;
        if (maxLineW + 40 > codeW) {
            int th = Math.max(16, codeW * codeW / (maxLineW + 40));
            int tx2 = codeX + (int) ((long) scrollX * (codeW - th) / Math.max(1, maxLineW + 40 - codeW));
            g.fill(codeX, y + h - 6, codeX + codeW, y + h, 0x30000000);
            g.fill(tx2, y + h - 5, tx2 + th, y + h - 1, draggingHBar ? Ui.ACCENT : 0xFF3A4560);
        }

        if (focused) {
            drawSignatureHelp(g, f);
            drawCompletion(g, f);
        }
    }

    private int[] matchingBracket(Font f) {
        String line = lines.get(row);
        int idx = -1;
        if (col < line.length() && "()[]{}".indexOf(line.charAt(col)) >= 0) idx = col;
        else if (col > 0 && "()[]{}".indexOf(line.charAt(col - 1)) >= 0) idx = col - 1;
        if (idx < 0) return null;
        char c = line.charAt(idx);
        String open = "([{", close = ")]}";
        boolean forward = open.indexOf(c) >= 0;
        char other = forward ? close.charAt(open.indexOf(c)) : open.charAt(close.indexOf(c));
        int depth = 0, r = row, i = idx, steps = 0;
        while (r >= 0 && r < lines.size() && steps++ < 6000) {
            String l = lines.get(r);
            while (i >= 0 && i < l.length()) {
                char ch = l.charAt(i);
                if (ch == c) depth++;
                else if (ch == other && --depth == 0) return new int[]{row, idx, r, i};
                i += forward ? 1 : -1;
            }
            r += forward ? 1 : -1;
            if (r < 0 || r >= lines.size()) break;
            i = forward ? 0 : lines.get(r).length() - 1;
        }
        return null;
    }

    // ================================================================ diagnostics

    private void updateDiagnostics() {
        diagDirty = false;
        try {
            Parser.parse(text());
            diagMsg = null;
            diagLine = 0;
        } catch (PyError e) {
            diagMsg = e.type + ": " + e.getMessage();
            diagLine = Math.max(1, Math.min(lines.size(), e.line));
        } catch (RuntimeException e) {
            diagMsg = null;
        }
    }

    // ================================================================ completion & signature help

    private void closeCompletion() { comp = List.of(); compSel = 0; compScroll = 0; }

    private static boolean wordChar(char c) { return Character.isLetterOrDigit(c) || c == '_'; }

    private static List<String> itemIds, blockIds;

    private static List<String> ids(boolean blocks) {
        if (blocks ? blockIds == null : itemIds == null) {
            List<String> l = new ArrayList<>();
            var reg = blocks ? net.minecraft.core.registries.BuiltInRegistries.BLOCK : net.minecraft.core.registries.BuiltInRegistries.ITEM;
            for (var key : reg.keySet()) {
                if (key.toString().equals("minecraft:air")) continue;
                l.add(key.getNamespace().equals("minecraft") ? key.getPath() : key.toString());
            }
            java.util.Collections.sort(l);
            if (blocks) blockIds = l; else itemIds = l;
        }
        return blocks ? blockIds : itemIds;
    }

    private static boolean subsequence(String needle, String hay) {
        int i = 0;
        for (int j = 0; j < hay.length() && i < needle.length(); j++) if (hay.charAt(j) == needle.charAt(i)) i++;
        return i == needle.length();
    }

    /** Inside the string argument of an item/block parameter: lazy-search every matching item or block id. */
    private boolean idCompletion(boolean force) {
        String line = lines.get(row);
        char quote = 0;
        int q = -1;
        for (int i = 0; i < col && i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quote == 0 && (ch == '"' || ch == '\'')) { quote = ch; q = i; }
            else if (quote != 0 && ch == quote) quote = 0;
            else if (quote == 0 && ch == '#') return false;
        }
        if (quote == 0) return false;
        int depth = 0, open = -1;
        for (int i = q - 1; i >= 0; i--) {
            char ch = line.charAt(i);
            if (ch == ')' || ch == ']' || ch == '}') depth++;
            else if (ch == '(' || ch == '[' || ch == '{') { if (depth == 0) { open = i; break; } depth--; }
        }
        if (open <= 0 || line.charAt(open) != '(') return false;
        int b = open;
        while (b > 0 && (wordChar(line.charAt(b - 1)) || line.charAt(b - 1) == '.')) b--;
        String name = line.substring(b, open);
        ApiSpec.Api api = ApiSpec.get(name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : name);
        if (api == null) return false;
        int pidx = 0;
        depth = 0;
        for (int i = open + 1; i < q; i++) {
            char ch = line.charAt(i);
            if (ch == '(' || ch == '[' || ch == '{') depth++;
            else if (ch == ')' || ch == ']' || ch == '}') depth--;
            else if (ch == ',' && depth == 0) pidx++;
        }
        if (pidx >= api.params.size()) return false;
        String pn = api.params.get(pidx).name();
        boolean blocks = pn.equals("block");
        if (!blocks && !pn.equals("item") && !pn.equals("seed")) return false;
        String typed = line.substring(q + 1, col).replace("*", "").toLowerCase();
        if (typed.startsWith("minecraft:")) typed = typed.substring(10);
        if (typed.isEmpty() && !force) { closeCompletion(); return true; }
        List<String> hits = new ArrayList<>();
        for (String id : ids(blocks)) {
            String n = id.toLowerCase();
            if (typed.isEmpty() || n.contains(typed) || (typed.length() >= 3 && subsequence(typed, n))) hits.add(id);
        }
        final String t = typed;
        hits.sort(Comparator.comparingInt((String id) -> id.startsWith(t) ? 0 : id.contains("_" + t) ? 1 : id.contains(t) ? 2 : 3)
                .thenComparingInt(String::length).thenComparing(x -> x));
        if (hits.isEmpty() || (hits.size() == 1 && hits.get(0).equals(typed))) { closeCompletion(); return true; }
        List<Item> out = new ArrayList<>();
        for (String h : hits) { if (out.size() >= 60) break; out.add(new Item(h, blocks ? "block" : "item", blocks ? 0xFF9CDCFE : 0xFFCE9178, false)); }
        comp = out;
        compSel = 0;
        compScroll = 0;
        compStart = q + 1;
        return true;
    }

    private void updateCompletion(boolean force) {
        if (idCompletion(force)) return;
        String line = lines.get(row);
        int s = col;
        while (s > 0 && wordChar(line.charAt(s - 1))) s--;
        String prefix = line.substring(s, col);
        if (inStringOrComment(row, col)) { closeCompletion(); return; }
        String obj = "";
        if (s > 0 && line.charAt(s - 1) == '.') {
            int e = s - 1, b = e;
            while (b > 0 && wordChar(line.charAt(b - 1))) b--;
            obj = line.substring(b, e);
            if (obj.isEmpty()) { closeCompletion(); return; }
        } else if (prefix.isEmpty() && !force) { closeCompletion(); return; }

        List<Item> all = new ArrayList<>();
        if (obj.equals("npc")) {
            for (ApiSpec.Api a : ApiSpec.ALL) all.add(new Item(a.name, a.signature() + " -> " + a.returns, 0xFF4EC9B0, true));
        } else if (obj.equals("math")) {
            for (String m : MATH) all.add(new Item(m, "math." + m, 0xFFDCDCAA, !m.equals("pi") && !m.equals("e") && !m.equals("inf")));
        } else if (obj.equals("random")) {
            for (String m : RANDOM) all.add(new Item(m, "random." + m, 0xFFDCDCAA, true));
        } else if (!obj.isEmpty()) {
            closeCompletion();
            return;
        } else {
            for (String k : KEYWORDS) all.add(new Item(k, "keyword", C_KEYWORD, false));
            for (String k : CONSTS) all.add(new Item(k, "constant", C_CONST, false));
            all.add(new Item("math", "module (import math)", C_CONST, false));
            all.add(new Item("random", "module (import random)", C_CONST, false));
            for (Map.Entry<String, String> b : BUILTINS.entrySet()) all.add(new Item(b.getKey(), b.getValue(), C_BUILTIN, true));
            for (ApiSpec.Api a : ApiSpec.ALL) all.add(new Item(a.name, a.signature() + " -> " + a.returns, 0xFF4EC9B0, true));
            for (String v : userNames()) all.add(new Item(v.endsWith("()") ? v.substring(0, v.length() - 2) : v, v.endsWith("()") ? "function" : "variable",
                    v.endsWith("()") ? C_FUNC : C_NPC, v.endsWith("()")));
        }
        String p = prefix.toLowerCase();
        List<Item> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Item it : all) {
            String n = it.name().toLowerCase();
            if (!seen.add(it.name())) continue;
            if (p.isEmpty() || n.startsWith(p) || (p.length() >= 2 && n.contains(p))) {
                if (n.equals(p) && !force) continue;
                out.add(it);
            }
        }
        out.sort(Comparator.comparingInt((Item it) -> it.name().toLowerCase().startsWith(p) ? 0 : 1)
                .thenComparingInt(it -> it.name().length()).thenComparing(Item::name));
        if (out.isEmpty()) { closeCompletion(); return; }
        comp = out.size() > 40 ? out.subList(0, 40) : out;
        compSel = 0;
        compScroll = 0;
        compStart = s;
    }

    private static final Pattern DEF = Pattern.compile("(?m)^\\s*def\\s+([A-Za-z_]\\w*)");
    private static final Pattern ASSIGN = Pattern.compile("(?m)^\\s*([A-Za-z_]\\w*)\\s*(?:[-+*/%]?=)(?!=)");
    private static final Pattern FOR = Pattern.compile("(?m)\\bfor\\s+([A-Za-z_][\\w, ()]*?)\\s+in\\b");
    private static final Pattern PARAMS = Pattern.compile("(?m)^\\s*def\\s+\\w+\\s*\\(([^)]*)\\)");

    private Set<String> userNames() {
        String t = text();
        Set<String> names = new LinkedHashSet<>();
        Matcher m = DEF.matcher(t);
        while (m.find()) names.add(m.group(1) + "()");
        m = ASSIGN.matcher(t);
        while (m.find()) names.add(m.group(1));
        m = FOR.matcher(t);
        while (m.find()) for (String v : m.group(1).split("[ ,()]+")) if (!v.isEmpty()) names.add(v);
        m = PARAMS.matcher(t);
        while (m.find()) for (String v : m.group(1).split(",")) {
            String name = v.split("=")[0].trim();
            if (!name.isEmpty()) names.add(name);
        }
        return names;
    }

    private void acceptCompletion() {
        if (comp.isEmpty()) return;
        Item it = comp.get(compSel);
        begin("complete");
        String line = lines.get(row);
        lines.set(row, line.substring(0, compStart) + it.name() + line.substring(col));
        col = compStart + it.name().length();
        boolean addParens = it.call() && !(col < lines.get(row).length() && lines.get(row).charAt(col) == '(');
        if (addParens) {
            String l = lines.get(row);
            lines.set(row, l.substring(0, col) + "()" + l.substring(col));
            col++;
        }
        changed();
        closeCompletion();
    }

    private void drawCompletion(GuiGraphicsExtractor g, Font f) {
        if (comp.isEmpty()) return;
        int rows = Math.min(8, comp.size());
        if (compSel < compScroll) compScroll = compSel;
        if (compSel >= compScroll + rows) compScroll = compSel - rows + 1;
        int w = 120;
        for (int i = 0; i < rows; i++) {
            Item it = comp.get(compScroll + i);
            w = Math.max(w, f.width(it.name()) + 14 + f.width(it.detail()) + 14);
        }
        w = Math.min(w, Math.max(160, bw - 20));
        int x = Math.min(codeX - scrollX + 4 + xOf(lines.get(row), compStart, f), bx + bw - w - 4);
        x = Math.max(x, bx + 2);
        int h = rows * 11 + 4;
        int y = by + (row + 1) * LH - scrollY + 1;
        if (y + h > by + bh) y = by + row * LH - scrollY - h - 1;
        g.fill(x, y, x + w, y + h, 0xF2181D2B);
        g.outline(x, y, w, h, Ui.EDGE_HI);
        for (int i = 0; i < rows; i++) {
            Item it = comp.get(compScroll + i);
            int ry = y + 2 + i * 11;
            if (compScroll + i == compSel) g.fill(x + 1, ry, x + w - 1, ry + 11, 0x5538BDF8);
            g.fill(x + 3, ry + 3, x + 7, ry + 8, it.color());
            g.text(f, it.name(), x + 11, ry + 1, 0xFFFFFFFF, false);
            String d = f.plainSubstrByWidth(it.detail(), w - f.width(it.name()) - 22);
            g.text(f, d, x + w - 4 - f.width(d), ry + 1, Ui.DIM, false);
        }
        if (comp.size() > rows) g.text(f, (compSel + 1) + "/" + comp.size(), x + w - 40, y + h + 1, Ui.FAINT, false);
    }

    private void drawSignatureHelp(GuiGraphicsExtractor g, Font f) {
        String line = lines.get(row);
        int depth = 0, open = -1;
        for (int i = col - 1; i >= 0; i--) {
            char c = line.charAt(i);
            if (c == ')' || c == ']' || c == '}') depth++;
            else if (c == '(' || c == '[' || c == '{') {
                if (depth == 0) { open = i; break; }
                depth--;
            }
        }
        if (open <= 0 || line.charAt(open) != '(') return;
        int e = open, b = e;
        while (b > 0 && (wordChar(line.charAt(b - 1)) || line.charAt(b - 1) == '.')) b--;
        String name = line.substring(b, e);
        String shortName = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : name;
        String sig = null, doc = null;
        int pidx = 0;
        depth = 0;
        for (int i = open + 1; i < col; i++) {
            char c = line.charAt(i);
            if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == ',' && depth == 0) pidx++;
        }
        List<String> params = null;
        ApiSpec.Api api = (name.startsWith("npc.") || !name.contains(".")) ? ApiSpec.get(shortName) : null;
        if (api != null) {
            sig = api.name;
            doc = api.doc;
            params = new ArrayList<>();
            for (ApiSpec.Param p : api.params) params.add(p.optional() ? p.name() + "=None" : p.name());
        } else if (!name.contains(".") && BUILTINS.containsKey(shortName)) {
            String full = BUILTINS.get(shortName);
            sig = shortName;
            int a = full.indexOf('('), z = full.lastIndexOf(')');
            params = new ArrayList<>();
            if (a >= 0 && z > a) for (String p : full.substring(a + 1, z).split(",")) params.add(p.trim());
        }
        if (sig == null) return;
        // layout: "name(" + params joined + ")"
        int total = f.width(sig + "(") + f.width(")");
        for (int i = 0; i < params.size(); i++) total += f.width(params.get(i)) + (i > 0 ? f.width(", ") : 0);
                int w = Math.max(total, 0) + 12;
        List<String> docLines = doc == null ? List.of() : Ui.wrap(f, doc, Math.max(180, Math.min(300, bw - 24)));
        int dw = 0;
        for (String d : docLines) dw = Math.max(dw, f.width(d));
        w = Math.max(w, dw + 12);
        int h = 14 + docLines.size() * 10;
        int x = Math.max(bx + 2, Math.min(codeX - scrollX + 4 + xOf(line, b, f), bx + bw - w - 4));
        int y = by + row * LH - scrollY - h - 3;
        if (y < by) y = by + (row + 1) * LH - scrollY + (comp.isEmpty() ? 2 : 100);
        g.fill(x, y, x + w, y + h, 0xF2161A26);
        g.outline(x, y, w, h, Ui.EDGE_HI);
        int cx = x + 6;
        g.text(f, sig + "(", cx, y + 3, C_API, false);
        cx += f.width(sig + "(");
        for (int i = 0; i < params.size(); i++) {
            if (i > 0) {
                g.text(f, ", ", cx, y + 3, Ui.DIM, false);
                cx += f.width(", ");
            }
            boolean cur = i == pidx;
            g.text(f, params.get(i), cx, y + 3, cur ? Ui.AMBER : Ui.TEXT, false);
            if (cur) g.fill(cx, y + 12, cx + f.width(params.get(i)), y + 13, Ui.AMBER);
            cx += f.width(params.get(i));
        }
        g.text(f, ")", cx, y + 3, C_API, false);
        for (int i = 0; i < docLines.size(); i++) g.text(f, docLines.get(i), x + 6, y + 14 + i * 10, Ui.DIM, false);
    }

    // ================================================================ input

    public boolean containsPoint(double mx, double my) {
        return Ui.in(vx(mx), vy(my), bx, by, bw, bh);
    }

    public boolean mouseClicked(double mx, double my, boolean shift, int clicks, Font f) {
        if (!containsPoint(mx, my)) return false;
        mx = vx(mx);
        my = vy(my);
        closeCompletion();
        // scrollbar
        int totalH = lines.size() * LH;
        if (mx >= bx + bw - 7 && totalH + LH * 2 > codeH) {
            draggingBar = true;
            int th = Math.max(16, (int) ((long) codeH * codeH / (totalH + LH * 2)));
            int ty = by + (int) ((long) scrollY * (codeH - th) / Math.max(1, totalH + LH * 2 - codeH));
            barGrab = (my >= ty && my < ty + th) ? (int) (my - ty) : th / 2;
            dragBar(my);
            return true;
        }
        if (my >= by + bh - 8 && hMax > codeW) {
            draggingHBar = true;
            int th = Math.max(16, codeW * codeW / hMax);
            int tx = codeX + (int) ((long) scrollX * (codeW - th) / Math.max(1, hMax - codeW));
            hGrab = (mx >= tx && mx < tx + th) ? (int) (mx - tx) : th / 2;
            dragHBar(mx);
            return true;
        }
        int r = Math.max(0, Math.min(lines.size() - 1, (int) Math.floor((my - by + scrollY) / LH)));
        int c = mx < codeX ? 0 : colAt(lines.get(r), (int) (mx - codeX + scrollX - 4), f);
        if (clicks >= 2 && mx >= codeX) {
            String l = lines.get(r);
            int s = c, e = c;
            while (s > 0 && wordChar(l.charAt(s - 1))) s--;
            while (e < l.length() && wordChar(l.charAt(e))) e++;
            arow = r; acol = s; row = r; col = e;
            if (clicks >= 3) { acol = 0; col = l.length(); }
        } else {
            row = r;
            col = c;
            if (!shift) { arow = r; acol = c; }
            draggingSel = true;
        }
        blinkBase = System.currentTimeMillis();
        return true;
    }

    private void dragHBar(double mx) {
        int th = Math.max(16, codeW * codeW / Math.max(1, hMax));
        double frac = (mx - codeX - hGrab) / Math.max(1, codeW - th);
        scrollX = (int) (Math.max(0, Math.min(1, frac)) * Math.max(0, hMax - codeW));
    }

    private void dragBar(double my) {
        int totalH = lines.size() * LH;
        int th = Math.max(16, (int) ((long) codeH * codeH / (totalH + LH * 2)));
        double frac = (my - by - barGrab) / Math.max(1, codeH - th);
        scrollY = (int) (Math.max(0, Math.min(1, frac)) * (totalH + LH * 2 - codeH));
    }

    public boolean mouseDragged(double mx, double my, Font f) {
        mx = vx(mx);
        my = vy(my);
        if (draggingBar) {
            dragBar(my);
            return true;
        }
        if (draggingHBar) {
            dragHBar(mx);
            return true;
        }
        if (!draggingSel) return false;
        if (my < by) scrollY = Math.max(0, scrollY - 4);
        if (my > by + codeH) scrollY += 4;
        int r = Math.max(0, Math.min(lines.size() - 1, (int) Math.floor((my - by + scrollY) / LH)));
        row = r;
        col = colAt(lines.get(r), (int) (mx - codeX + scrollX - 4), f);
        return true;
    }

    public void mouseReleased() {
        draggingSel = false;
        draggingBar = false;
        draggingHBar = false;
    }

    /** Content follows the drag: dragging down/right reveals content above/left. */
    public void scrollBy(int dx, int dy) {
        scrollX = Math.max(0, scrollX - Math.round(dx / scale));
        scrollY = Math.max(0, scrollY - Math.round(dy / scale));
    }

    public boolean mouseScrolled(double mx, double my, double v, boolean shift) {
        if (!containsPoint(mx, my)) return false;
        if (InputConstants.isKeyDown(InputConstants.KEY_LCONTROL) || InputConstants.isKeyDown(InputConstants.KEY_RCONTROL)) {
            scale = Math.max(0.6f, Math.min(2.5f, Math.round((scale + (float) Math.signum(v) * 0.1f) * 10f) / 10f));
            return true;
        }
        if (shift) scrollX = Math.max(0, scrollX - (int) (v * 30));
        else scrollY = Math.max(0, scrollY - (int) (v * LH * 3));
        return true;
    }

    private void moveTo(int r, int c, boolean extend) {
        row = Math.max(0, Math.min(lines.size() - 1, r));
        col = Math.max(0, Math.min(lines.get(row).length(), c));
        if (!extend) { arow = row; acol = col; }
        closeCompletion();
        reveal();
        blinkBase = System.currentTimeMillis();
    }

    private int wordLeft(int r, int c) {
        String l = lines.get(r);
        int i = c;
        while (i > 0 && !wordChar(l.charAt(i - 1))) i--;
        while (i > 0 && wordChar(l.charAt(i - 1))) i--;
        return i;
    }

    private int wordRight(int r, int c) {
        String l = lines.get(r);
        int i = c;
        while (i < l.length() && !wordChar(l.charAt(i))) i++;
        while (i < l.length() && wordChar(l.charAt(i))) i++;
        return i;
    }

    public boolean keyPressed(KeyEvent e, Minecraft mc) {
        int key = e.key();
        boolean ctrl = e.hasControlDown(), shift = e.hasShiftDown(), alt = e.hasAltDown();
        boolean compOpen = !comp.isEmpty();

        if (key == InputConstants.KEY_ESCAPE) {
            if (compOpen) { closeCompletion(); return true; }
            return false;
        }
        if (compOpen) {
            if (key == InputConstants.KEY_DOWN) { compSel = (compSel + 1) % comp.size(); return true; }
            if (key == InputConstants.KEY_UP) { compSel = (compSel + comp.size() - 1) % comp.size(); return true; }
            if (key == InputConstants.KEY_TAB || (key == InputConstants.KEY_RETURN && !ctrl) || key == InputConstants.KEY_NUMPADENTER) {
                acceptCompletion();
                return true;
            }
        }
        if (ctrl) {
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) { commands.accept("run"); return true; }
            if (key == InputConstants.KEY_S) { commands.accept("save"); return true; }
            if (key == InputConstants.KEY_SPACE) { updateCompletion(true); return true; }
            if (key == InputConstants.KEY_A) { arow = 0; acol = 0; row = lines.size() - 1; col = lines.get(row).length(); closeCompletion(); return true; }
            if (key == InputConstants.KEY_C) { if (hasSel()) mc.keyboardHandler.setClipboard(selectedText()); return true; }
            if (key == InputConstants.KEY_X) {
                if (hasSel()) { mc.keyboardHandler.setClipboard(selectedText()); begin("cut"); deleteSelection(); changed(); }
                return true;
            }
            if (key == InputConstants.KEY_V) { String clip = mc.keyboardHandler.getClipboard(); if (clip != null && !clip.isEmpty()) insert(clip, "paste"); return true; }
            if (key == InputConstants.KEY_Z && !shift) { if (!undo.isEmpty()) { redo.push(new Snap(text(), row, col)); restore(undo.pop()); } return true; }
            if (key == InputConstants.KEY_Y || (key == InputConstants.KEY_Z && shift)) { if (!redo.isEmpty()) { undo.push(new Snap(text(), row, col)); restore(redo.pop()); } return true; }
            if (key == InputConstants.KEY_SLASH) { toggleComment(); return true; }
            if (key == InputConstants.KEY_D) { duplicateLine(); return true; }
            if (key == InputConstants.KEY_LEFT) { moveTo(row, wordLeft(row, col), shift); return true; }
            if (key == InputConstants.KEY_RIGHT) { moveTo(row, wordRight(row, col), shift); return true; }
            if (key == InputConstants.KEY_HOME) { moveTo(0, 0, shift); return true; }
            if (key == InputConstants.KEY_END) { moveTo(lines.size() - 1, lines.get(lines.size() - 1).length(), shift); return true; }
            if (key == InputConstants.KEY_BACKSPACE) {
                if (hasSel()) { begin("del"); deleteSelection(); changed(); }
                else if (col > 0) { begin("del"); int s = wordLeft(row, col); String l = lines.get(row); lines.set(row, l.substring(0, s) + l.substring(col)); col = s; changed(); }
                return true;
            }
            return false;
        }
        if (alt && (key == InputConstants.KEY_UP || key == InputConstants.KEY_DOWN)) { moveLines(key == InputConstants.KEY_UP ? -1 : 1); return true; }

        switch (key) {
            case InputConstants.KEY_LEFT -> {
                if (hasSel() && !shift) { int[] s = selOrdered(); moveTo(s[0], s[1], false); }
                else if (col > 0) moveTo(row, col - 1, shift);
                else if (row > 0) moveTo(row - 1, lines.get(row - 1).length(), shift);
            }
            case InputConstants.KEY_RIGHT -> {
                if (hasSel() && !shift) { int[] s = selOrdered(); moveTo(s[2], s[3], false); }
                else if (col < lines.get(row).length()) moveTo(row, col + 1, shift);
                else if (row < lines.size() - 1) moveTo(row + 1, 0, shift);
            }
            case InputConstants.KEY_UP -> moveTo(row - 1, Math.min(col, lines.get(Math.max(0, row - 1)).length()), shift);
            case InputConstants.KEY_DOWN -> moveTo(row + 1, Math.min(col, lines.get(Math.min(lines.size() - 1, row + 1)).length()), shift);
            case InputConstants.KEY_HOME -> {
                String l = lines.get(row);
                int first = l.length() - l.stripLeading().length();
                moveTo(row, col == first ? 0 : first, shift);
            }
            case InputConstants.KEY_END -> moveTo(row, lines.get(row).length(), shift);
            case InputConstants.KEY_PAGEUP -> moveTo(row - Math.max(1, codeH / LH - 1), col, shift);
            case InputConstants.KEY_PAGEDOWN -> moveTo(row + Math.max(1, codeH / LH - 1), col, shift);
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> newline();
            case InputConstants.KEY_BACKSPACE -> backspace();
            case InputConstants.KEY_DELETE -> {
                begin("del");
                if (!deleteSelection()) {
                    String l = lines.get(row);
                    if (col < l.length()) lines.set(row, l.substring(0, col) + l.substring(col + 1));
                    else if (row < lines.size() - 1) { lines.set(row, l + lines.get(row + 1)); lines.remove(row + 1); }
                }
                changed();
            }
            case InputConstants.KEY_TAB -> {
                if (hasSel() && row != arow) indentSelection(shift ? -1 : 1);
                else if (shift) indentSelection(-1);
                else insert(" ".repeat(4 - col % 4), "tab");
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    public boolean charTyped(int cp) {
        if (cp < 32 || cp == 127) return false;
        char c = (char) cp;
        if (cp > 0xFFFF) { insert(new String(Character.toChars(cp)), "type"); return true; }
        String line = lines.get(row);
        char next = col < line.length() ? line.charAt(col) : 0;
        char prev = col > 0 ? line.charAt(col - 1) : 0;
        boolean noSel = !hasSel();
        if (noSel && (c == ')' || c == ']' || c == '}') && next == c) { col++; arow = row; acol = col; closeCompletion(); reveal(); return true; }
        if (noSel && (c == '"' || c == '\'')) {
            if (next == c) { col++; arow = row; acol = col; reveal(); return true; }
            if (!wordChar(prev) && prev != c && !inStringOrComment(row, col)) {
                insert("" + c + c, "pair");
                col--;
                arow = row; acol = col;
                return true;
            }
        }
        if (noSel && (c == '(' || c == '[' || c == '{') && (next == 0 || !wordChar(next)) && !inStringOrComment(row, col)) {
            char close = c == '(' ? ')' : c == '[' ? ']' : '}';
            insert("" + c + close, "pair");
            col--;
            arow = row; acol = col;
            return true;
        }
        insert(String.valueOf(c), "type");
        if (wordChar(c) || c == '.') updateCompletion(false);
        else closeCompletion();
        return true;
    }

    private void newline() {
        begin("enter");
        deleteSelection();
        String cur = lines.get(row), before = cur.substring(0, col), after = cur.substring(col);
        int ind = cur.length() - cur.stripLeading().length();
        ind = Math.min(ind, col);
        boolean opens = before.stripTrailing().endsWith(":");
        String indent = " ".repeat(ind + (opens ? 4 : 0));
        char last = before.isEmpty() ? 0 : before.charAt(before.length() - 1);
        int oi = "([{".indexOf(last);
        if (oi >= 0 && !after.isEmpty() && after.charAt(0) == ")]}".charAt(oi)) {
            lines.set(row, before);
            lines.add(row + 1, " ".repeat(ind + 4));
            lines.add(row + 2, " ".repeat(ind) + after);
            row++;
            col = ind + 4;
        } else {
            lines.set(row, before);
            lines.add(row + 1, indent + after);
            row++;
            col = indent.length();
        }
        changed();
        closeCompletion();
    }

    private void backspace() {
        begin("del");
        if (!deleteSelection()) {
            String l = lines.get(row);
            if (col == 0) {
                if (row > 0) {
                    int pl = lines.get(row - 1).length();
                    lines.set(row - 1, lines.get(row - 1) + l);
                    lines.remove(row);
                    row--;
                    col = pl;
                }
            } else if (l.substring(0, col).isBlank() && col % 4 == 0) {
                lines.set(row, l.substring(0, col - 4) + l.substring(col));
                col -= 4;
            } else {
                int oi = "([{\"'".indexOf(l.charAt(col - 1));
                boolean pair = oi >= 0 && col < l.length() && l.charAt(col) == ")]}\"'".charAt(oi);
                lines.set(row, l.substring(0, col - 1) + l.substring(col + (pair ? 1 : 0)));
                col--;
            }
        }
        changed();
        if (!comp.isEmpty()) updateCompletion(false);
    }

    private void indentSelection(int dir) {
        begin("indent");
        int r1 = Math.min(row, arow), r2 = Math.max(row, arow);
        if (!hasSel()) { r1 = r2 = row; }
        for (int r = r1; r <= r2; r++) {
            String l = lines.get(r);
            if (dir > 0) lines.set(r, "    " + l);
            else {
                int n = 0;
                while (n < 4 && n < l.length() && l.charAt(n) == ' ') n++;
                lines.set(r, l.substring(n));
                if (r == row) col = Math.max(0, col - n);
                if (r == arow) acol = Math.max(0, acol - n);
            }
            if (dir > 0) { if (r == row) col += 4; if (r == arow) acol += 4; }
        }
        if (!hasSel() && dir < 0) { arow = row; acol = col; }
        version++;
        lastEdit = System.currentTimeMillis();
        diagDirty = true;
        dirty = true;
        reveal();
    }

    private void toggleComment() {
        begin("comment");
        int r1 = Math.min(row, arow), r2 = Math.max(row, arow);
        boolean allCommented = true;
        for (int r = r1; r <= r2; r++) {
            String l = lines.get(r);
            if (!l.isBlank() && !l.stripLeading().startsWith("#")) allCommented = false;
        }
        int minInd = Integer.MAX_VALUE;
        for (int r = r1; r <= r2; r++) {
            String l = lines.get(r);
            if (!l.isBlank()) minInd = Math.min(minInd, l.length() - l.stripLeading().length());
        }
        if (minInd == Integer.MAX_VALUE) minInd = 0;
        for (int r = r1; r <= r2; r++) {
            String l = lines.get(r);
            if (l.isBlank()) continue;
            if (allCommented) {
                int i = l.indexOf('#');
                int len = i + 1 < l.length() && l.charAt(i + 1) == ' ' ? 2 : 1;
                lines.set(r, l.substring(0, i) + l.substring(i + len));
                if (r == row) col = Math.max(0, col - len);
                if (r == arow) acol = Math.max(0, acol - len);
            } else {
                lines.set(r, l.substring(0, minInd) + "# " + l.substring(minInd));
                if (r == row) col += 2;
                if (r == arow) acol += 2;
            }
        }
        version++;
        lastEdit = System.currentTimeMillis();
        diagDirty = true;
        dirty = true;
        reveal();
    }

    private void duplicateLine() {
        begin("dup");
        int r1 = Math.min(row, arow), r2 = Math.max(row, arow);
        List<String> copy = new ArrayList<>(lines.subList(r1, r2 + 1));
        lines.addAll(r2 + 1, copy);
        row += copy.size();
        arow += copy.size();
        version++;
        lastEdit = System.currentTimeMillis();
        diagDirty = true;
        dirty = true;
        reveal();
    }

    private void moveLines(int dir) {
        int r1 = Math.min(row, arow), r2 = Math.max(row, arow);
        if (r1 + dir < 0 || r2 + dir >= lines.size()) return;
        begin("move");
        if (dir < 0) {
            String above = lines.remove(r1 - 1);
            lines.add(r2, above);
        } else {
            String below = lines.remove(r2 + 1);
            lines.add(r1, below);
        }
        row += dir;
        arow += dir;
        version++;
        lastEdit = System.currentTimeMillis();
        diagDirty = true;
        dirty = true;
        reveal();
    }
}
