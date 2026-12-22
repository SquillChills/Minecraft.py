package dev.minecraftpy.client.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;

/** Colours and small drawing helpers shared by the Minecraft.py interface. */
public final class Ui {
    private Ui() {}

    public static final int PANEL = 0xF2131318;
    public static final int PANEL_HI = 0xF21B1B22;
    public static final int CODE_BG = 0xFF0E0E12;
    public static final int EDGE = 0xFF24242C;
    public static final int EDGE_HI = 0xFF33333E;
    public static final int ACCENT = 0xFF7C9CFF;
    public static final int GREEN = 0xFF5FD38D;
    public static final int RED = 0xFFFF7070;
    public static final int AMBER = 0xFFF5B942;
    public static final int PURPLE = 0xFFA78BFA;
    public static final int TEXT = 0xFFEDEDF2;
    public static final int DIM = 0xFF9898A8;
    public static final int FAINT = 0xFF62626F;

    public static int alpha(int argb, int a) { return (a << 24) | (argb & 0xFFFFFF); }

    public static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    public static int mix(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    /** Flat dark panel with a hairline border. */
    public static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, PANEL);
        g.outline(x, y, w, h, EDGE);
    }

    /** Rounded rectangle (radius r) drawn as horizontal spans. */
    public static void rrect(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color) {
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        for (int i = 0; i < r; i++) {
            double dy = r - i - 0.5;
            int inset = r - (int) Math.round(Math.sqrt(Math.max(0, r * r - dy * dy)));
            g.fill(x + inset, y + i, x + w - inset, y + i + 1, color);
            g.fill(x + inset, y + h - 1 - i, x + w - inset, y + h - i, color);
        }
        if (h - 2 * r > 0) g.fill(x, y + r, x + w, y + h - r, color);
    }

    /** A floating card: soft shadow, hairline border, rounded body. */
    public static void card(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        rrect(g, x - 2, y - 1, w + 4, h + 5, 10, 0x18000000);
        rrect(g, x - 1, y, w + 2, h + 3, 9, 0x22000000);
        rrect(g, x - 1, y - 1, w + 2, h + 2, 9, 0x40FFFFFF);
        rrect(g, x, y, w, h, 8, 0xF0131318);
    }

    /** Subtle inset well (code area, lists). */
    public static void well(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        rrect(g, x, y, w, h, 5, 0xFF0C0C10);
    }
    /** Filled rectangle with softly cut corners. */
    public static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
        g.fill(x + 1, y, x + w - 1, y + h, color);
        g.fill(x, y + 1, x + 1, y + h - 1, color);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    public static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h, int fill, int border) {
        g.fill(x, y, x + w, y + h, fill);
        g.outline(x, y, w, h, border);
    }

    /** Small pill label. Returns its width. */
    public static int chip(GuiGraphicsExtractor g, Font f, int x, int y, String text, int color) {
        int w = f.width(text) + 12;
        round(g, x, y, w, 12, alpha(color, 0x26));
        g.text(f, text, x + 6, y + 2, color, false);
        return w;
    }

    public static void bar(GuiGraphicsExtractor g, int x, int y, int w, int h, float frac, int color) {
        g.fill(x, y, x + w, y + h, 0xFF0A0C12);
        int fw = Math.round(w * Math.max(0, Math.min(1, frac)));
        if (fw > 0) g.fill(x, y, x + fw, y + h, color);
    }

    public static void tri(GuiGraphicsExtractor g, int x, int y, int h, int color) {
        for (int r = 0; r < h; r++) {
            int w = (r < h / 2 + h % 2 ? r + 1 : h - r);
            g.fill(x, y + r, x + w * 2 - 1 + 1, y + r + 1, color);
        }
    }

    public static void dotted(GuiGraphicsExtractor g, double x1, double y1, double x2, double y2, int color) {
        double dx = x2 - x1, dy = y2 - y1;
        int steps = (int) Math.max(Math.abs(dx), Math.abs(dy));
        if (steps <= 0 || steps > 4000) return;
        for (int i = 0; i <= steps; i += 3) {
            int px = (int) Math.round(x1 + dx * i / steps), py = (int) Math.round(y1 + dy * i / steps);
            g.fill(px, py, px + 2, py + 2, color);
        }
    }

    public static List<String> wrap(Font f, String text, int width) {
        List<String> out = new ArrayList<>();
        if (width < 20) {
            out.add(text);
            return out;
        }
        StringBuilder cur = new StringBuilder();
        for (String word : text.split(" ", -1)) {
            String trial = cur.length() == 0 ? word : cur + " " + word;
            if (f.width(trial) > width && cur.length() > 0) {
                out.add(cur.toString());
                cur.setLength(0);
                cur.append(word);
            } else {
                cur.setLength(0);
                cur.append(trial);
            }
            while (f.width(cur.toString()) > width && cur.length() > 1) { // very long single word
                int cut = f.plainSubstrByWidth(cur.toString(), width).length();
                if (cut <= 0) break;
                out.add(cur.substring(0, cut));
                cur.delete(0, cut);
            }
        }
        out.add(cur.toString());
        return out;
    }

    /** Text trimmed to a pixel width with a trailing ellipsis. */
    public static String fit(Font font, String text, int w) {
        if (font.width(text) <= w) return text;
        return font.plainSubstrByWidth(text, Math.max(0, w - font.width("..."))) + "...";
    }
}
