package dev.minecraftpy.lang;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Turns source text into tokens, with Python-style INDENT/DEDENT handling. */
public final class Lexer {
    public enum T { NAME, NUMBER, STRING, FSTRING, OP, NEWLINE, INDENT, DEDENT, EOF }

    public record Tok(T type, String text, Object value, int line) {
        boolean is(T t, String s) {
            return type == t && text.equals(s);
        }
    }

    /** One {expr:spec} piece of an f-string. */
    public record FPart(String src, String spec, int line) {}

    private static final String[] OPS3 = {"**=", "//="};
    private static final String[] OPS2 = {"==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%=", "**", "//", "->"};

    private Lexer() {}

    public static List<Tok> lex(String src) {
        List<Tok> out = new ArrayList<>();
        Deque<Integer> indents = new ArrayDeque<>();
        indents.push(0);
        int n = src.length(), i = 0, line = 1, depth = 0;
        boolean lineStart = true;
        while (i < n) {
            if (lineStart && depth == 0) {
                int col = 0, j = i;
                while (j < n && (src.charAt(j) == ' ' || src.charAt(j) == '\t')) {
                    col += src.charAt(j) == '\t' ? 4 : 1;
                    j++;
                }
                if (j >= n) {
                    i = j;
                    break;
                }
                char c = src.charAt(j);
                if (c == '\r') {
                    i = j + 1;
                    continue;
                }
                if (c == '\n') {
                    i = j + 1;
                    line++;
                    continue;
                }
                if (c == '#') {
                    while (j < n && src.charAt(j) != '\n') j++;
                    i = j;
                    continue;
                }
                if (col > indents.peek()) {
                    indents.push(col);
                    out.add(new Tok(T.INDENT, "", null, line));
                } else {
                    while (col < indents.peek()) {
                        indents.pop();
                        out.add(new Tok(T.DEDENT, "", null, line));
                    }
                    if (col != indents.peek()) throw new PyError("IndentationError", "unindent does not match any outer indentation level", line);
                }
                i = j;
                lineStart = false;
            }
            char c = src.charAt(i);
            if (c == '\r' || c == ' ' || c == '\t') {
                i++;
            } else if (c == '\n') {
                if (depth == 0) {
                    out.add(new Tok(T.NEWLINE, "", null, line));
                    lineStart = true;
                }
                line++;
                i++;
            } else if (c == '#') {
                while (i < n && src.charAt(i) != '\n') i++;
            } else if (c == '\\' && i + 1 < n && (src.charAt(i + 1) == '\n' || src.charAt(i + 1) == '\r')) {
                i += src.charAt(i + 1) == '\r' && i + 2 < n && src.charAt(i + 2) == '\n' ? 3 : 2;
                line++;
            } else if (Character.isDigit(c) || (c == '.' && i + 1 < n && Character.isDigit(src.charAt(i + 1)))) {
                int j = i;
                boolean isFloat = false;
                while (j < n && (Character.isDigit(src.charAt(j)) || src.charAt(j) == '_')) j++;
                if (j < n && src.charAt(j) == '.' && !(j + 1 < n && Character.isLetter(src.charAt(j + 1)))) {
                    isFloat = true;
                    j++;
                    while (j < n && Character.isDigit(src.charAt(j))) j++;
                }
                if (j < n && (src.charAt(j) == 'e' || src.charAt(j) == 'E')) {
                    int k = j + 1;
                    if (k < n && (src.charAt(k) == '+' || src.charAt(k) == '-')) k++;
                    if (k < n && Character.isDigit(src.charAt(k))) {
                        isFloat = true;
                        while (k < n && Character.isDigit(src.charAt(k))) k++;
                        j = k;
                    }
                }
                String text = src.substring(i, j).replace("_", "");
                try {
                    Object v = isFloat ? (Object) Double.parseDouble(text) : (Object) Long.parseLong(text);
                    out.add(new Tok(T.NUMBER, text, v, line));
                } catch (NumberFormatException e) {
                    throw new PyError("SyntaxError", "invalid number '" + text + "'", line);
                }
                i = j;
            } else if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(src.charAt(j)) || src.charAt(j) == '_')) j++;
                String word = src.substring(i, j);
                if ((word.equals("f") || word.equals("F")) && j < n && (src.charAt(j) == '"' || src.charAt(j) == '\'')) {
                    int[] pos = {j, line};
                    out.add(readString(src, pos, true));
                    i = pos[0];
                    line = pos[1];
                } else {
                    out.add(new Tok(T.NAME, word, null, line));
                    i = j;
                }
            } else if (c == '"' || c == '\'') {
                int[] pos = {i, line};
                out.add(readString(src, pos, false));
                i = pos[0];
                line = pos[1];
            } else {
                String op = null;
                for (String o : OPS3) if (src.startsWith(o, i)) op = o;
                if (op == null) for (String o : OPS2) if (src.startsWith(o, i)) op = o;
                if (op == null && "+-*/%<>=()[]{},:.".indexOf(c) >= 0) op = String.valueOf(c);
                if (op == null) throw new PyError("SyntaxError", "unexpected character '" + c + "'", line);
                if (op.equals("(") || op.equals("[") || op.equals("{")) depth++;
                if (op.equals(")") || op.equals("]") || op.equals("}")) depth = Math.max(0, depth - 1);
                out.add(new Tok(T.OP, op, null, line));
                i += op.length();
            }
        }
        if (out.isEmpty() || out.get(out.size() - 1).type() != T.NEWLINE) out.add(new Tok(T.NEWLINE, "", null, line));
        while (indents.peek() > 0) {
            indents.pop();
            out.add(new Tok(T.DEDENT, "", null, line));
        }
        out.add(new Tok(T.EOF, "", null, line));
        return out;
    }

    /** Reads a string starting at pos[0] (on the opening quote). Updates pos[0] (index) and pos[1] (line). */
    private static Tok readString(String src, int[] pos, boolean fstring) {
        int i = pos[0], line = pos[1], n = src.length();
        int startLine = line;
        char q = src.charAt(i);
        boolean triple = src.startsWith("" + q + q + q, i);
        i += triple ? 3 : 1;
        StringBuilder sb = new StringBuilder();
        List<Object> parts = new ArrayList<>();
        while (true) {
            if (i >= n) throw new PyError("SyntaxError", "unterminated string", startLine);
            char c = src.charAt(i);
            if (triple ? src.startsWith("" + q + q + q, i) : c == q) {
                i += triple ? 3 : 1;
                break;
            }
            if (c == '\n') {
                if (!triple) throw new PyError("SyntaxError", "unterminated string", startLine);
                line++;
            }
            if (c == '\\' && i + 1 < n) {
                char e = src.charAt(i + 1);
                i += 2;
                switch (e) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case '0' -> sb.append('\0');
                    case '\\' -> sb.append('\\');
                    case '\'' -> sb.append('\'');
                    case '"' -> sb.append('"');
                    case '\n' -> line++;
                    default -> sb.append('\\').append(e);
                }
                continue;
            }
            if (fstring && c == '{') {
                if (i + 1 < n && src.charAt(i + 1) == '{') {
                    sb.append('{');
                    i += 2;
                    continue;
                }
                int j = i + 1, d = 1;
                char inStr = 0;
                int colon = -1;
                while (j < n && d > 0) {
                    char x = src.charAt(j);
                    if (inStr != 0) {
                        if (x == inStr) inStr = 0;
                    } else if (x == '"' || x == '\'') inStr = x;
                    else if (x == '{' || x == '[' || x == '(') d++;
                    else if (x == '}' || x == ']' || x == ')') d--;
                    else if (x == ':' && d == 1 && colon < 0) colon = j;
                    if (d > 0) j++;
                }
                if (j >= n) throw new PyError("SyntaxError", "f-string: expecting '}'", line);
                if (sb.length() > 0) {
                    parts.add(sb.toString());
                    sb.setLength(0);
                }
                String expr = colon >= 0 ? src.substring(i + 1, colon) : src.substring(i + 1, j);
                String spec = colon >= 0 ? src.substring(colon + 1, j) : "";
                parts.add(new FPart(expr.trim(), spec, line));
                i = j + 1;
                continue;
            }
            if (fstring && c == '}' && i + 1 < n && src.charAt(i + 1) == '}') {
                sb.append('}');
                i += 2;
                continue;
            }
            sb.append(c);
            i++;
        }
        pos[0] = i;
        pos[1] = line;
        if (fstring) {
            if (sb.length() > 0) parts.add(sb.toString());
            return new Tok(T.FSTRING, "f-string", parts, startLine);
        }
        return new Tok(T.STRING, sb.toString(), sb.toString(), startLine);
    }
}
