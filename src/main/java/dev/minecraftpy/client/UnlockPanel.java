package dev.minecraftpy.client;

import com.google.gson.JsonObject;
import dev.minecraftpy.UnlockTree;
import dev.minecraftpy.UnlockTree.Node;
import dev.minecraftpy.client.ClientData.Goal;
import dev.minecraftpy.client.ui.Ui;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Unlock Tree window: buy commands, workers and land with credits, see which advancements pay credits, and claim
 * chunks on a small territory map. Drawn on top of the admin screen; while open it swallows all input.
 */
final class UnlockPanel {
    boolean open;

    private static final int NW = 128, NH = 34, GX = 30, GY = 10, HEAD = 30, FOOT = 22;
    private int SIDE = 248;
    private static final int COIN = 0xFFF5B942;

    private int tab; // 0 goals, 1 land
    private int px, py, pw, ph, treeX, treeY, treeW, treeH, sideX;
    private double scrollX, scrollY;
    private int goalScroll;
    private boolean dragTree;
    private double dragX, dragY;
    private boolean dragMoved;
    private Node hoverNode;
    private String hoverTip;
    private String lastMsg;

    private final List<int[]> nodeHits = new ArrayList<>(); // x,y,w,h,index
    private final List<Runnable> actions = new ArrayList<>();
    private final List<int[]> actionBoxes = new ArrayList<>();

    private static final Map<String, String> CATS = new LinkedHashMap<>();
    static {
        CATS.put("wood", "Woodwork");
        CATS.put("stone", "Stonework");
        CATS.put("ore", "Ores and metal");
        CATS.put("farm", "Farming");
        CATS.put("hunt", "Hunting");
        CATS.put("story", "Story");
        CATS.put("husbandry", "Husbandry");
        CATS.put("adventure", "Adventure");
    }

    void toggle() {
        open = !open;
        if (open) {
            tab = ClientData.restricted() ? 0 : 1;
            requestProgress();
        }
    }

    static void requestProgress() {
        JsonObject o = new JsonObject();
        o.addProperty("t", "progress");
        AdminState.send(o);
    }

    /** Is something in the tree buyable right now? (drives the pulse on the top button) */
    static boolean canBuyAnything() {
        if (!ClientData.restricted()) return false;
        for (Node n : UnlockTree.NODES) if (state(n) == 1) return true;
        return ClientData.prog.permits > 0 && !ClientData.prog.claimable.isEmpty();
    }

    /** 0 = unlocked, 1 = buyable, 2 = needs more credits, 3 = locked behind another unlock. */
    private static int state(Node n) {
        if (ClientData.nodeUnlocked(n.id())) return 0;
        for (String r : n.requires()) if (!ClientData.nodeUnlocked(r)) return 3;
        return ClientData.prog.credits >= n.cost() ? 1 : 2;
    }

    // ------------------------------------------------------------------ layout

    private void layout(int sw, int sh) {
        pw = Math.min(sw - 24, 900);
        ph = Math.min(sh - 24, 470);
        px = (sw - pw) / 2;
        py = (sh - ph) / 2;
        SIDE = Math.max(190, Math.min(248, pw * 2 / 5));
        sideX = px + pw - SIDE;
        treeX = px + 8;
        treeY = py + HEAD + 4;
        treeW = sideX - treeX - 8;
        treeH = ph - HEAD - FOOT - 8;
    }

    private int contentW() { return (UnlockTree.maxTier() + 1) * (NW + GX) - GX + 20; }

    private int contentH() { return (UnlockTree.maxRow() + 1) * (NH + GY) - GY + 20; }

    private void clampScroll() {
        scrollX = Math.max(0, Math.min(scrollX, Math.max(0, contentW() - treeW)));
        scrollY = Math.max(0, Math.min(scrollY, Math.max(0, contentH() - treeH)));
    }

    // ------------------------------------------------------------------ drawing

    void render(GuiGraphicsExtractor g, Font font, int mx, int my, int sw, int sh) {
        if (!open) return;
        if (SelfTest.hideMouse) { mx = -1; my = -1; }
        layout(sw, sh);
        clampScroll();
        nodeHits.clear();
        actions.clear();
        actionBoxes.clear();
        hoverNode = null;
        hoverTip = null;
        g.fill(0, 0, sw, sh, 0xA0000000);
        Ui.rrect(g, px, py, pw, ph, 8, 0xFF131318);
        Ui.card(g, px, py, pw, ph);

        // header
        boolean restricted = ClientData.restricted();
        g.text(font, restricted ? "Unlock Tree" : "Territory", px + 14, py + 11, 0xFFFFFFFF, false);
        String mode = restricted ? "Progression" : "Sandbox";
        int chipW = Ui.chip(g, font, px + 14 + font.width(restricted ? "Unlock Tree" : "Territory") + 10, py + 9, mode, restricted ? Ui.ACCENT : Ui.GREEN);
        // "Advancements" button: opens the vanilla advancements screen, where the credits come from
        String advTxt = "Advancements";
        int abW = font.width(advTxt) + 16, abX = px + 14 + font.width(restricted ? "Unlock Tree" : "Territory") + 10 + chipW + 10;
        boolean ah = Ui.in(mx, my, abX, py + 6, abW, 16);
        Ui.rrect(g, abX, py + 6, abW, 16, 8, ah ? Ui.alpha(Ui.ACCENT, 0x55) : Ui.alpha(Ui.ACCENT, 0x2A));
        g.text(font, advTxt, abX + 8, py + 10, ah ? 0xFFFFFFFF : Ui.ACCENT, false);
        actionBoxes.add(new int[]{abX, py + 6, abW, 16});
        actions.add(UnlockPanel::openAdvancements);
        boolean xh = Ui.in(mx, my, px + pw - 22, py + 7, 14, 14);
        g.text(font, "x", px + pw - 18, py + 11, xh ? Ui.RED : Ui.FAINT, false);
        actionBoxes.add(new int[]{px + pw - 22, py + 7, 14, 14});
        actions.add(() -> open = false);
        if (restricted) {
            String cr = ClientData.prog.credits + (ClientData.prog.credits == 1 ? " credit" : " credits");
            int cw = font.width(cr) + 24;
            int cx = px + pw - 34 - cw;
            Ui.rrect(g, cx, py + 6, cw, 16, 8, Ui.alpha(COIN, 0x2A));
            Ui.rrect(g, cx + 6, py + 10, 8, 8, 4, COIN);
            g.text(font, cr, cx + 18, py + 10, COIN, false);
            String wl = "Workers " + ClientData.npcs.size() + "/" + ClientData.prog.workerLimit;
            g.text(font, wl, cx - 12 - font.width(wl), py + 11, Ui.DIM, false);
        }
        g.fill(px + 1, py + HEAD, px + pw - 1, py + HEAD + 1, Ui.EDGE);

        drawTree(g, font, mx, my);
        drawSide(g, font, mx, my);
        drawFooter(g, font);
        drawNodeTip(g, font, mx, my, sw, sh);
        if (hoverTip != null) g.setTooltipForNextFrame(font, Component.literal(hoverTip), mx, my);
    }

    private void drawTree(GuiGraphicsExtractor g, Font font, int mx, int my) {
        g.fill(treeX, treeY, treeX + treeW, treeY + treeH, 0xFF0E0E12);
        g.enableScissor(treeX, treeY, treeX + treeW, treeY + treeH);
        int ox = treeX + 10 - (int) scrollX, oy = treeY + 10 - (int) scrollY;
        // tier captions
        String[] tierNames = {"Start", "Basics", "Tools", "Workshop", "Automation", "Control", "Expansion"};
        for (int t = 0; t <= UnlockTree.maxTier(); t++) {
            int x = ox + t * (NW + GX);
            g.text(font, t < tierNames.length ? tierNames[t] : "Tier " + t, x + 2, treeY + 1, Ui.FAINT, false);
        }
        oy += 8;
        // connectors first
        for (Node n : UnlockTree.NODES) {
            for (String rq : n.requires()) {
                Node p = UnlockTree.get(rq);
                int x1 = ox + p.tier() * (NW + GX) + NW, y1 = oy + p.row() * (NH + GY) + NH / 2;
                int x2 = ox + n.tier() * (NW + GX), y2 = oy + n.row() * (NH + GY) + NH / 2;
                int col = ClientData.nodeUnlocked(rq) ? (ClientData.nodeUnlocked(n.id()) ? Ui.alpha(Ui.GREEN, 0xA0) : Ui.alpha(Ui.ACCENT, 0xA0)) : 0xFF2A2A34;
                int mid = x1 + (x2 - x1) / 2;
                g.fill(x1, y1, mid + 1, y1 + 1, col);
                g.fill(mid, Math.min(y1, y2), mid + 1, Math.max(y1, y2) + 1, col);
                g.fill(mid, y2, x2, y2 + 1, col);
            }
        }
        for (int i = 0; i < UnlockTree.NODES.size(); i++) {
            Node n = UnlockTree.NODES.get(i);
            int x = ox + n.tier() * (NW + GX), y = oy + n.row() * (NH + GY);
            if (x + NW < treeX || x > treeX + treeW || y + NH < treeY || y > treeY + treeH) continue;
            int st = state(n);
            boolean inView = my >= treeY && my < treeY + treeH && mx >= treeX && mx < treeX + treeW;
            boolean hover = inView && Ui.in(mx, my, x, y, NW, NH);
            if (hover) hoverNode = n;
            int edge = switch (st) { case 0 -> Ui.alpha(Ui.GREEN, 0xC0); case 1 -> Ui.ACCENT; case 2 -> Ui.alpha(COIN, 0x80); default -> 0xFF2A2A34; };
            int fill = switch (st) { case 0 -> 0xFF15221B; case 1 -> hover ? 0xFF22263A : 0xFF1A1D2E; case 2 -> 0xFF1C1A14; default -> 0xFF15151A; };
            Ui.rrect(g, x - 1, y - 1, NW + 2, NH + 2, 6, edge);
            Ui.rrect(g, x, y, NW, NH, 5, fill);
            ItemStack icon = iconOf(n.icon());
            if (st == 3) { // dimmed icon for locked nodes
                g.item(icon, x + 6, y + 9);
                g.fill(x + 6, y + 9, x + 22, y + 25, 0x90151519);
            } else g.item(icon, x + 6, y + 9);
            int tc = st == 3 ? Ui.FAINT : Ui.TEXT;
            g.text(font, Ui.fit(font, n.name(), NW - 34 - (st == 0 ? 0 : 0)), x + 28, y + 7, tc, false);
            String sub = st == 0 ? "Unlocked" : summary(n);
            g.text(font, Ui.fit(font, sub, NW - 52), x + 28, y + 19, st == 0 ? Ui.alpha(Ui.GREEN, 0xE0) : Ui.FAINT, false);
            if (st != 0) {
                String c = String.valueOf(n.cost());
                int cw = font.width(c) + 14;
                Ui.rrect(g, x + NW - cw - 4, y + 4, cw, 12, 6, st == 1 ? Ui.alpha(COIN, 0x40) : 0xFF1A1A20);
                Ui.rrect(g, x + NW - cw - 4 + 3, y + 7, 6, 6, 3, st == 2 || st == 1 ? COIN : Ui.FAINT);
                g.text(font, c, x + NW - cw - 4 + 11, y + 6, st == 3 ? Ui.FAINT : COIN, false);
            }
            nodeHits.add(new int[]{x, y, NW, NH, i});
        }
        g.disableScissor();
    }

    private static String summary(Node n) {
        if (n.workers() > 0) return "Workers: " + n.workers();
        if (n.chunks() > 0) return "+" + n.chunks() + (n.chunks() == 1 ? " chunk permit" : " chunk permits");
        if (!n.apis().isEmpty()) return String.join(", ", n.apis());
        return "";
    }

    private static ItemStack iconOf(String id) {
        Identifier ident = Identifier.tryParse(id);
        return ident == null ? new ItemStack(Items.BARRIER) : new ItemStack(BuiltInRegistries.ITEM.getValue(ident));
    }

    private void drawSide(GuiGraphicsExtractor g, Font font, int mx, int my) {
        int x = sideX, y = py + HEAD + 4, w = SIDE - 8, h = ph - HEAD - FOOT - 8;
        g.fill(x, y, x + w, y + h, 0xFF0E0E12);
        boolean restricted = ClientData.restricted();
        // tabs
        int tw = (w - 8) / 2;
        String[] names = {"Goals", "Land"};
        for (int i = 0; i < 2; i++) {
            if (!restricted && i == 0) continue;
            int tx = x + 4 + i * (tw + 0), ty = y + 4;
            int bw = restricted ? tw : w - 8;
            if (!restricted) tx = x + 4;
            boolean sel = tab == i;
            boolean hv = Ui.in(mx, my, tx, ty, bw, 16);
            Ui.rrect(g, tx, ty, bw - 2, 16, 4, sel ? Ui.alpha(Ui.ACCENT, 0x40) : hv ? 0xFF22222A : 0xFF18181F);
            g.text(font, names[i], tx + (bw - 2 - font.width(names[i])) / 2, ty + 4, sel ? Ui.TEXT : Ui.DIM, false);
            final int ti = i;
            actionBoxes.add(new int[]{tx, ty, bw - 2, 16});
            actions.add(() -> tab = ti);
        }
        if (!restricted) tab = 1;
        int cy = y + 26;
        if (tab == 0) drawGoals(g, font, mx, my, x, cy, w, h - 26);
        else drawLand(g, font, mx, my, x, cy, w, h - 26);
    }

    private static String catOf(String id) {
        String path = id.substring(id.indexOf(':') + 1);
        String first = path.contains("/") ? path.substring(0, path.indexOf('/')) : path;
        return CATS.getOrDefault(first, first);
    }

    private void drawGoals(GuiGraphicsExtractor g, Font font, int mx, int my, int x, int y, int w, int h) {
        List<Goal> goals = ClientData.prog.goals;
        int done = 0;
        for (Goal gl : goals) if (gl.done()) done++;
        g.text(font, "Earn credits with advancements", x + 8, y + 2, Ui.TEXT, false);
        g.text(font, done + " / " + goals.size() + " done", x + w - 8 - font.width(done + " / " + goals.size() + " done"), y + 2, Ui.DIM, false);
        List<String> help = Ui.wrap(font, "Your workers progress you: mine it, craft it, smelt it. Each new item or deed completes an advancement.", w - 16);
        int hy = y + 15;
        for (String l : help) { g.text(font, l, x + 8, hy, Ui.FAINT, false); hy += 9; }
        int listY = hy + 4;
        int listH = y + h - listY;
        // build rows: category headers + goals (todo first)
        Map<String, List<Goal>> byCat = new LinkedHashMap<>();
        for (Goal gl : goals) byCat.computeIfAbsent(catOf(gl.id()), k -> new ArrayList<>()).add(gl);
        List<Object> rows = new ArrayList<>();
        List<String> order = new ArrayList<>(CATS.values());
        for (String k : byCat.keySet()) if (!order.contains(k)) order.add(k);
        for (String cat : order) {
            List<Goal> list = byCat.get(cat);
            if (list == null) continue;
            rows.add(cat);
            for (Goal gl : list) if (!gl.done()) rows.add(gl);
            for (Goal gl : list) if (gl.done()) rows.add(gl);
        }
        int rowH = 26, headH = 14;
        int total = 0;
        for (Object r : rows) total += r instanceof String ? headH : rowH;
        goalScroll = Math.max(0, Math.min(goalScroll, Math.max(0, total - listH)));
        g.enableScissor(x, listY, x + w, listY + listH);
        int yy = listY - goalScroll;
        for (Object r : rows) {
            if (r instanceof String cat) {
                if (yy + headH > listY && yy < listY + listH) g.text(font, cat.toUpperCase(), x + 8, yy + 4, Ui.ACCENT, false);
                yy += headH;
                continue;
            }
            Goal gl = (Goal) r;
            if (yy + rowH > listY && yy < listY + listH) {
                boolean hv = my >= listY && my < listY + listH && Ui.in(mx, my, x + 4, yy, w - 8, rowH - 2);
                Ui.rrect(g, x + 4, yy, w - 8, rowH - 2, 4, hv ? 0xFF1E1E26 : 0xFF17171D);
                ItemStack ic = iconOf(gl.icon());
                g.item(ic, x + 8, yy + 4);
                if (gl.done()) g.fill(x + 8, yy + 4, x + 24, yy + 20, 0x80131318);
                int tcol = gl.done() ? Ui.FAINT : Ui.TEXT;
                g.text(font, Ui.fit(font, gl.title(), w - 80), x + 28, yy + 4, tcol, false);
                g.text(font, Ui.fit(font, gl.desc(), w - 40), x + 28, yy + 14, Ui.FAINT, false);
                String rw = gl.done() ? "done" : "+" + gl.reward();
                int rc = gl.done() ? Ui.GREEN : COIN;
                g.text(font, rw, x + w - 10 - font.width(rw), yy + 4, rc, false);
            }
            yy += rowH;
        }
        g.disableScissor();
    }

    private void drawLand(GuiGraphicsExtractor g, Font font, int mx, int my, int x, int y, int w, int h) {
        boolean restricted = ClientData.restricted();
        ClientData.Prog p = ClientData.prog;
        g.text(font, "Claim land", x + 8, y + 2, Ui.TEXT, false);
        String permits = restricted ? p.permits + (p.permits == 1 ? " permit" : " permits") : "free";
        g.text(font, permits, x + w - 8 - font.width(permits), y + 2, restricted && p.permits == 0 ? Ui.AMBER : Ui.GREEN, false);
        String txt = restricted ? (p.permits > 0 ? "Click a green chunk to unlock it. Each chunk has its own biome." : "Out of permits. Buy a \"Land Claim\" in the tree to claim more chunks.")
                : "Click a green chunk to unlock it - claiming land is free in Sandbox worlds.";
        int hy = y + 15;
        for (String l : Ui.wrap(font, txt, w - 16)) { g.text(font, l, x + 8, hy, Ui.FAINT, false); hy += 9; }
        int mapY = hy + 6, mapH = y + h - mapY - 4, mapW = w - 8;
        Ui.rrect(g, x + 4, mapY, mapW, mapH, 4, 0xFF0A0A0E);
        if (!ClientData.lockActive || ClientData.chunks.isEmpty()) {
            g.text(font, "No chunk limit in this world.", x + 12, mapY + 8, Ui.DIM, false);
            return;
        }
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long l : ClientData.chunks) {
            minX = Math.min(minX, ChunkPos.getX(l)); maxX = Math.max(maxX, ChunkPos.getX(l));
            minZ = Math.min(minZ, ChunkPos.getZ(l)); maxZ = Math.max(maxZ, ChunkPos.getZ(l));
        }
        for (ClientData.Claim c : p.claimable) {
            minX = Math.min(minX, c.cx()); maxX = Math.max(maxX, c.cx());
            minZ = Math.min(minZ, c.cz()); maxZ = Math.max(maxZ, c.cz());
        }
        int cols = maxX - minX + 1, rows = maxZ - minZ + 1;
        int cell = Math.max(6, Math.min(26, Math.min((mapW - 12) / cols, (mapH - 12) / rows)));
        int gx = x + 4 + (mapW - cols * cell) / 2, gy = mapY + (mapH - rows * cell) / 2;
        g.enableScissor(x + 4, mapY, x + 4 + mapW, mapY + mapH);
        for (long l : ClientData.chunks) {
            int cx = gx + (ChunkPos.getX(l) - minX) * cell, cz = gy + (ChunkPos.getZ(l) - minZ) * cell;
            Ui.rrect(g, cx, cz, cell - 1, cell - 1, 2, Ui.alpha(Ui.ACCENT, 0xA0));
        }
        boolean canClaim = !restricted || p.permits > 0;
        for (ClientData.Claim c : p.claimable) {
            int cx = gx + (c.cx() - minX) * cell, cz = gy + (c.cz() - minZ) * cell;
            boolean hv = Ui.in(mx, my, cx, cz, cell - 1, cell - 1);
            int col = canClaim ? Ui.GREEN : Ui.FAINT;
            Ui.rrect(g, cx, cz, cell - 1, cell - 1, 2, Ui.alpha(col, hv ? 0x90 : 0x38));
            g.outline(cx, cz, cell - 1, cell - 1, Ui.alpha(col, 0xA0));
            if (hv) hoverTip = c.biome() + (canClaim ? " - click to claim" : " - needs a chunk permit");
            if (canClaim) {
                final int ccx = c.cx(), ccz = c.cz();
                actionBoxes.add(new int[]{cx, cz, cell - 1, cell - 1});
                actions.add(() -> {
                    JsonObject o = new JsonObject();
                    o.addProperty("t", "claim_chunk");
                    o.addProperty("cx", ccx);
                    o.addProperty("cz", ccz);
                    AdminState.send(o);
                });
            }
        }
        g.disableScissor();
    }

    private void drawFooter(GuiGraphicsExtractor g, Font font) {
        int fy = py + ph - FOOT + 2;
        String t;
        if (!ClientData.restricted()) t = "Sandbox: every command and worker is unlocked. Claim chunks for free on the right.";
        else if (hoverNode != null) t = "";
        else if (ClientData.prog.credits == 0) t = "No credits yet: put a worker to work. Complete advancements (Goals tab) to earn some.";
        else if (canBuyAnything()) t = "Click a glowing node to buy it.";
        else t = "Save up credits: the cheapest locked node is shown in amber.";
        if (!t.isEmpty()) g.text(font, Ui.fit(font, t, pw - 28), px + 14, fy + 4, Ui.DIM, false);
        else g.text(font, Ui.fit(font, hoverNode.name() + ": " + hoverNode.desc(), pw - 28), px + 14, fy + 4, Ui.DIM, false);
    }

    private void drawNodeTip(GuiGraphicsExtractor g, Font font, int mx, int my, int sw, int sh) {
        if (hoverNode == null || dragTree && dragMoved) return;
        Node n = hoverNode;
        int st = state(n);
        List<String> lines = new ArrayList<>();
        lines.addAll(Ui.wrap(font, n.desc(), 190));
        lines.add("");
        if (!n.apis().isEmpty()) lines.addAll(Ui.wrap(font, "Commands: " + String.join("(), ", n.apis()) + "()", 190));
        if (n.workers() > 0) lines.add("Worker limit becomes " + n.workers());
        if (n.chunks() > 0) lines.add("Grants " + n.chunks() + " chunk " + (n.chunks() == 1 ? "permit" : "permits"));
        String status;
        int sc;
        if (st == 0) { status = "Unlocked"; sc = Ui.GREEN; }
        else if (st == 1) { status = "Click to unlock for " + n.cost(); sc = Ui.ACCENT; }
        else if (st == 2) { status = "Need " + (n.cost() - ClientData.prog.credits) + " more credits"; sc = COIN; }
        else {
            StringBuilder sb = new StringBuilder("Requires: ");
            boolean first = true;
            for (String r : n.requires()) if (!ClientData.nodeUnlocked(r)) { sb.append(first ? "" : ", ").append(UnlockTree.get(r).name()); first = false; }
            status = sb.toString();
            sc = Ui.RED;
        }
        int w = 206, h = 14 + 12 + lines.size() * 10 + 18;
        int x = Math.min(mx + 12, sw - w - 6), y = Math.min(my + 12, sh - h - 6);
        Ui.rrect(g, x - 1, y - 1, w + 2, h + 2, 6, Ui.EDGE_HI);
        Ui.rrect(g, x, y, w, h, 5, 0xFF17171D);
        g.text(font, n.name(), x + 8, y + 7, Ui.TEXT, false);
        int ly = y + 21;
        for (String l : lines) { g.text(font, l, x + 8, ly, Ui.DIM, false); ly += 10; }
        g.text(font, Ui.fit(font, status, w - 16), x + 8, y + h - 14, sc, false);
    }

    private static void openAdvancements() {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.getConnection() == null) return;
        mc.gui.setScreen(new net.minecraft.client.gui.screens.advancements.AdvancementsScreen(mc.getConnection().getAdvancements(), mc.gui.screen()));
    }

    // ------------------------------------------------------------------ input

    boolean mouseClicked(double x, double y, int button) {
        if (!open) return false;
        if (button == 1) return true;
        if (!Ui.in(x, y, px, py, pw, ph)) { open = false; return true; }
        for (int i = actionBoxes.size() - 1; i >= 0; i--) {
            int[] b = actionBoxes.get(i);
            if (Ui.in(x, y, b[0], b[1], b[2], b[3])) { actions.get(i).run(); return true; }
        }
        if (Ui.in(x, y, treeX, treeY, treeW, treeH)) {
            dragTree = true;
            dragMoved = false;
            dragX = x;
            dragY = y;
        }
        return true;
    }

    boolean mouseReleased(double x, double y) {
        if (!open) return false;
        if (dragTree && !dragMoved) {
            for (int[] h : nodeHits) {
                if (Ui.in(x, y, h[0], h[1], h[2], h[3])) {
                    Node n = UnlockTree.NODES.get(h[4]);
                    if (state(n) == 1) {
                        JsonObject o = new JsonObject();
                        o.addProperty("t", "unlock");
                        o.addProperty("id", n.id());
                        AdminState.send(o);
                    }
                    break;
                }
            }
        }
        dragTree = false;
        return true;
    }

    boolean mouseDragged(double x, double y) {
        if (!open) return false;
        if (dragTree) {
            if (!dragMoved && Math.hypot(x - dragX, y - dragY) > 4) dragMoved = true;
            if (dragMoved) {
                scrollX -= x - dragX;
                scrollY -= y - dragY;
                dragX = x;
                dragY = y;
                clampScroll();
            }
        }
        return true;
    }

    boolean mouseScrolled(double x, double y, double v, boolean shift) {
        if (!open) return false;
        if (x >= sideX) goalScroll = Math.max(0, goalScroll - (int) (v * 24));
        else if (shift) scrollX -= v * 40;
        else scrollY -= v * 40;
        clampScroll();
        return true;
    }

    boolean keyPressed(int key) {
        if (!open) return false;
        if (key == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE || key == com.mojang.blaze3d.platform.InputConstants.KEY_U) open = false;
        return true;
    }

    // ------------------------------------------------------------------ always visible

    /** The "Unlock Tree" pill that opens the window, drawn at the top of the world view. Returns its hit box via the callback. */
    void drawButton(GuiGraphicsExtractor g, Font font, int x, int y, int mx, int my, java.util.function.Consumer<int[]> hit) {
        if (!ClientData.prog.mode.equals("progression") && !ClientData.prog.mode.equals("sandbox")) return;
        boolean restricted = ClientData.restricted();
        String label = restricted ? "Unlock Tree" : "Territory";
        String cr = restricted ? String.valueOf(ClientData.prog.credits) : "";
        int w = font.width(label) + 22 + (restricted ? font.width(cr) + 16 : 0), h = 20;
        int bx = x - w / 2;
        boolean hv = Ui.in(mx, my, bx, y, w, h);
        boolean pulse = canBuyAnything() && (System.currentTimeMillis() / 500) % 2 == 0;
        Ui.rrect(g, bx - 1, y - 1, w + 2, h + 2, 11, pulse ? Ui.ACCENT : Ui.EDGE_HI);
        Ui.rrect(g, bx, y, w, h, 10, hv ? 0xFF22222C : 0xFF15151C);
        g.text(font, label, bx + 11, y + 6, Ui.TEXT, false);
        if (restricted) {
            int cx = bx + 11 + font.width(label) + 8;
            Ui.rrect(g, cx, y + 6, 8, 8, 4, COIN);
            g.text(font, cr, cx + 12, y + 6, COIN, false);
        }
        hit.accept(new int[]{bx, y, w, h});
    }

    /** "+N credits" notices that rise and fade. */
    void drawToasts(GuiGraphicsExtractor g, Font font, int cx, int y) {
        long now = System.currentTimeMillis();
        while (!ClientData.EARNED.isEmpty() && now - ClientData.EARNED.peekFirst().at() > 5000) ClientData.EARNED.pollFirst();
        int i = 0;
        for (ClientData.Earned e : ClientData.EARNED) {
            long age = now - e.at();
            int a = age > 4000 ? (int) (255 * (5000 - age) / 1000) : 255;
            String s = "+" + e.amount() + (e.amount() == 1 ? " credit" : " credits") + "  " + e.title();
            int w = font.width(s) + 24, x = cx - w / 2, yy = y + i * 22;
            Ui.rrect(g, x, yy, w, 18, 9, Ui.alpha(0x15151C, Math.max(0, a * 0xF0 / 255)));
            Ui.rrect(g, x + 7, yy + 5, 8, 8, 4, Ui.alpha(COIN, a));
            g.text(font, s, x + 19, yy + 5, Ui.alpha(Ui.TEXT, a), false);
            i++;
        }
    }
}
