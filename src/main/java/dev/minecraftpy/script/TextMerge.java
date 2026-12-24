package dev.minecraftpy.script;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Line-based three-way merge used for live co-editing. {@code merge(base, theirs, ours)} keeps both sides' changes when they
 * touch different lines; where they touch the same lines, {@code ours} wins. Pure text, no game dependencies, so the server and
 * every client run the same code.
 */
public final class TextMerge {
    private TextMerge() {}

    /** A changed range of the base: lines [start, end) are replaced by {@code lines}. */
    private record Hunk(int start, int end, List<String> lines) {}

    public static String merge(String base, String theirs, String ours) {
        if (ours.equals(theirs)) return ours;
        if (base.equals(theirs)) return ours;
        if (base.equals(ours)) return theirs;
        List<String> b = lines(base);
        List<Hunk> th = diff(b, lines(theirs)), ou = diff(b, lines(ours));
        List<Hunk> keep = new ArrayList<>(ou);
        for (Hunk t : th) {
            boolean clash = false;
            for (Hunk o : ou) if (overlap(t, o)) { clash = true; break; }
            if (!clash) keep.add(t);
        }
        keep.sort(Comparator.comparingInt(Hunk::start).thenComparingInt(Hunk::end));
        List<String> out = new ArrayList<>();
        int pos = 0;
        for (Hunk h : keep) {
            if (h.start() < pos) continue; // two kept hunks of the same side never overlap; this guards against equal inserts
            for (int i = pos; i < h.start(); i++) out.add(b.get(i));
            out.addAll(h.lines());
            pos = h.end();
        }
        for (int i = pos; i < b.size(); i++) out.add(b.get(i));
        return String.join("\n", out);
    }

    private static boolean overlap(Hunk a, Hunk b) {
        if (Math.max(a.start(), b.start()) < Math.min(a.end(), b.end())) return true;
        if (a.start() == a.end() && b.start() <= a.start() && a.start() <= b.end()) return true;
        return b.start() == b.end() && a.start() <= b.start() && b.start() <= a.end();
    }

    private static List<String> lines(String s) {
        List<String> l = new ArrayList<>();
        for (String x : s.replace("\r", "").split("\n", -1)) l.add(x);
        return l;
    }

    /** Hunks that turn {@code a} into {@code b}. */
    private static List<Hunk> diff(List<String> a, List<String> b) {
        int n = a.size(), m = b.size();
        int pre = 0;
        while (pre < n && pre < m && a.get(pre).equals(b.get(pre))) pre++;
        int suf = 0;
        while (suf < n - pre && suf < m - pre && a.get(n - 1 - suf).equals(b.get(m - 1 - suf))) suf++;
        int an = n - pre - suf, bn = m - pre - suf;
        List<Hunk> out = new ArrayList<>();
        if (an == 0 && bn == 0) return out;
        if ((long) an * bn > 2_000_000L) { // huge change: one hunk for the whole middle
            out.add(new Hunk(pre, pre + an, new ArrayList<>(b.subList(pre, pre + bn))));
            return out;
        }
        int[][] lcs = new int[an + 1][bn + 1];
        for (int i = an - 1; i >= 0; i--)
            for (int j = bn - 1; j >= 0; j--)
                lcs[i][j] = a.get(pre + i).equals(b.get(pre + j)) ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
        int i = 0, j = 0;
        int hs = -1, hjs = -1;
        while (i < an || j < bn) {
            if (i < an && j < bn && a.get(pre + i).equals(b.get(pre + j))) {
                if (hs >= 0) { out.add(new Hunk(pre + hs, pre + i, new ArrayList<>(b.subList(pre + hjs, pre + j)))); hs = -1; }
                i++;
                j++;
            } else {
                if (hs < 0) { hs = i; hjs = j; }
                if (j < bn && (i >= an || lcs[i][j + 1] >= lcs[i + 1][j])) j++;
                else i++;
            }
        }
        if (hs >= 0) out.add(new Hunk(pre + hs, pre + an, new ArrayList<>(b.subList(pre + hjs, pre + bn))));
        return out;
    }

    /** Where a cursor at {@code offset} of {@code old} ends up in {@code neu}. */
    public static int shiftOffset(String old, String neu, int offset) {
        int pre = 0;
        while (pre < old.length() && pre < neu.length() && old.charAt(pre) == neu.charAt(pre)) pre++;
        int suf = 0;
        while (suf < old.length() - pre && suf < neu.length() - pre && old.charAt(old.length() - 1 - suf) == neu.charAt(neu.length() - 1 - suf)) suf++;
        if (offset <= pre) return offset;
        if (offset >= old.length() - suf) return Math.min(neu.length(), offset + neu.length() - old.length());
        return Math.min(neu.length() - suf, pre);
    }
}
