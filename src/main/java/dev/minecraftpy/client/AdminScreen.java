package dev.minecraftpy.client;

import com.google.gson.JsonObject;
import net.minecraft.world.item.ItemStack;
import com.mojang.blaze3d.platform.InputConstants;
import dev.minecraftpy.client.ClientData.Doc;
import dev.minecraftpy.client.ClientData.NpcInfo;
import dev.minecraftpy.client.ui.CodeEditor;
import dev.minecraftpy.client.ui.Ui;
import dev.minecraftpy.entity.NpcEntity;
import dev.minecraftpy.script.ApiSpec;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The server-admin "IDE": the isometric world in the middle, a worker roster on the left and a docked code editor,
 * console and API reference on the right.
 */
public class AdminScreen extends Screen {
    private record Hit(int id, int x1, int y1, int x2, int y2) {}
    private record Btn(int x, int y, int w, int h, Runnable action) {}
    private record DocHit(int x, int y, int w, int h, ApiSpec.Api api) {}
    private record ConsoleHit(int y, int line) {}

    private static final int M = 8;          // outer margin of the floating cards
    private static final int TOP_H = M;
    private static final int[] AVATARS = {0xFF38BDF8, 0xFF4ADE80, 0xFFFBBF24, 0xFFC084FC, 0xFFF472B6, 0xFFFB923C, 0xFF2DD4BF, 0xFFA3E635};
    private static final Pattern LINE_REF = Pattern.compile("line (\\d+)");

    private final List<Hit> hits = new ArrayList<>();
    private final List<Btn> btns = new ArrayList<>();
    private final List<DocHit> docHits = new ArrayList<>();
    private record FolderHit(int x, int y, int w, int h, String key) {}
    private final List<FolderHit> folderHits = new ArrayList<>();
    private final java.util.Set<String> docOpen = new java.util.HashSet<>(); // expanded docs folders (all start collapsed)
    private String docFilter = "";
    private boolean docFilterFocused;
    private int[] docSearchBox, docSearchClear;
    private final List<ConsoleHit> consoleHits = new ArrayList<>();

    // layout (recomputed every frame)
    private int leftW, cardL, dockX, dockW, edY, edH, conY, conH, hintY;
    private int mx, my;

    private boolean editorFocused, draggingEditor, docsOpen, layerAuto = true;
    private int dockWPref = -1, conHPref = -1, pendingSelect = -1;
    private boolean resizeW, resizeH, dragPan, panMoved;
    private double panDownX, panDownY;
    private final java.util.Set<Integer> knownIds = new java.util.HashSet<>();
    private boolean knownInit;
    private int dbg;
    private boolean rosterOpen = true;
    private boolean dockOpen = true;
    private boolean consoleOpen = true;
    private boolean filesOpen = true;
    private float filesAnim = 1f, conAnim = 1f, leftAnim = 1f, dockAnim = 1f;
    private boolean workersOpen = true, examplesOpen = false;
    private int renWorker = -1;
    private String renScript, renBuf = "";
    private boolean renaming() { return renWorker >= 0 || renScript != null; }

    private void startRenameWorker(NpcInfo n) { renScript = null; renWorker = n.id(); renBuf = n.name(); filterFocused = false; editorFocused = false; }

    private void startRenameScript(String name) { renWorker = -1; renScript = name; renBuf = name.substring(name.indexOf('/') + 1); filterFocused = false; editorFocused = false; }

    private void commitRename() {
        String to = renBuf.strip();
        JsonObject o = new JsonObject();
        if (renWorker >= 0) {
            NpcInfo n = null;
            for (NpcInfo i : ClientData.npcs) if (i.id() == renWorker) n = i;
            if (n != null && !to.isEmpty() && !to.equals(n.name())) {
                o.addProperty("t", "rename_worker");
                o.addProperty("id", renWorker);
                o.addProperty("name", to);
                AdminState.send(o);
            }
        } else if (renScript != null) {
            String cur = renScript.substring(renScript.indexOf('/') + 1);
            if (!to.isEmpty() && !to.equals(cur)) {
                o.addProperty("t", "rename_script");
                o.addProperty("name", renScript);
                o.addProperty("to", to);
                AdminState.send(o);
            }
        }
        renWorker = -1;
        renScript = null;
    }

    private void drawRenameBox(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        Ui.rrect(g, x - 1, y - 1, w + 2, h + 2, 4, Ui.ACCENT);
        Ui.rrect(g, x, y, w, h, 3, 0xFF101015);
        String shown = font.plainSubstrByWidth(renBuf, w - 8);
        g.text(font, shown, x + 4, y + (h - 8) / 2, Ui.TEXT, false);
        if ((System.currentTimeMillis() / 500) % 2 == 0) g.fill(x + 4 + font.width(shown), y + 2, x + 5 + font.width(shown), y + h - 2, Ui.TEXT);
    }
    private boolean leftVis() { return leftAnim >= 0.5f; }
    private boolean dockVis() { return dockAnim >= 0.5f; }
    private long animNanos = System.nanoTime();
    private int cardLPref = -1, filesHPref = -1;
    private boolean resizeL, resizeF, filterFocused, rotDrag, zoomDrag;
    private double rotAccum;
    private record HoverInfo(List<String> lines, net.minecraft.world.phys.AABB box) {}

    // right-click (without dragging) pins the hover tooltip so its values can be clicked and copied
    private HoverInfo pinned, pinCand;
    private int[] pinBounds; // x, y, w, h
    private double rightDownX, rightDownY;
    private int copiedRow = -1;
    private long copiedAt;
    private HoverInfo hover;
    private String fileFilter = "";
    private int filesY, filesH, filesScroll, removeArm = -1;
    private long removeArmAt, fileArmAt;
    private String fileArm;
    private boolean optSynced;
    private String tip;
    private boolean textOn;

    private void syncTextInput() {
        boolean want = isInputCaptured();
        if (want == textOn) return;
        textOn = want;
        if (want) minecraft.textInputManager().startTextInput(this);
        else minecraft.textInputManager().stopTextInput(this);
    }

    @Override
    public void removed() {
        if (textOn) { textOn = false; minecraft.textInputManager().stopTextInput(this); }
        super.removed();
    }
    private int docsScroll, consoleScroll, rosterScroll;
    private long lastNanos = System.nanoTime(), lastClickTime;
    private double lastClickX, lastClickY;
    private int clickCount;
    private int tickCounter;
    private double sentX = Double.NaN, sentY, sentZ;

    public AdminScreen() {
        super(Component.literal("Minecraft.py"));
    }

    @Override
    public boolean isPauseScreen() { return false; }

    /** Tells the window to deliver text input (SDL only sends characters while a text field is "capturing"). */
    @Override
    public boolean isInputCaptured() {
        return filterFocused || docFilterFocused || renaming() || (editorFocused && !docsOpen && currentDoc() != null);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor context) {
        // keep the world visible: no dimming or blur
    }

    // ================================================================ actions

    private void spawn() {
        JsonObject o = new JsonObject();
        o.addProperty("t", "spawn");
        o.addProperty("x", Math.floor(AdminState.fx) + 0.5);
        o.addProperty("y", AdminState.fy);
        o.addProperty("z", Math.floor(AdminState.fz) + 0.5);
        AdminState.send(o);
    }

    private static String scriptNameOf(NpcInfo n) {
        return n.script().isEmpty() ? "workers/" + n.name().toLowerCase() : n.script();
    }

    private Doc currentDoc() {
        return ClientData.selected < 0 ? null : ClientData.DOCS.get(ClientData.selected);
    }

    private void ensureDoc(NpcInfo n) {
        if (n == null) return;
        Doc d = ClientData.DOCS.get(n.id());
        if (d == null) {
            if (ClientData.REQUESTED.add(n.id())) {
                JsonObject o = new JsonObject();
                o.addProperty("t", "get_script");
                o.addProperty("id", n.id());
                o.addProperty("name", scriptNameOf(n));
                AdminState.send(o);
            }
            return;
        }
        d.editor.commands = cmd -> {
            if (cmd.equals("run")) runSelected();
            else if (cmd.equals("save")) saveCurrent();
        };
    }

    private void saveCurrent() {
        Doc d = currentDoc();
        if (d == null) return;
        d.syncTick(true);
    }

    private void runSelected() {
        NpcInfo n = ClientData.selectedInfo();
        Doc d = currentDoc();
        if (n == null || d == null) return;
        if (!d.name.startsWith("workers/")) return; // reference scripts cannot be run
        saveCurrent();
        JsonObject o = new JsonObject();
        o.addProperty("t", "run");
        o.addProperty("id", n.id());
        o.addProperty("name", d.name);
        AdminState.send(o);
    }

    private void sendSelected(String type) {
        if (ClientData.selected < 0) return;
        JsonObject o = new JsonObject();
        o.addProperty("t", type);
        o.addProperty("id", ClientData.selected);
        AdminState.send(o);
    }

    // ================================================================ input

    @Override
    public void onClose() {
        if (AdminState.developer) { // Developer worlds never leave admin view; Esc opens the pause menu
            minecraft.gui.setScreen(new PauseScreen(true));
            return;
        }
        AdminState.exit(minecraft);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        Doc doc = currentDoc();
        if (dbg++ < 25) dev.minecraftpy.MinecraftPyMod.LOG.info("AdminScreen key={} focused={} doc={} docsOpen={} follow={} sel={}", key, editorFocused, doc != null, docsOpen, AdminState.followId, ClientData.selected);
        if (unlock.open) return unlock.keyPressed(key);
        if (invId >= 0) {
            if (key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_E) invId = -1;
            return true;
        }
        if (renaming()) {
            if (key == InputConstants.KEY_ESCAPE) { renWorker = -1; renScript = null; }
            else if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) commitRename();
            else if (key == InputConstants.KEY_BACKSPACE && !renBuf.isEmpty()) renBuf = renBuf.substring(0, renBuf.length() - 1);
            return true;
        }
        if (docFilterFocused) {
            if (key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) docFilterFocused = false;
            else if (key == InputConstants.KEY_BACKSPACE && !docFilter.isEmpty()) { docFilter = docFilter.substring(0, docFilter.length() - 1); docsScroll = 0; }
            return true;
        }
        if (filterFocused) {
            if (key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) filterFocused = false;
            else if (key == InputConstants.KEY_BACKSPACE && !fileFilter.isEmpty()) { fileFilter = fileFilter.substring(0, fileFilter.length() - 1); filesScroll = 0; }
            return true;
        }
        if (key == InputConstants.KEY_F1) { docsOpen = !docsOpen; return true; }
        if (AdminState.followId >= 0 && !editorFocused) {
            if (key == InputConstants.KEY_ESCAPE) AdminState.followId = -1;
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE) {
            if (editorFocused && doc != null) {
                if (!doc.editor.keyPressed(event, minecraft)) editorFocused = false;
                return true;
            }
            if (docsOpen) { docsOpen = false; return true; }
            if (AdminState.followId >= 0) { AdminState.followId = -1; return true; }
            onClose();
            return true;
        }
        if (key == InputConstants.KEY_F5) {
            if (event.hasShiftDown()) sendSelected("stop"); else runSelected();
            return true;
        }
        if (editorFocused && doc != null && !docsOpen) {
            doc.editor.keyPressed(event, minecraft);
            return true; // swallow everything while typing so camera keys don't fire
        }
        if (MinecraftPyClient.TOGGLE.matches(event)) {
            onClose();
            return true;
        }
        switch (key) {
            case InputConstants.KEY_Q -> AdminState.targetYaw -= 90f;
            case InputConstants.KEY_E -> AdminState.targetYaw += 90f;
                        case InputConstants.KEY_N -> spawn();
            case InputConstants.KEY_U -> unlock.toggle();
            default -> {
                return super.keyPressed(event);
            }
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (renaming()) {
            int cp = event.codepoint();
            if (renBuf.length() < 40 && (cp == '_' || cp == '-' || (cp < 128 && Character.isLetterOrDigit(cp)))) renBuf += (char) cp;
            return true;
        }
        if (docFilterFocused) {
            int cp = event.codepoint();
            if (cp >= 32 && cp != 127 && docFilter.length() < 30) { docFilter += new String(Character.toChars(cp)); docsScroll = 0; }
            return true;
        }
        if (filterFocused) {
            int cp = event.codepoint();
            if (cp >= 32 && cp != 127 && fileFilter.length() < 30) { fileFilter += new String(Character.toChars(cp)); filesScroll = 0; }
            return true;
        }
        Doc doc = currentDoc();
        if (dbg++ < 25) dev.minecraftpy.MinecraftPyMod.LOG.info("AdminScreen char={} focused={} doc={} docsOpen={}", event.codepoint(), editorFocused, doc != null, docsOpen);
        if (!editorFocused && doc != null && !docsOpen && dockOpen && mx >= dockX && my < conY) editorFocused = true;
        if (editorFocused && doc != null && !docsOpen) return doc.editor.charTyped(event.codepoint());
        return super.charTyped(event);
    }

    private boolean inUi(double x, double y) {
        return y < TOP_H || (x < leftW && (rosterOpen || y < M + 44)) || (x >= dockX - M && (dockOpen || y < edY + edH + M));
    }

    @Override
    public boolean mouseScrolled(double x, double y, double h, double v) {
        if (unlock.open) return unlock.mouseScrolled(x, y, v, InputConstants.isKeyDown(InputConstants.KEY_LSHIFT));
        if (invId >= 0) return true;
        Doc doc = currentDoc();
        if (dockOpen && x >= dockX && y >= TOP_H) {
            if (y >= conY) { consoleScroll = Math.max(0, consoleScroll + (int) Math.signum(v) * 3); return true; }
            if (docsOpen) { docsScroll = Math.max(0, docsScroll - (int) (v * 24)); return true; }
            if (doc != null) return doc.editor.mouseScrolled(x, y, v, InputConstants.isKeyDown(InputConstants.KEY_LSHIFT));
            return true;
        }
        if (rosterOpen && x < leftW && y >= filesY && filesOpen) { filesScroll = Math.max(0, filesScroll - (int) Math.signum(v)); return true; }
        if (rosterOpen && x < leftW && y >= TOP_H) { rosterScroll = Math.max(0, rosterScroll - (int) Math.signum(v)); return true; }
        if (inUi(x, y)) return true;
        if (AdminState.followId >= 0) return true;
        AdminState.zoom = Math.clamp(AdminState.zoom * (float) Math.pow(0.88, v), 4f, 40f);
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (unlock.open) return unlock.mouseClicked(event.x(), event.y(), event.isRightMouse() ? 1 : event.isMiddleMouse() ? 2 : 0);
        if (event.isRightMouse()) {
            if (AdminState.followId < 0 && !inUi(event.x(), event.y())) { rotDrag = true; rotAccum = 0; rightDownX = event.x(); rightDownY = event.y(); pinCand = hover; return true; }
            return false;
        }
        if (event.isMiddleMouse()) {
            if (AdminState.followId < 0 && invId < 0 && !inUi(event.x(), event.y())) { zoomDrag = true; return true; }
            if (invId < 0) {
                double x = event.x(), y = event.y();
                midRegion = 0;
                if (dockOpen && x >= dockX && y >= TOP_H) midRegion = y >= conY ? 1 : docsOpen ? 2 : currentDoc() != null ? 3 : 0;
                else if (rosterOpen && x < leftW && y >= filesY && filesOpen) midRegion = 4;
                else if (rosterOpen && x < leftW && y >= TOP_H) midRegion = 5;
                midAccX = midAccY = 0;
                if (midRegion != 0) return true;
            }
            return false;
        }
        if (!event.isLeftMouse()) return false;
        if (invId >= 0) {
            if (!Ui.in(event.x(), event.y(), invPx, invPy, INV_W, INV_H) || Ui.in(event.x(), event.y(), invPx + INV_W - 16, invPy + 3, 12, 12)) invId = -1;
            return true;
        }
        filterFocused = false;
        docFilterFocused = false;
        renWorker = -1;
        renScript = null;
        double x = event.x(), y = event.y();
        if (dbg++ < 25) dev.minecraftpy.MinecraftPyMod.LOG.info("AdminScreen click x={} y={} dockX={} conY={} doc={} sel={}", (int) event.x(), (int) event.y(), dockX, conY, currentDoc() != null, ClientData.selected);
        long now = System.currentTimeMillis();
        if (now - lastClickTime < 350 && Math.abs(x - lastClickX) < 4 && Math.abs(y - lastClickY) < 4) clickCount++;
        else clickCount = 1;
        lastClickTime = now;
        lastClickX = x;
        lastClickY = y;
        if (grabScrollBar(x, y)) return true;
        fdName = null;
        fdActive = false;
        for (FileRow r : fileRows) if (y >= r.y() && y < r.y() + 15 && x >= M + 4 && x < M + cardL - 4 && !r.name().equals(renScript)) { fdName = r.name(); fdX = x; fdY = y; }
        if (pinned != null) {
            int row = pinnedRow(x, y);
            if (row >= 0) {
                String line = pinned.lines().get(row);
                minecraft.keyboardHandler.setClipboard(copyValue(line));
                copiedRow = row;
                copiedAt = System.currentTimeMillis();
                return true;
            }
            if (pinBounds != null && Ui.in(x, y, pinBounds[0], pinBounds[1], pinBounds[2], pinBounds[3])) return true;
            pinned = null; // a click anywhere else lets go of the tooltip
        }

        for (int i = btns.size() - 1; i >= 0; i--) {
            Btn b = btns.get(i);
            if (Ui.in(x, y, b.x(), b.y(), b.w(), b.h())) {
                b.action().run();
                return true;
            }
        }
        // roster
        if (rosterOpen && filesOpen && filesAnim > 0.99f && x >= M && x < M + cardL && y >= filesY - 6 && y < filesY) { resizeF = true; return true; }
        if (rosterOpen && x >= leftW - M && x < leftW && y >= M && y <= height - M) { resizeL = true; return true; }
        if (dockOpen && x >= dockX - M && x < dockX && y >= M && y <= height - M) { resizeW = true; return true; }
        if (dockOpen && consoleOpen && x >= dockX && y >= conY - 6 && y < conY) { resizeH = true; return true; }
        NpcInfo clicked = rosterAt(x, y);
        if (clicked != null) {
            ClientData.selected = clicked.id();
            consoleScroll = 0;
            if (clickCount >= 2) startRenameWorker(clicked);
            return true;
        }
        Doc doc = currentDoc();
        if (dockOpen && x >= dockX && y >= TOP_H) {
            if (docsOpen && y < conY) {
                if (docSearchClear != null && !docFilter.isEmpty() && Ui.in(x, y, docSearchClear[0], docSearchClear[1], docSearchClear[2], docSearchClear[3])) { docFilter = ""; docsScroll = 0; return true; }
                if (docSearchBox != null && Ui.in(x, y, docSearchBox[0], docSearchBox[1], docSearchBox[2], docSearchBox[3])) { docFilterFocused = true; editorFocused = false; return true; }
                for (FolderHit fh : folderHits) {
                    if (Ui.in(x, y, fh.x(), fh.y(), fh.w(), fh.h())) {
                        if (!docOpen.remove(fh.key())) docOpen.add(fh.key());
                        return true;
                    }
                }
                for (DocHit dh : docHits) {
                    if (Ui.in(x, y, dh.x(), dh.y(), dh.w(), dh.h())) {
                        if (doc != null) {
                            doc.editor.insertText(snippet(dh.api()));
                            docsOpen = false;
                            editorFocused = true;
                        }
                        return true;
                    }
                }
                return true;
            }
            if (y >= conY) {
                for (ConsoleHit ch : consoleHits) {
                    if (y >= ch.y() && y < ch.y() + 10 && ch.line() > 0 && doc != null) {
                        doc.editor.gotoLine(ch.line());
                        editorFocused = true;
                        return true;
                    }
                }
                return true;
            }
            if (doc != null && !docsOpen && y < conY && !doc.editor.containsPoint(x, y)) editorFocused = true;
            if (doc != null && doc.editor.containsPoint(x, y)) {
                editorFocused = true;
                draggingEditor = true;
                doc.editor.mouseClicked(x, y, event.hasShiftDown(), clickCount, font);
                return true;
            }
            return true;
        }
        if (inUi(x, y)) return true;
        if (AdminState.followId >= 0) return true;

        // the world: pick the smallest NPC box under the cursor
        editorFocused = false;
        Hit best = null;
        for (Hit h : hits) {
            if (x >= h.x1() && x <= h.x2() && y >= h.y1() && y <= h.y2()) {
                if (best == null || (h.x2() - h.x1()) < (best.x2() - best.x1())) best = h;
            }
        }
        pendingSelect = best == null ? -1 : best.id();
        dragPan = true;
        panMoved = false;
        panDownX = x;
        panDownY = y;
        consoleScroll = 0;
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (unlock.open) return unlock.mouseDragged(event.x(), event.y());
        Doc doc = currentDoc();
        if (invId >= 0) return true;
        if (sbDrag != null) { moveScrollBar(event.y()); return true; }
        if (fdName != null) {
            if (!fdActive && Math.hypot(event.x() - fdX, event.y() - fdY) > 5) fdActive = true;
            if (fdActive) return true;
        }
        if (midRegion != 0) {
            midAccX += dx;
            midAccY += dy;
            switch (midRegion) {
                case 1 -> { int n = (int) (midAccY / 10); midAccY -= n * 10; consoleScroll = Math.max(0, consoleScroll + n); }
                case 2 -> { docsScroll = Math.max(0, docsScroll - (int) midAccY); midAccY -= (int) midAccY; }
                case 3 -> { if (doc != null) doc.editor.scrollBy((int) midAccX, (int) midAccY); midAccX -= (int) midAccX; midAccY -= (int) midAccY; }
                case 4 -> { int n = (int) (midAccY / 18); midAccY -= n * 18; filesScroll = Math.max(0, filesScroll - n); }
                default -> { int n = (int) (midAccY / 40); midAccY -= n * 40; rosterScroll = Math.max(0, rosterScroll - n); }
            }
            return true;
        }
        if (zoomDrag) {
            AdminState.zoom = Math.clamp(AdminState.zoom * (float) Math.pow(1.01, dy), 4f, 40f);
            return true;
        }
        if (rotDrag) {
            rotAccum += dx; // every 70 px of horizontal drag turns the camera one 90 degree step (like Q / E)
            while (rotAccum >= 70) { AdminState.targetYaw += 90f; rotAccum -= 70; }
            while (rotAccum <= -70) { AdminState.targetYaw -= 90f; rotAccum += 70; }
            return true;
        }
        if (resizeF) { filesHPref = (int) (height - M - event.y() - 3); return true; }
        if (resizeL) { cardLPref = (int) (event.x() - M - M / 2); return true; }
        if (resizeW) { dockWPref = (int) (width - M - event.x() - M / 2); return true; }
        if (resizeH) { conHPref = (int) (height - M - event.y() - 3); return true; }
        if (dragPan) {
            if (!panMoved && Math.hypot(event.x() - panDownX, event.y() - panDownY) > 3) panMoved = true;
            if (panMoved) {
                double upp = 2.0 * AdminState.zoom / height;
                AdminState.pan(dy * upp / Math.sin(Math.toRadians(AdminState.PITCH)), -dx * upp);
            }
            return true;
        }
        if (draggingEditor && doc != null) return doc.editor.mouseDragged(event.x(), event.y(), font);
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (unlock.open) return unlock.mouseReleased(event.x(), event.y());
        Doc doc = currentDoc();
        if (doc != null) doc.editor.mouseReleased();
        draggingEditor = false;
        if (dragPan && !panMoved) { ClientData.selected = pendingSelect; consoleScroll = 0; }
        dragPan = false;
        resizeW = false;
        resizeL = false;
        resizeF = false;
        if (event.isRightMouse()) {
            if (rotDrag && Math.hypot(event.x() - rightDownX, event.y() - rightDownY) < 4) {
                if (pinned != null) pinned = null;
                else if (pinCand != null) { pinned = pinCand; pinBounds = tipBounds(pinned.lines(), (int) rightDownX, (int) rightDownY, true); }
            }
            rotDrag = false;
        }
        if (event.isMiddleMouse()) { zoomDrag = false; midRegion = 0; }
        if (fdActive && fdName != null) dropFile();
        fdName = null;
        fdActive = false;
        sbDrag = null;
        resizeH = false;
        return super.mouseReleased(event);
    }

    private void drawGrips(GuiGraphicsExtractor g) {
        boolean hw = resizeW || Ui.in(mx, my, dockX - M, M, M, height - M * 2);
        boolean hh = resizeH || Ui.in(mx, my, dockX, conY - 6, dockW, 6);
        Ui.rrect(g, dockX - 5, height / 2 - 14, 3, 28, 1, hw ? Ui.ACCENT : 0x55FFFFFF);
        if (consoleOpen && conAnim > 0.99f) Ui.rrect(g, dockX + dockW / 2 - 14, conY - 5, 28, 3, 1, hh ? Ui.ACCENT : 0x55FFFFFF);
    }

    private static String snippet(ApiSpec.Api a) {
        StringBuilder sb = new StringBuilder().append(a.name).append('(');
        for (int i = 0; i < a.params.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(a.params.get(i).name());
        }
        return sb.append(')').toString();
    }

    // ================================================================ frame

    private void updateCamera() {
        long now = System.nanoTime();
        double dt = Math.min(0.1, (now - lastNanos) / 1e9);
        lastNanos = now;
        AdminState.recentre();
        if (layerAuto && minecraft.level != null) {
            Entity focusNpc = ClientData.selected >= 0 ? minecraft.level.getEntity(ClientData.selected) : null;
            if (focusNpc == null) for (Entity e : minecraft.level.entitiesForRendering()) if (e instanceof NpcEntity) { focusNpc = e; break; }
            double target = focusNpc != null ? Math.floor(focusNpc.getY())
                    : minecraft.level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, (int) Math.floor(AdminState.fx), (int) Math.floor(AdminState.fz)) - 1;
            AdminState.fy += (target - AdminState.fy) * Math.min(1.0, dt * 6.0);
            if (Math.abs(target - AdminState.fy) < 0.02) AdminState.fy = target;
        }
        double fwd = 0, right = 0;
        if (!editorFocused && AdminState.followId < 0) {
            if (InputConstants.isKeyDown(InputConstants.KEY_W)) fwd += 1;
            if (InputConstants.isKeyDown(InputConstants.KEY_S)) fwd -= 1;
            if (InputConstants.isKeyDown(InputConstants.KEY_D)) right += 1;
            if (InputConstants.isKeyDown(InputConstants.KEY_A)) right -= 1;
        }
        boolean fast = InputConstants.isKeyDown(InputConstants.KEY_LSHIFT);
        double speed = AdminState.zoom * 1.4 * dt * (fast ? 2.5 : 1.0);
        AdminState.pan(fwd * speed, right * speed);
        AdminState.version++;
        AdminState.yaw += (AdminState.targetYaw - AdminState.yaw) * (float) Math.min(1.0, dt * 10.0);
    }

    @Override
    public void tick() {
        if (AdminState.followId >= 0 && invId < 0 && !unlock.open && !editorFocused && !filterFocused && InputConstants.isKeyDown(InputConstants.KEY_ESCAPE)) AdminState.followId = -1;
        syncHands();
        for (Doc d : ClientData.DOCS.values()) d.syncTick(false); // live co-editing: share local edits, collaborators' edits arrive on their own
        // keep the (spectator) player under the camera so the surrounding chunks stay loaded
        if (++tickCounter % 5 != 0) return;
        double dx = AdminState.fx - sentX, dy = AdminState.fy - sentY, dz = AdminState.fz - sentZ;
        if (Double.isNaN(sentX) || dx * dx + dy * dy + dz * dz > 1.0) {
            JsonObject o = new JsonObject();
            o.addProperty("t", "move");
            o.addProperty("x", AdminState.fx);
            o.addProperty("y", AdminState.fy);
            o.addProperty("z", AdminState.fz);
            AdminState.send(o);
            sentX = AdminState.fx;
            sentY = AdminState.fy;
            sentZ = AdminState.fz;
        }
    }

    private void layout() {
        stepAnims();
        cardL = (cardLPref > 0 ? Math.max(130, Math.min(cardLPref, Math.max(130, Math.min(320, width - 380)))) : Math.max(130, Math.min(170, (int) (width * 0.16))));
        cardL = 36 + Math.round((cardL - 36) * smooth(leftAnim));
        leftW = cardL + M * 2;
        dockW = dockWPref > 0 ? Math.max(220, Math.min(dockWPref, width - M * 2 - 120 - 36)) : Math.max(260, Math.min(460, (int) (width * 0.40)));
        if (leftW + dockW + M > width - 110) dockW = Math.max(200, width - 110 - leftW - M);
        dockW = 36 + Math.round((dockW - 36) * smooth(dockAnim));
        dockX = width - M - dockW;
        int bodyH = height - M * 2;
        conH = conHPref > 0 ? Math.max(60, Math.min(conHPref, bodyH - 140)) : Math.max(70, Math.min(150, (int) (bodyH * 0.28)));
        conH = 28 + Math.round((conH - 28) * smooth(conAnim));
        conY = height - M - conH;
        edY = M;
        edH = 44 + Math.round((conY - 6 - edY - 44) * smooth(dockAnim));
        hintY = height - M - 20;
        int filesOpenH = filesHPref > 0 ? Math.max(70, Math.min(filesHPref, height - M * 2 - 130)) : Math.max(90, Math.min(180, (int) ((height - M * 2) * 0.32)));
        filesH = 28 + Math.round((filesOpenH - 28) * smooth(filesAnim));
        filesY = height - M - filesH;
        AdminState.centerX = (leftW + dockX - M) / 2f / width;
        AdminState.centerY = (TOP_H + hintY) / 2f / height;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        mx = (int) minecraft.mouseHandler.getScaledXPos(minecraft.getWindow());
        my = (int) minecraft.mouseHandler.getScaledYPos(minecraft.getWindow());
        if (SelfTest.hideMouse) { mx = -1; my = -1; }
        layout();
        syncTextInput();
        updateCamera();
        hits.clear();
        tip = null;
        btns.clear();
        sbars.clear();
        docHits.clear();
        folderHits.clear();
        consoleHits.clear();
        for (NpcInfo n : ClientData.npcs) {
            if (knownIds.add(n.id()) && knownInit && ClientData.selected < 0) { ClientData.selected = n.id(); editorFocused = true; docsOpen = false; }
        }
        knownInit = true;
        if (ClientData.selected < 0 && ClientData.npcs.size() == 1) ClientData.selected = ClientData.npcs.get(0).id();
        NpcInfo sel = ClientData.selectedInfo();
        ensureDoc(sel);

        if (AdminState.followId >= 0 && (minecraft.level == null || minecraft.level.getEntity(AdminState.followId) == null)) AdminState.followId = -1;
        if (AdminState.followId < 0) drawWorldOverlay(g);
        pickHover();
        drawHoverBox(g);
        g.enableScissor(0, 0, leftW, height);
        drawRoster(g);
        if (leftAnim > 0.05f) drawFiles(g);
        g.disableScissor();
        if (!dockOpen) editorFocused = false;
        g.enableScissor(dockX, 0, width, height);
        if (dockVis()) drawDock(g, sel); else drawDockTab(g, sel);
        if (dockVis()) drawConsole(g, sel);
        g.disableScissor();
        if (!optSynced) { optSynced = true; sendOptions(); }
        if (dockOpen && dockAnim > 0.99f) drawGrips(g);
        if (rosterOpen && leftAnim > 0.99f) drawLeftGrip(g);
        if (AdminState.followId < 0) drawCompass(g);
        if (ClientData.npcs.isEmpty()) drawWelcome(g);
        if (invId >= 0 || unlock.open) tip = null;
        if (tip == null && invId < 0 && !unlock.open) drawHoverTip(g);
        drawTip(g);
        if (invId >= 0) drawInventory(g);
        if (AdminState.followId < 0) {
            int bxc = (leftW + dockX - M) / 2;
            if (!unlock.open) unlock.drawButton(g, font, bxc, M, mx, my, h -> btns.add(new Btn(h[0], h[1], h[2], h[3], unlock::toggle)));
            unlock.drawToasts(g, font, bxc, M + 28);
        }
        unlock.render(g, font, mx, my, width, height);
        super.extractRenderState(g);
    }

    // ================================================================ worker inventory (read-only)

    private static final int INV_W = 176, INV_H = 134;
    private int invId = -1, invPx, invPy;
    private int midRegion;
    private double midAccX, midAccY;

    private void openInventory(int id) {
        invId = id;
        editorFocused = false;
        requestInventory();
    }

    private void requestInventory() {
        JsonObject o = new JsonObject();
        o.addProperty("t", "get_inv");
        o.addProperty("id", invId);
        AdminState.send(o);
    }

    private void invSlot(GuiGraphicsExtractor g, int x, int y, ItemStack st, String emptyTip) {
        Ui.rrect(g, x, y, 18, 18, 3, Ui.EDGE_HI);
        Ui.rrect(g, x + 1, y + 1, 16, 16, 2, 0xFF16161C);
        if (!st.isEmpty()) {
            g.item(st, x + 1, y + 1);
            g.itemDecorations(font, st, x + 1, y + 1);
        }
        if (Ui.in(mx, my, x, y, 18, 18)) {
            Ui.rrect(g, x + 1, y + 1, 16, 16, 2, Ui.alpha(Ui.ACCENT, 0x40));
            if (!st.isEmpty()) g.setTooltipForNextFrame(font, st, mx, my);
            else if (emptyTip != null) g.setTooltipForNextFrame(font, Component.literal(emptyTip), mx, my);
        }
    }

    private void drawInventory(GuiGraphicsExtractor g) {
        NpcInfo n = null;
        for (NpcInfo i : ClientData.npcs) if (i.id() == invId) n = i;
        if (n == null) { invId = -1; return; }
        if (++invPoll % 6 == 0) requestInventory();
        ClientData.Inv inv = ClientData.INV.get(invId);
        invPx = leftW + M;
        invPy = TOP_H + M;
        int px = invPx, py = invPy;
        Ui.rrect(g, px, py, INV_W, INV_H, 8, 0xFF131318); // opaque so the editor behind never shows through
        Ui.card(g, px, py, INV_W, INV_H);
        g.text(font, Ui.fit(font, n.name() + "'s inventory", INV_W - 30), px + 8, py + 6, Ui.TEXT, false);
        boolean xh = Ui.in(mx, my, px + INV_W - 16, py + 3, 12, 12);
        g.text(font, "x", px + INV_W - 13, py + 6, xh ? Ui.RED : Ui.FAINT, false);
        String[] names = {"Head", "Chest", "Legs", "Feet", "Main hand", "Off hand"};
        for (int i = 0; i < 6; i++) {
            int sx = px + 8 + i * 18 + (i >= 4 ? 10 : 0);
            invSlot(g, sx, py + 18, inv != null && i < inv.equip().length ? inv.equip()[i] : ItemStack.EMPTY, names[i]);
        }
        int y0 = py + 44;
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 9; c++) {
                int idx = r < 3 ? 9 + r * 9 + c : c; // main grid first, hotbar underneath like the player inventory
                int sy = y0 + r * 18 + (r == 3 ? 4 : 0);
                invSlot(g, px + 8 + c * 18, sy, inv != null && idx < inv.slots().length ? inv.slots()[idx] : ItemStack.EMPTY, null);
            }
        }
        g.text(font, "Read-only", px + 8, py + INV_H - 12, Ui.FAINT, false);
    }

    private int invPoll;
    private final UnlockPanel unlock = new UnlockPanel();

    // ================================================================ scrollbars

    private record SBar(int x, int y, int h, int th, int range, java.util.function.IntConsumer set) {}

    private final List<SBar> sbars = new ArrayList<>();
    private SBar sbDrag;
    private int sbGrab;

    /** Draws a scrollbar thumb and registers it so it can be clicked and dragged. pos is 0..range. */
    private void scrollBar(GuiGraphicsExtractor g, int x, int y, int h, int th, int range, int pos, java.util.function.IntConsumer set) {
        int ty = y + (h - th) * Math.max(0, Math.min(range, pos)) / Math.max(1, range);
        boolean drag = sbDrag != null && sbDrag.x() == x && sbDrag.y() == y;
        boolean hot = drag || (sbDrag == null && Ui.in(mx, my, x - 4, y, 10, h));
        Ui.rrect(g, hot ? x - 1 : x, ty, hot ? 4 : 2, th, 1, drag ? Ui.ACCENT : (hot ? 0xFF6A6A7C : 0xFF3A3A48));
        sbars.add(new SBar(x, y, h, th, range, set));
    }

    private boolean grabScrollBar(double x, double y) {
        for (int i = sbars.size() - 1; i >= 0; i--) {
            SBar b = sbars.get(i);
            if (x >= b.x() - 4 && x <= b.x() + 6 && y >= b.y() && y <= b.y() + b.h()) {
                int ty = b.y() + (b.h() - b.th()) * 0 ;
                sbDrag = b;
                sbGrab = b.th() / 2;
                moveScrollBar(y);
                return true;
            }
        }
        return false;
    }

    private void moveScrollBar(double y) {
        SBar b = sbDrag;
        double frac = (y - b.y() - sbGrab) / Math.max(1, b.h() - b.th());
        b.set().accept((int) Math.round(Math.max(0, Math.min(1, frac)) * b.range()));
    }

    // ================================================================ files

    // ---- drag to re-arrange files

    private record FileRow(String name, int y) {}
    private final List<FileRow> fileRows = new ArrayList<>();
    private List<String> fileOrder;
    private String fdName;
    private boolean fdActive;
    private double fdX, fdY;

    private static java.nio.file.Path orderFile() {
        return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("minecraft_py_file_order.json");
    }

    private List<String> order() {
        if (fileOrder == null) {
            fileOrder = new ArrayList<>();
            try {
                java.nio.file.Path p = orderFile();
                if (java.nio.file.Files.exists(p))
                    for (com.google.gson.JsonElement e : com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(p)).getAsJsonArray()) fileOrder.add(e.getAsString());
            } catch (Exception ignored) {}
        }
        return fileOrder;
    }

    private List<String> sortedScripts() {
        List<String> o = order();
        List<String> l = new ArrayList<>(ClientData.scripts);
        l.sort(java.util.Comparator.comparingInt((String s) -> { int i = o.indexOf(s); return i < 0 ? Integer.MAX_VALUE : i; }).thenComparing(s -> s));
        return l;
    }

    private static String groupOf(String name) { return name.contains("/") ? name.substring(0, name.indexOf('/') + 1) : ""; }

    /** Index into fileRows of the row the dragged file would be dropped before (rows.size() = after the last), or -1. */
    private int fileDropIndex() {
        String grp = groupOf(fdName);
        int last = -1;
        for (int i = 0; i < fileRows.size(); i++) {
            FileRow r = fileRows.get(i);
            if (!groupOf(r.name()).equals(grp)) continue;
            last = i;
            if (my < r.y() + 8) return i;
        }
        return last < 0 ? -1 : last + 1;
    }

    private void dropFile() {
        int ti = fileDropIndex();
        if (ti < 0) return;
        String grp = groupOf(fdName);
        List<String> grpList = new ArrayList<>();
        for (String s : sortedScripts()) if (groupOf(s).equals(grp)) grpList.add(s);
        String before = ti < fileRows.size() ? fileRows.get(ti).name() : null;
        grpList.remove(fdName);
        int at = before == null || !grpList.contains(before) ? grpList.size() : grpList.indexOf(before);
        if (before != null && !grpList.contains(before)) {
            // next visible row belongs to another group: drop at the end of this group
            at = grpList.size();
        }
        grpList.add(at, fdName);
        List<String> o = order();
        o.removeAll(grpList);
        o.addAll(grpList);
        try {
            com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
            for (String s : o) arr.add(s);
            java.nio.file.Files.writeString(orderFile(), arr.toString());
        } catch (Exception ignored) {}
    }

    private void drawFiles(GuiGraphicsExtractor g) {
        int cx = M, cy = filesY, cw = cardL, ch = filesH;
        Ui.card(g, cx, cy, cw, ch);
        g.text(font, "Files", cx + 12, cy + 10, Ui.TEXT, false);
        collapseBtn(g, cx + cw - 20, cy + 8, filesOpen ? 3 : 2, filesOpen ? "Collapse files" : "Expand files", () -> filesOpen = !filesOpen);
        if (filesAnim <= 0.001f) return;
        button(g, cx + cw - 46, cy + 6, 22, 16, "+", Ui.GREEN, true, true, this::newFile);
        if (Ui.in(mx, my, cx + cw - 46, cy + 6, 22, 16)) tip = "New script";
        if (ch < 46) return;
        int bottom = cy + ch - 6;
        g.enableScissor(cx + 2, cy + 24, cx + cw - 2, cy + ch - 3);

        // search box
        int sx = cx + 8, sy = cy + 26, sw = cw - 16, sh = 14;
        if (filterFocused) Ui.rrect(g, sx - 1, sy - 1, sw + 2, sh + 2, 5, Ui.ACCENT);
        Ui.rrect(g, sx, sy, sw, sh, 4, filterFocused ? 0xFF14141A : 0xFF18181F);
        boolean hasText = !fileFilter.isEmpty();
        String shown = fileFilter;
        while (shown.length() > 1 && font.width(shown) > sw - 24) shown = shown.substring(1);
        if (hasText || filterFocused) g.text(font, shown, sx + 5, sy + 3, Ui.TEXT, false);
        else g.text(font, "Search...", sx + 5, sy + 3, Ui.FAINT, false);
        if (filterFocused && (System.currentTimeMillis() / 500) % 2 == 0) g.fill(sx + 5 + font.width(shown), sy + 2, sx + 6 + font.width(shown), sy + sh - 2, Ui.TEXT);
        if (sy + sh <= cy + ch - 3) {
            if (hasText) {
                boolean xh = Ui.in(mx, my, sx + sw - 13, sy + 1, 12, sh - 2);
                g.text(font, "x", sx + sw - 10, sy + 3, xh ? Ui.RED : Ui.FAINT, false);
                btns.add(new Btn(sx + sw - 13, sy + 1, 12, sh - 2, () -> { fileFilter = ""; filesScroll = 0; }));
                if (xh) tip = "Clear search";
            }
            btns.add(new Btn(sx, sy, hasText ? sw - 13 : sw, sh, () -> { filterFocused = true; editorFocused = false; }));
        }

        // file list (filtered)
        int top = cy + 46, rh = 16;
        List<String> list = new ArrayList<>();
        String q = fileFilter.toLowerCase();
        for (String folder : new String[]{"workers/", "", "examples/"}) {
            if (folder.isEmpty()) {
                for (String s : sortedScripts()) if (!s.contains("/") && (q.isEmpty() || s.toLowerCase().contains(q))) list.add(s);
                continue;
            }
            boolean head = false;
            for (String s : sortedScripts()) if (s.startsWith(folder) && (q.isEmpty() || s.toLowerCase().contains(q))) {
                if (!head) { list.add(folder); head = true; }
                if ((folder.equals("workers/") ? workersOpen : examplesOpen) || !q.isEmpty()) list.add(s);
            }
        }
        fileRows.clear();
        int cap = Math.max(1, (bottom - top) / rh);
        filesScroll = Math.max(0, Math.min(filesScroll, Math.max(0, list.size() - cap)));
        if (list.isEmpty()) g.text(font, ClientData.scripts.isEmpty() ? "No scripts yet" : "No matches", cx + 12, top + 2, Ui.DIM, false);
        Doc cur = currentDoc();
        int y = top;
        for (int i = filesScroll; i < Math.min(list.size(), filesScroll + cap); i++, y += rh) {
            String name = list.get(i);
            if (!name.endsWith("/") && y + rh <= bottom) fileRows.add(new FileRow(name, y));
            if (name.equals("workers/") || name.equals("examples/")) {
                boolean isW = name.equals("workers/");
                boolean fo = isW ? workersOpen : examplesOpen;
                boolean hh2 = Ui.in(mx, my, cx + 4, y, cw - 8, rh - 1) && my < bottom;
                if (hh2) Ui.rrect(g, cx + 4, y, cw - 8, rh - 1, 4, 0xFF1E1E26);
                g.text(font, (fo ? "v " : "> ") + name.substring(0, name.length() - 1), cx + 10, y + 4, hh2 ? Ui.TEXT : Ui.DIM, false);
                if (hh2 && tip == null) tip = fo ? "Collapse folder" : "Expand folder";
                if (y + rh <= bottom) btns.add(new Btn(cx + 4, y, cw - 8, rh - 1, () -> { if (isW) workersOpen = !workersOpen; else examplesOpen = !examplesOpen; }));
                continue;
            }
            boolean wf = name.contains("/");
            String label = wf ? name.substring(name.indexOf('/') + 1) : name;
            boolean active = cur != null && cur.name.equals(name);
            boolean hover = Ui.in(mx, my, cx + 4, y, cw - 8, rh - 1) && my < bottom;
            if (active) Ui.rrect(g, cx + 4, y, cw - 8, rh - 1, 4, Ui.alpha(Ui.ACCENT, 0x40));
            else if (hover) Ui.rrect(g, cx + 4, y, cw - 8, rh - 1, 4, 0xFF1E1E26);
            if (name.equals(renScript)) drawRenameBox(g, cx + 10 + (wf ? 8 : 0), y + 1, cw - 28 - (wf ? 8 : 0), rh - 3);
            else g.text(font, Ui.fit(font, label + ".py", cw - 40 - (wf ? 8 : 0)), cx + 12 + (wf ? 8 : 0), y + 4, active ? Ui.TEXT : Ui.DIM, false);
            boolean armedDel = name.equals(fileArm) && System.currentTimeMillis() - fileArmAt < 2500;
            if (hover && tip == null) tip = name.startsWith("workers/") ? "Worker script (deleted with its worker)" : (wf ? "Example: read-only reference, import it from a worker script" : "Reference script: open it, or import it from a worker script");
            if (y + rh <= bottom) btns.add(new Btn(cx + 4, y, cw - 8, rh - 1, () -> { if (clickCount >= 2 && !name.startsWith("examples/")) startRenameScript(name); else openFile(name); }));
            if (!wf && (hover || armedDel) && y + rh <= bottom) {
                int rx = cx + cw - 20, ry = y + 2;
                boolean xh = Ui.in(mx, my, rx - 1, ry - 1, 13, 13) && my < bottom;
                Ui.rrect(g, rx, ry, 11, 11, 4, armedDel ? Ui.RED : (xh ? 0xFF3A2A2E : 0xFF26262E));
                String xs = armedDel ? "!" : "x";
                g.text(font, xs, rx + 6 - font.width(xs) / 2, ry + 2, armedDel ? 0xFF0C0C10 : (xh ? Ui.RED : Ui.FAINT), false);
                if (xh) tip = armedDel ? "Click again to delete" : "Delete script";
                btns.add(new Btn(rx - 1, ry - 1, 13, 13, () -> deleteFile(name)));
            }
        }
        if (fdActive && fdName != null) {
            int ti = fileDropIndex();
            if (ti >= 0) {
                int ly = ti < fileRows.size() ? fileRows.get(ti).y() - 1 : fileRows.get(fileRows.size() - 1).y() + rh - 1;
                g.fill(cx + 6, ly, cx + cw - 8, ly + 2, Ui.ACCENT);
            }
            String gl = fdName.substring(fdName.indexOf('/') + 1) + ".py";
            g.fill(mx + 6, my - 1, mx + 14 + font.width(gl), my + 11, 0xCC26262E);
            g.text(font, gl, mx + 10, my + 1, Ui.TEXT, false);
        }
        if (list.size() > cap) {
            int th = Math.max(10, (bottom - top) * cap / list.size());
            scrollBar(g, cx + cw - 5, top, bottom - top, th, list.size() - cap, filesScroll, v -> filesScroll = v);
        }
        g.disableScissor();
    }

    /** Smooth 0..1 easing for the panel open/close animations. */
    private static float smooth(float a) { return a * a * (3 - 2 * a); }

    private static float approach(float v, float t, float s) { return v < t ? Math.min(t, v + s) : Math.max(t, v - s); }

    private void stepAnims() {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - animNanos) / 1e9f);
        animNanos = now;
        float step = dt / 0.18f;
        filesAnim = approach(filesAnim, filesOpen ? 1f : 0f, step);
        conAnim = approach(conAnim, consoleOpen ? 1f : 0f, step);
        leftAnim = approach(leftAnim, rosterOpen ? 1f : 0f, step);
        dockAnim = approach(dockAnim, dockOpen ? 1f : 0f, step);
    }

    private void drawLeftGrip(GuiGraphicsExtractor g) {
        boolean hl = resizeL || Ui.in(mx, my, leftW - M, M, M, height - M * 2);
        Ui.rrect(g, M + cardL + 2, height / 2 - 14, 3, 28, 1, hl ? Ui.ACCENT : 0x55FFFFFF);
        if (filesOpen && filesAnim > 0.99f) {
            boolean hf = resizeF || Ui.in(mx, my, M, filesY - 6, cardL, 6);
            Ui.rrect(g, M + cardL / 2 - 14, filesY - 5, 28, 3, 1, hf ? Ui.ACCENT : 0x55FFFFFF);
        }
    }


    /** Two clicks within 2.5 s delete a script file (the first click only arms the button). */
    private void deleteFile(String name) {
        long now = System.currentTimeMillis();
        if (!name.equals(fileArm) || now - fileArmAt >= 2500) {
            fileArm = name;
            fileArmAt = now;
            return;
        }
        fileArm = null;
        JsonObject o = new JsonObject();
        o.addProperty("t", "delete_script");
        o.addProperty("name", name);
        AdminState.send(o);
        // editors showing the deleted script reload (a fresh starter script) instead of re-creating the file on save
        List<Integer> ids = new ArrayList<>();
        for (var e : ClientData.DOCS.entrySet()) if (e.getValue().name.equals(name)) ids.add(e.getKey());
        for (int id : ids) {
            ClientData.DOCS.remove(id);
            ClientData.REQUESTED.remove(id);
        }
    }

    /** A 18x11 almond-shaped eye: lid outline, iris and pupil. */
    private void drawEye(GuiGraphicsExtractor g, int x, int y, int ec, int bg) {
        int w = 18, h = 11;
        for (int r = 0; r < h; r++) {
            double t = (r - 5) / 5.6;
            int hw = (int) Math.round(9 * Math.sqrt(Math.max(0, 1 - t * t)));
            if (hw < 1) continue;
            g.fill(x + 9 - hw, y + r, x + 9 + hw, y + r + 1, ec);
            if (r > 0 && r < h - 1 && hw > 2) g.fill(x + 9 - hw + 1, y + r, x + 9 + hw - 1, y + r + 1, bg);
        }
        for (int r = -3; r <= 3; r++) {
            int hw = (int) Math.round(Math.sqrt(Math.max(0, 9.5 - r * r)));
            g.fill(x + 9 - hw, y + 5 + r, x + 9 + hw, y + 6 + r, ec);
        }
        g.fill(x + 8, y + 4, x + 10, y + 6, bg);
    }

    /** Load a saved script into the selected worker's editor (its current edits are saved first). */
    private void openFile(String name) {
        NpcInfo n = ClientData.selectedInfo();
        if (n == null) return;
        saveCurrent();
        ClientData.DOCS.remove(n.id());
        ClientData.REQUESTED.add(n.id());
        JsonObject o = new JsonObject();
        o.addProperty("t", "get_script");
        o.addProperty("id", n.id());
        o.addProperty("name", name);
        AdminState.send(o);
        editorFocused = true;
        docsOpen = false;
    }

    private void newFile() {
        int k = 1;
        while (ClientData.scripts.contains("script" + k)) k++;
        String name = "script" + k;
        JsonObject o = new JsonObject();
        o.addProperty("t", "save");
        o.addProperty("name", name);
        o.addProperty("src", "# " + name + "\n");
        AdminState.send(o);
        openFile(name);
    }

    // ================================================================ widgets

    private void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, int color, boolean primary, boolean enabled, Runnable r) {
        boolean hover = enabled && Ui.in(mx, my, x, y, w, h);
        int bg;
        if (!enabled) bg = 0xFF17171C;
        else if (primary) bg = Ui.alpha(color, hover ? 0xFF : 0xE0);
        else bg = hover ? 0xFF2C2C36 : 0xFF202028;
        Ui.rrect(g, x, y, w, h, 4, bg);
        int tc = !enabled ? Ui.FAINT : (primary ? 0xFF0C0C10 : Ui.TEXT);
        g.text(font, label, x + (w - font.width(label)) / 2, y + (h - 8) / 2, tc, false);
        if (enabled) btns.add(new Btn(x, y, w, h, r));
    }

    /** Small collapse/expand button with a drawn chevron. dir: 0 left, 1 right, 2 up, 3 down. */
    private void collapseBtn(GuiGraphicsExtractor g, int x, int y, int dir, String tipText, Runnable r) {
        int w = 16, h = 12;
        boolean hover = Ui.in(mx, my, x, y, w, h);
        Ui.rrect(g, x, y, w, h, 4, hover ? 0xFF2C2C36 : 0xFF1C1C24);
        int c = hover ? Ui.TEXT : Ui.DIM;
        int cx = x + w / 2, cy = y + h / 2;
        for (int i = 0; i < 3; i++) {
            int a = i, b = 2 - i; // arm offset / distance from the tip
            switch (dir) {
                case 0 -> { g.fill(cx - 1 + a, cy - 2 + b, cx + a, cy - 1 + b, c); g.fill(cx - 1 + a, cy + 2 - b, cx + a, cy + 3 - b, c); }
                case 1 -> { g.fill(cx - a + 1, cy - 2 + b, cx - a + 2, cy - 1 + b, c); g.fill(cx - a + 1, cy + 2 - b, cx - a + 2, cy + 3 - b, c); }
                case 2 -> { g.fill(cx - 2 + b, cy - 1 + a, cx - 1 + b, cy + a, c); g.fill(cx + 2 - b, cy - 1 + a, cx + 3 - b, cy + a, c); }
                default -> { g.fill(cx - 2 + b, cy - a + 1, cx - 1 + b, cy - a + 2, c); g.fill(cx + 2 - b, cy - a + 1, cx + 3 - b, cy - a + 2, c); }
            }
        }
        if (hover && tip == null) tip = tipText;
        btns.add(new Btn(x, y, w, h, r));
    }

    private void iconButton(GuiGraphicsExtractor g, int x, int y, int w, int h, int kind, String label, int color, boolean enabled, Runnable r) {
        boolean hover = enabled && Ui.in(mx, my, x, y, w, h);
        Ui.rrect(g, x, y, w, h, 4, enabled ? Ui.alpha(color, hover ? 0xFF : 0xE0) : 0xFF17171C);
        int ic = enabled ? 0xFF0C0C10 : Ui.FAINT;
        int tw = font.width(label);
        int ix = x + (w - tw - 11) / 2 + 1, iy = y + (h - 7) / 2;
        if (kind == 0) Ui.tri(g, ix, iy, 7, ic);
        else g.fill(ix, iy, ix + 6, iy + 6, ic);
        g.text(font, label, ix + 10, y + (h - 8) / 2, ic, false);
        if (enabled) btns.add(new Btn(x, y, w, h, r));
    }

    /** Icon-only button. kind: 0 play, 1 stop, 2 save, 3 docs. */
    private void symButton(GuiGraphicsExtractor g, int x, int y, int w, int h, int kind, int color, boolean primary, boolean enabled, String tooltip, Runnable r) {
        boolean hover = enabled && Ui.in(mx, my, x, y, w, h);
        int bg;
        if (!enabled) bg = 0xFF17171C;
        else if (primary) bg = Ui.alpha(color, hover ? 0xFF : 0xE0);
        else bg = hover ? 0xFF2C2C36 : 0xFF202028;
        Ui.rrect(g, x, y, w, h, 4, bg);
        int ic = !enabled ? Ui.FAINT : (primary ? 0xFF0C0C10 : Ui.TEXT);
        int cx = x + w / 2, cy = y + h / 2;
        switch (kind) {
            case 0 -> Ui.tri(g, cx - 3, cy - 4, 8, ic);
            case 1 -> g.fill(cx - 4, cy - 4, cx + 4, cy + 4, ic);
            case 2 -> { // floppy disk
                g.fill(cx - 5, cy - 5, cx + 5, cy + 5, ic);
                g.fill(cx - 3, cy - 5, cx + 2, cy - 2, bg);
                g.fill(cx - 3, cy + 1, cx + 3, cy + 5, bg);
                g.fill(cx - 2, cy + 2, cx + 2, cy + 3, ic);
            }
            default -> { // book
                g.fill(cx - 5, cy - 5, cx + 5, cy + 5, ic);
                g.fill(cx - 4, cy - 4, cx - 1, cy + 4, bg);
                g.fill(cx + 1, cy - 4, cx + 4, cy + 4, bg);
                g.fill(cx - 3, cy - 2, cx - 2, cy - 1, ic);
                g.fill(cx - 3, cy + 1, cx - 2, cy + 2, ic);
                g.fill(cx + 2, cy - 2, cx + 3, cy - 1, ic);
                g.fill(cx + 2, cy + 1, cx + 3, cy + 2, ic);
            }
        }
        if (Ui.in(mx, my, x, y, w, h)) tip = tooltip;
        if (enabled) btns.add(new Btn(x, y, w, h, r));
    }

    // ================================================================ hover (block / entity under the cursor)

    private static String num(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    /** Casts a ray through the cursor into the world and records the block or entity it hits first. */
    private void pickHover() {
        hover = null;
        if (pinned != null) { hover = pinned; return; }
        var mc = minecraft;
        if (mc.level == null || mc.player == null || invId >= 0 || AdminState.followId >= 0 || dragPan || rotDrag
                || resizeW || resizeH || resizeL || resizeF || inUi(mx, my)) return;
        double[][] ray = AdminState.ray(mx, my, width, height);
        Vec3 o = new Vec3(ray[0][0], ray[0][1], ray[0][2]), d = new Vec3(ray[1][0], ray[1][1], ray[1][2]);
        Vec3 start = o.add(d.scale(AdminState.near())), end = o.add(d.scale(AdminState.far()));
        var bh = mc.level.clip(new net.minecraft.world.level.ClipContext(start, end,
                net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE, mc.player));
        double best = bh.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? Double.MAX_VALUE : bh.getLocation().distanceToSqr(start);
        Entity bestE = null;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == mc.player || e.getId() == AdminState.followId || !ClientData.isUnlocked(e.getX(), e.getZ())) continue;
            var hit = e.getBoundingBox().inflate(0.1).clip(start, end);
            if (hit.isPresent()) {
                double dd = hit.get().distanceToSqr(start);
                if (dd < best) { best = dd; bestE = e; }
            }
        }
        Entity worker = ClientData.selected < 0 ? null : mc.level.getEntity(ClientData.selected);
        List<String> l = new ArrayList<>();
        if (bestE != null) {
            Entity e = bestE;
            l.add(e.getName().getString());
            l.add(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
            l.add("pos  " + num(e.getX()) + ", " + num(e.getY()) + ", " + num(e.getZ()));
            l.add("block  " + e.getBlockX() + ", " + e.getBlockY() + ", " + e.getBlockZ());
            if (e instanceof NpcEntity n) {
                for (NpcInfo i : ClientData.npcs) if (i.id() == n.getId()) {
                    l.add("status  " + statusOf(i));
                    l.add("script  " + i.script());
                    if (!i.inv().isEmpty()) l.add("carrying  " + i.inv());
                }
            }
            if (e instanceof net.minecraft.world.entity.LivingEntity le) l.add("health  " + num(le.getHealth()) + " / " + num(le.getMaxHealth()));
            if (e instanceof net.minecraft.world.entity.item.ItemEntity ie) {
                l.add("item  " + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(ie.getItem().getItem()) + " x" + ie.getItem().getCount());
            }
            if (worker != null && worker != e) l.add("distance  " + num(worker.distanceTo(e)) + " from worker");
            hover = new HoverInfo(l, e.getBoundingBox());
            return;
        }
        if (bh.getType() == net.minecraft.world.phys.HitResult.Type.MISS) return;
        net.minecraft.core.BlockPos p = bh.getBlockPos();
        if (!ClientData.isUnlocked(p.getX() + 0.5, p.getZ() + 0.5)) return;
        var st = mc.level.getBlockState(p);
        l.add(st.getBlock().getName().getString());
        l.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString());
        l.add("pos  " + p.getX() + ", " + p.getY() + ", " + p.getZ());
        for (var pr : st.getProperties()) l.add(pr.getName() + " = " + st.getValue(pr));
        if (worker != null) {
            double dist = Math.sqrt(worker.distanceToSqr(Vec3.atCenterOf(p)));
            l.add("distance  " + num(dist) + (dist <= 6.0 ? "  (in reach)" : "  (out of reach)"));
        }
        l.add("mine(" + p.getX() + ", " + p.getY() + ", " + p.getZ() + ")");
        var shape = st.getShape(mc.level, p);
        net.minecraft.world.phys.AABB box = shape.isEmpty() ? new net.minecraft.world.phys.AABB(p) : shape.bounds().move(p);
        hover = new HoverInfo(l, box);
    }

    /**
     * One physical-pixel-wide anti-aliased line (Xiaolin Wu, with proper end-point coverage so corners where lines meet
     * stay clean). Coordinates are physical pixels (GUI scale already applied).
     */
    private static void aaLine(GuiGraphicsExtractor g, double x1, double y1, double x2, double y2) {
        boolean steep = Math.abs(y2 - y1) > Math.abs(x2 - x1);
        if (steep) { double t = x1; x1 = y1; y1 = t; t = x2; x2 = y2; y2 = t; }
        if (x1 > x2) { double t = x1; x1 = x2; x2 = t; t = y1; y1 = y2; y2 = t; }
        double dx = x2 - x1, dy = y2 - y1;
        double grad = dx < 1e-9 ? 1.0 : dy / dx;
        // first end point
        double xend = Math.round(x1), yend = y1 + grad * (xend - x1);
        double xgap = 1 - frac(x1 + 0.5);
        int xp1 = (int) xend, yp1 = (int) Math.floor(yend);
        aaPlot(g, steep, xp1, yp1, (1 - frac(yend)) * xgap);
        aaPlot(g, steep, xp1, yp1 + 1, frac(yend) * xgap);
        double inter = yend + grad;
        // second end point
        xend = Math.round(x2);
        yend = y2 + grad * (xend - x2);
        xgap = frac(x2 + 0.5);
        int xp2 = (int) xend, yp2 = (int) Math.floor(yend);
        aaPlot(g, steep, xp2, yp2, (1 - frac(yend)) * xgap);
        aaPlot(g, steep, xp2, yp2 + 1, frac(yend) * xgap);
        for (int x = xp1 + 1; x < xp2; x++) {
            int yi = (int) Math.floor(inter);
            aaPlot(g, steep, x, yi, 1 - frac(inter));
            aaPlot(g, steep, x, yi + 1, frac(inter));
            inter += grad;
        }
    }

    private static double frac(double v) { return v - Math.floor(v); }

    private static void aaPlot(GuiGraphicsExtractor g, boolean steep, int x, int y, double cover) {
        int a = (int) Math.round(cover * 255);
        if (a < 8) return;
        int col = (a << 24) | 0xFFFFFF;
        if (steep) g.fill(y, x, y + 1, x + 1, col);
        else g.fill(x, y, x + 1, y + 1, col);
    }

    /** Thin white outline of the hovered box: the edges of the three faces that face the camera. */
    private void drawHoverBox(GuiGraphicsExtractor g) {
        if (hover == null) return;
        var b = hover.box();
        double[] f = AdminState.forward();
        double s = minecraft.getWindow().getGuiScale();
        double[][] c = new double[8][];
        for (int i = 0; i < 8; i++) {
            double[] p = AdminState.project((i & 1) == 0 ? b.minX : b.maxX, (i & 2) == 0 ? b.minY : b.maxY, (i & 4) == 0 ? b.minZ : b.maxZ, width, height);
            c[i] = new double[]{p[0] * s, p[1] * s};
        }
        g.pose().pushMatrix();
        g.pose().scale((float) (1.0 / s), (float) (1.0 / s)); // draw in real screen pixels instead of chunky GUI pixels
        boolean[][] drawn = new boolean[8][8];
        for (int axis = 0; axis < 3; axis++) {
            int bit = 1 << axis;
            int want = f[axis] < 0 ? bit : 0; // the face turned towards the camera
            for (int i = 0; i < 8; i++) {
                if ((i & bit) != want) continue;
                for (int k = 0; k < 3; k++) {
                    int j = i ^ (1 << k);
                    if (k == axis || j < i || drawn[i][j]) continue;
                    drawn[i][j] = true;
                    aaLine(g, c[i][0], c[i][1], c[j][0], c[j][1]);
                }
            }
        }
        g.pose().popMatrix();
    }

    /** x, y, w, h of a data tooltip anchored at the given cursor position (pinned ones get one extra hint line). */
    private int[] tipBounds(List<String> lines, int px, int py, boolean pin) {
        int w = 0;
        for (String l : lines) w = Math.max(w, font.width(l));
        if (pin) w = Math.max(w, font.width("click a line to copy its value"));
        w += 14;
        int h = (lines.size() + (pin ? 1 : 0)) * 11 + 8;
        int x = Math.min(px + 14, width - w - 4), y = py + 16;
        if (y + h > height - 4) y = Math.max(4, py - h - 8);
        return new int[]{x, y, w, h};
    }

    private int pinnedRow(double x, double y) {
        if (pinned == null || pinBounds == null) return -1;
        if (x < pinBounds[0] || x > pinBounds[0] + pinBounds[2]) return -1;
        int i = (int) Math.floor((y - (pinBounds[1] + 4)) / 11);
        return i >= 0 && i < pinned.lines().size() ? i : -1;
    }

    /** The part of a tooltip line worth pasting: "pos  1, 2, 3" gives "1, 2, 3", "facing = north" gives "north", ids and calls stay whole. */
    private static String copyValue(String line) {
        int k = line.indexOf("  ");
        if (k > 0) {
            String v = line.substring(k + 2).strip();
            int e = v.indexOf("  ");
            return e > 0 ? v.substring(0, e) : v;
        }
        k = line.indexOf(" = ");
        return k > 0 ? line.substring(k + 3).strip() : line;
    }

    private void drawHoverTip(GuiGraphicsExtractor g) {
        if (hover == null) return;
        boolean pin = pinned != null && hover == pinned;
        List<String> lines = hover.lines();
        int[] b = pin && pinBounds != null ? pinBounds : tipBounds(lines, mx, my, false);
        int x = b[0], y = b[1], w = b[2], h = b[3];
        Ui.rrect(g, x - 1, y - 1, w + 2, h + 2, 5, pin ? Ui.alpha(Ui.ACCENT, 0xB0) : 0x40FFFFFF);
        Ui.rrect(g, x, y, w, h, 4, 0xF2131318);
        int over = pin ? pinnedRow(mx, my) : -1;
        boolean fresh = System.currentTimeMillis() - copiedAt < 900;
        for (int i = 0; i < lines.size(); i++) {
            if (i == copiedRow && fresh && pin) Ui.rrect(g, x + 3, y + 4 + i * 11, w - 6, 11, 3, 0x6034D399);
            else if (i == over) Ui.rrect(g, x + 3, y + 4 + i * 11, w - 6, 11, 3, 0x30FFFFFF);
            g.text(font, lines.get(i), x + 7, y + 5 + i * 11, i == 0 ? 0xFFFFFFFF : (i == 1 ? Ui.FAINT : Ui.DIM), false);
        }
        if (pin) g.text(font, fresh && copiedRow >= 0 ? "copied!" : "click a line to copy its value", x + 7, y + 5 + lines.size() * 11,
                fresh && copiedRow >= 0 ? Ui.GREEN : Ui.FAINT, false);
    }

    private void drawTip(GuiGraphicsExtractor g) {
        if (tip == null) return;
        int tw = font.width(tip) + 12;
        int x = Math.min(mx + 10, width - tw - 4), y = my + 14;
        if (y + 16 > height) y = my - 20;
        Ui.rrect(g, x, y, tw, 15, 4, 0xF21E1E26);
        g.text(font, tip, x + 6, y + 4, Ui.TEXT, false);
    }

    private static String statusOf(NpcInfo n) {
        if (n.running()) {
            return switch (n.activity()) {
                case "goto" -> "WALKING";
                case "mine" -> "MINING";
                case "place" -> "PLACING";
                case "pillar" -> "PILLAR";
                case "jump" -> "JUMPING";
                case "deposit" -> "DEPOSIT";
                case "withdraw" -> "WITHDRAW";
                case "wait" -> "WAITING";
                default -> "RUNNING";
            };
        }
        return n.err().isEmpty() ? "IDLE" : "ERROR";
    }

    private static int statusColor(NpcInfo n) {
        if (n.running()) return n.activity().isEmpty() ? Ui.GREEN : Ui.AMBER;
        return n.err().isEmpty() ? Ui.DIM : Ui.RED;
    }

    // ================================================================ world overlay

    private void drawWorldOverlay(GuiGraphicsExtractor g) {
        float delta = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        // NPC boxes
        if (minecraft.level != null) {
            for (Entity e : minecraft.level.entitiesForRendering()) {
                if (!(e instanceof NpcEntity n)) continue;
                Vec3 p = n.getPosition(delta);
                double[] foot = AdminState.project(p.x, p.y, p.z, width, height);
                double[] head = AdminState.project(p.x, p.y + 1.9, p.z, width, height);
                int hh = (int) Math.abs(foot[1] - head[1]);
                int hw = Math.max(4, (int) (hh * 0.3));
                int x1 = (int) foot[0] - hw, x2 = (int) foot[0] + hw;
                int y1 = (int) head[1], y2 = (int) foot[1];
                boolean sel = n.getId() == ClientData.selected;
                hits.add(new Hit(n.getId(), x1, y1, x2, y2));
                NpcInfo info = null;
                for (NpcInfo i : ClientData.npcs) if (i.id() == n.getId()) info = i;
                if (info != null) {
                    String nm = info.name();
                    int cw = font.width(nm) + 22;
                    int cx = (int) foot[0] - cw / 2, cy = y1 - 17;
                    Ui.rrect(g, cx - 1, cy - 1, cw + 2, 15, 7, sel ? Ui.alpha(Ui.ACCENT, 0xB0) : 0x30FFFFFF);
                    Ui.rrect(g, cx, cy, cw, 13, 6, 0xF0131318);
                    g.fill(cx + 6, cy + 4, cx + 10, cy + 8, statusColor(info));
                    g.text(font, nm, cx + 14, cy + 3, Ui.TEXT, false);
                    if (!info.say().isEmpty()) {
                        List<String> bl = Ui.wrap(font, info.say(), 130);
                        if (bl.size() > 5) { bl = new ArrayList<>(bl.subList(0, 5)); bl.set(4, bl.get(4) + "..."); }
                        int bw2 = 0;
                        for (String s : bl) bw2 = Math.max(bw2, font.width(s));
                        bw2 += 14;
                        int bh2 = bl.size() * 10 + 10;
                        int bxx = (int) foot[0] - bw2 / 2, byy = cy - bh2 - 7;
                        Ui.rrect(g, bxx - 1, byy - 1, bw2 + 2, bh2 + 2, 7, 0x40000000);
                        Ui.rrect(g, bxx, byy, bw2, bh2, 6, 0xFFF6F6FA);
                        int tx2 = (int) foot[0];
                        g.fill(tx2 - 4, byy + bh2, tx2 + 4, byy + bh2 + 1, 0xFFF6F6FA);
                        g.fill(tx2 - 3, byy + bh2 + 1, tx2 + 3, byy + bh2 + 2, 0xFFF6F6FA);
                        g.fill(tx2 - 2, byy + bh2 + 2, tx2 + 2, byy + bh2 + 3, 0xFFF6F6FA);
                        g.fill(tx2 - 1, byy + bh2 + 3, tx2 + 1, byy + bh2 + 4, 0xFFF6F6FA);
                        for (int li = 0; li < bl.size(); li++) g.text(font, bl.get(li), bxx + 7, byy + 5 + li * 10, 0xFF17171E, false);
                    }
                }
            }
        }
    }

    // ================================================================ top bar

    private void drawTopBar(GuiGraphicsExtractor g) {
        int nw = ClientData.npcs.size();
        String chunks = ClientData.lockActive ? ClientData.chunks.size() + (ClientData.chunks.size() == 1 ? " chunk" : " chunks") : "all chunks";
        String s = nw + (nw == 1 ? " worker" : " workers") + "   \u00b7   " + chunks + "   \u00b7   Y " + (int) AdminState.fy;
        int pw = 30 + font.width("Minecraft.py") + 14 + font.width(s) + 12, ph = 24;
        int px = (leftW + dockX - M) / 2 - pw / 2;
        px = Math.max(leftW, px);
        if (px + pw > dockX - M) return;
        Ui.card(g, px, M, pw, ph);
        Ui.rrect(g, px + 8, M + 6, 12, 12, 3, Ui.ACCENT);
        g.fill(px + 12, M + 10, px + 16, M + 14, 0xFF131318);
        g.text(font, "Minecraft.py", px + 27, M + 8, 0xFFFFFFFF, false);
        g.text(font, s, px + 27 + font.width("Minecraft.py") + 14, M + 8, Ui.DIM, false);
    }

    // ================================================================ roster

    private static final int CARD_H = 54;

    private int rosterTop() { return M + 38; }

    private int rosterBottom() { return leftVis() ? filesY - 14 : height - M - 8; }

    private NpcInfo rosterAt(double x, double y) {
        if (!rosterOpen || x < M + 6 || x > M + cardL - 6 || y < rosterTop() || y >= rosterBottom()) return null;
        int idx = rosterScroll + (int) ((y - rosterTop()) / CARD_H);
        if (idx >= 0 && idx < ClientData.npcs.size()) return ClientData.npcs.get(idx);
        return null;
    }

    private void drawRoster(GuiGraphicsExtractor g) {
        int cx = M, cy = M, cw = cardL, ch = 44 + Math.round((filesY - 6 - M - 44) * smooth(leftAnim));
        Ui.card(g, cx, cy, cw, ch);
        if (!leftVis()) {
            // collapsed: a small tab with a people icon, the worker count and an expand chevron
            boolean hv = Ui.in(mx, my, cx, cy, cw, ch);
            if (hv) { Ui.rrect(g, cx + 3, cy + 3, cw - 6, ch - 6, 6, 0x20FFFFFF); tip = "Show workers"; }
            Ui.rrect(g, cx + 12, cy + 9, 6, 6, 3, Ui.TEXT);
            Ui.rrect(g, cx + 9, cy + 17, 12, 6, 3, Ui.TEXT);
            String n = String.valueOf(ClientData.npcs.size());
            g.text(font, n, cx + 15 - font.width(n) / 2 + 12, cy + 12, Ui.DIM, false);
            g.text(font, ">", cx + cw / 2 - 2, cy + 30, Ui.DIM, false);
            btns.add(new Btn(cx, cy, cw, ch, () -> rosterOpen = true));
            return;
        }
        g.text(font, "Workers", cx + 12, cy + 12, Ui.TEXT, false);
        if (ClientData.restricted()) g.text(font, ClientData.npcs.size() + "/" + ClientData.prog.workerLimit, cx + 12 + font.width("Workers") + 6, cy + 12, Ui.FAINT, false);
        button(g, cx + cw - 46, cy + 8, 22, 18, "+", Ui.GREEN, true, true, this::spawn);
        collapseBtn(g, cx + cw - 20, cy + 10, 0, "Collapse", () -> rosterOpen = false);
        if (Ui.in(mx, my, cx + cw - 46, cy + 8, 22, 18)) tip = "Spawn a worker";
        List<NpcInfo> list = ClientData.npcs;
        int cap = Math.max(1, (rosterBottom() - rosterTop()) / CARD_H);
        rosterScroll = Math.max(0, Math.min(rosterScroll, Math.max(0, list.size() - cap)));
        if (list.isEmpty()) {
            g.text(font, "No workers yet", cx + 12, cy + 48, Ui.DIM, false);
            g.text(font, "Press + to spawn one", cx + 12, cy + 60, Ui.FAINT, false);
        }
        g.enableScissor(cx, rosterTop(), cx + cw, rosterBottom());
        int y = rosterTop();
        for (int i = rosterScroll; i < Math.min(list.size(), rosterScroll + cap + 1); i++, y += CARD_H) {
            NpcInfo n = list.get(i);
            boolean sel = n.id() == ClientData.selected;
            int x0 = cx + 6, w = cw - 12, h = CARD_H - 4;
            boolean hover = Ui.in(mx, my, x0, y, w, h) && my < rosterBottom();
            Ui.rrect(g, x0, y, w, h, 6, sel ? Ui.alpha(Ui.ACCENT, 0x40) : (hover ? 0xFF1E1E26 : 0xFF18181F));
            int av = AVATARS[Math.floorMod(n.name().hashCode(), AVATARS.length)];
            Ui.rrect(g, x0 + 6, y + 7, 22, 22, 6, av);
            String ini = n.name().isEmpty() ? "?" : n.name().substring(0, 1).toUpperCase();
            g.text(font, ini, x0 + 17 - font.width(ini) / 2, y + 14, 0xFF0B0B0F, false);
            int sc = statusColor(n);
            final int nid = n.id();
            boolean armed = removeArm == nid && System.currentTimeMillis() - removeArmAt < 2500;
            boolean on = AdminState.followId == nid;
            boolean showBtns = sel || hover || on || armed;
            // action buttons: a column of [view] [inventory] [remove], shown on hover / selection
            int bcw = 22, bch = 14, bcx = x0 + w - 6 - bcw;
            int tx = x0 + 34;
            int nameW = (showBtns ? bcx - 4 : x0 + w - 6) - tx;
            if (renWorker == nid) drawRenameBox(g, tx - 3, y + 3, nameW + 3, 13);
            else g.text(font, Ui.fit(font, n.name(), nameW), tx, y + 6, Ui.TEXT, false);
            g.fill(tx, y + 20, tx + 4, y + 24, sc);
            g.text(font, Ui.fit(font, statusOf(n), nameW - 8), tx + 8, y + 18, sc, false);
            if (n.running() && n.line() > 0) {
                // the line of code this worker is executing right now
                ClientData.Doc rd = ClientData.DOCS.get(nid);
                if (rd == null && ClientData.REQUESTED.add(nid)) {
                    JsonObject ro = new JsonObject();
                    ro.addProperty("t", "get_script");
                    ro.addProperty("id", nid);
                    ro.addProperty("name", scriptNameOf(n));
                    AdminState.send(ro);
                }
                String src = rd != null && rd.name.equals(n.script()) ? rd.editor.lineText(n.line()) : "";
                int stripW = showBtns ? w - 12 - 28 : w - 12;
                Ui.rrect(g, x0 + 6, y + 34, stripW, 12, 3, 0xFF101015);
                String ln = n.line() + "  ";
                g.text(font, ln, x0 + 10, y + 36, Ui.ACCENT, false);
                g.text(font, font.plainSubstrByWidth(src, stripW - 12 - font.width(ln)), x0 + 10 + font.width(ln), y + 36, Ui.DIM, false);
            }
            if (showBtns && my < rosterBottom()) {
                int vy = y + 2, iy = y + 17, ry = y + 32;
                // view through the worker's eyes
                boolean vh = Ui.in(mx, my, bcx, vy, bcw, bch);
                int vbg = on ? Ui.alpha(Ui.ACCENT, 0x55) : (vh ? 0xFF34343F : 0xFF262630);
                Ui.rrect(g, bcx, vy, bcw, bch, 4, vbg);
                drawEye(g, bcx + 2, vy + 1, on ? Ui.ACCENT : (vh ? Ui.TEXT : Ui.DIM), on ? 0xFF1A2A3A : vbg);
                if (vh) tip = on ? "Leave worker view" : "View through this worker's eyes";
                btns.add(new Btn(bcx, vy, bcw, bch, () -> {
                    if (AdminState.followId == nid) AdminState.followId = -1;
                    else { AdminState.followId = nid; ClientData.selected = nid; editorFocused = false; }
                }));
                // inventory (read-only)
                boolean ih = Ui.in(mx, my, bcx, iy, bcw, bch);
                Ui.rrect(g, bcx, iy, bcw, bch, 4, ih ? 0xFF34343F : 0xFF262630);
                int ic = ih ? Ui.TEXT : Ui.DIM;
                g.fill(bcx + 5, iy + 4, bcx + 17, iy + 5, ic);      // lid
                g.fill(bcx + 5, iy + 4, bcx + 6, iy + 11, ic);
                g.fill(bcx + 16, iy + 4, bcx + 17, iy + 11, ic);
                g.fill(bcx + 5, iy + 10, bcx + 17, iy + 11, ic);
                g.fill(bcx + 5, iy + 7, bcx + 17, iy + 8, ic);      // seam
                g.fill(bcx + 10, iy + 6, bcx + 12, iy + 9, ic);     // latch
                if (ih) tip = "View inventory";
                btns.add(new Btn(bcx, iy, bcw, bch, () -> openInventory(nid)));
                // remove (two clicks)
                boolean rh = Ui.in(mx, my, bcx, ry, bcw, bch);
                Ui.rrect(g, bcx, ry, bcw, bch, 4, armed ? Ui.RED : (rh ? 0xFF4A2A30 : 0xFF262630));
                int xc = armed ? 0xFF0C0C10 : (rh ? Ui.RED : Ui.DIM);
                if (armed) {
                    g.text(font, "!", bcx + bcw / 2 - font.width("!") / 2, ry + 3, xc, false);
                } else {
                    for (int k = 0; k < 6; k++) {
                        g.fill(bcx + 8 + k, ry + 4 + k, bcx + 9 + k, ry + 5 + k, xc);
                        g.fill(bcx + 8 + k, ry + 9 - k, bcx + 9 + k, ry + 10 - k, xc);
                    }
                }
                if (rh) tip = armed ? "Click again to remove" : "Remove worker";
                btns.add(new Btn(bcx, ry, bcw, bch, () -> {
                    long now = System.currentTimeMillis();
                    if (removeArm == nid && now - removeArmAt < 2500) {
                        JsonObject ro = new JsonObject();
                        ro.addProperty("t", "remove");
                        ro.addProperty("id", nid);
                        AdminState.send(ro);
                        removeArm = -1;
                        if (AdminState.followId == nid) AdminState.followId = -1;
                    } else {
                        removeArm = nid;
                        removeArmAt = now;
                    }
                }));
            }
        }
        g.disableScissor();
        if (list.size() > cap) {
            int th = Math.max(10, (rosterBottom() - rosterTop()) * cap / list.size());
            scrollBar(g, cx + cw - 5, rosterTop(), rosterBottom() - rosterTop(), th, list.size() - cap, rosterScroll, v -> rosterScroll = v);
        }
    }

    // ================================================================ dock (editor / docs)

    private void drawDockTab(GuiGraphicsExtractor g, NpcInfo sel) {
        int cx = dockX, cy = edY, cw = dockW, ch = edH;
        Ui.card(g, cx, cy, cw, ch);
        if (Ui.in(mx, my, cx, cy, cw, ch)) { Ui.rrect(g, cx + 3, cy + 3, cw - 6, ch - 6, 6, 0x20FFFFFF); tip = "Show editor"; }
        g.text(font, "<>", cx + cw / 2 - font.width("<>") / 2, cy + 12, Ui.TEXT, false);
        g.text(font, "<", cx + cw / 2 - 2, cy + 30, Ui.DIM, false);
        btns.add(new Btn(cx, cy, cw, ch, () -> dockOpen = true));
    }

    private void drawDock(GuiGraphicsExtractor g, NpcInfo sel) {
        Ui.card(g, dockX, edY, dockW, edH);
        Doc doc = currentDoc();
        boolean ready = sel != null && doc != null;
        int bh = 18, by = edY + 8, bw = 26;
        collapseBtn(g, dockX + 10, by + 3, 1, "Collapse", () -> { dockOpen = false; editorFocused = false; });
        int bx = dockX + dockW - 8 - bw;
        symButton(g, bx, by, bw, bh, 3, Ui.PURPLE, docsOpen, true, docsOpen ? "Back to code (F1)" : "API docs (F1)", () -> docsOpen = !docsOpen);
        bx -= bw + 4;
        symButton(g, bx, by, bw, bh, 2, Ui.ACCENT, false, ready, "Save (Ctrl+S)", this::saveCurrent);
        bx -= bw + 4;
        symButton(g, bx, by, bw, bh, 1, Ui.RED, true, sel != null && sel.running(), "Stop (Shift+F5)", () -> sendSelected("stop"));
        bx -= bw + 4;
        symButton(g, bx, by, bw, bh, 0, Ui.GREEN, true, ready && doc.name.startsWith("workers/"), "Run (Ctrl+Enter)", this::runSelected);
        bx += 0;
        String title = sel == null ? "No worker selected" : (doc == null ? "Loading..." : (doc.name.contains("/") ? doc.name.substring(doc.name.indexOf('/') + 1) : doc.name) + ".py");
        String shown = bx - dockX - 56 < 36 ? "" : Ui.fit(font, title, bx - dockX - 56);
        g.text(font, shown, dockX + 38, edY + 13, doc != null ? Ui.TEXT : Ui.DIM, false);
        if (doc != null && doc.editor.dirty) Ui.rrect(g, dockX + 38 + font.width(shown) + 5, edY + 14, 5, 5, 2, Ui.AMBER);
        if (doc != null && !doc.lastBy.isEmpty() && System.currentTimeMillis() - doc.lastByAt < 8000) {
            String who = Ui.fit(font, doc.lastBy, 70) + " edited";
            int cxp = dockX + 38 + font.width(shown) + 16;
            if (cxp + font.width(who) + 12 < bx - 4) Ui.chip(g, font, cxp, edY + 11, who, Ui.PURPLE);
        }

        int ex = dockX + 6, ey = edY + 34, ew = dockW - 12, wh = edH - 34 - 24;
        Ui.well(g, ex, ey, ew, wh);
        if (docsOpen) {
            drawDocs(g, ex, ey, ew, wh);
        } else if (sel == null) {
            String a = "No worker selected";
            g.text(font, a, ex + (ew - font.width(a)) / 2, ey + wh / 2 - 12, Ui.DIM, false);
            String b = ClientData.npcs.isEmpty() ? "Spawn a worker, then write its script here." : "Click a worker in the world or the list.";
            g.text(font, b, ex + (ew - font.width(b)) / 2, ey + wh / 2 + 2, Ui.FAINT, false);
        } else if (doc == null) {
            String a = "Loading script...";
            g.text(font, a, ex + (ew - font.width(a)) / 2, ey + wh / 2 - 4, Ui.DIM, false);
        } else {
            boolean mine = doc.name.equals(sel.script());
            int runLine = !mine ? 0 : (sel.running() ? sel.line() : sel.last());
            doc.editor.flash = mine ? ClientData.FLASH.getOrDefault(sel.id(), java.util.Map.of()) : java.util.Map.of();
            int errLine = !sel.running() ? sel.errLine() : 0;
            doc.editor.render(g, font, ex + 2, ey + 2, ew - 4, wh - 4, editorFocused, runLine, errLine, sel.err());
            if (editorFocused) g.outline(ex, ey, ew, wh, Ui.alpha(Ui.ACCENT, 0xA0));
        }
        int sy = ey + wh + 8;
        if (doc != null && !docsOpen && sel != null) {
            g.text(font, editorFocused ? "Ln " + doc.editor.cursorRow() + ", Col " + doc.editor.cursorCol() : "Click to type", dockX + 12, sy, editorFocused ? Ui.FAINT : Ui.DIM, false);
            String diag = doc.editor.diagnostic();
            String msg;
            int mc;
            if (diag != null) { msg = "Line " + doc.editor.diagnosticLine() + ": " + diag; mc = Ui.RED; }
            else if (!sel.running() && !sel.err().isEmpty()) { msg = "Line " + sel.errLine() + ": " + sel.err(); mc = Ui.RED; }
            else if (sel.running()) { msg = "Running - line " + sel.line(); mc = Ui.GREEN; }
            else { msg = "No problems"; mc = Ui.GREEN; }
            int lx = dockX + 12 + font.width("Ln 000, Col 000") + 8;
            String sm = font.plainSubstrByWidth(msg, dockX + dockW - 12 - lx - 10);
            g.fill(lx, sy + 2, lx + 4, sy + 6, mc);
            g.text(font, sm, lx + 8, sy, mc == Ui.RED ? 0xFFE08888 : Ui.DIM, false);
        } else if (docsOpen) {
            g.text(font, Ui.fit(font, "Click an entry to insert it into your script", dockW - 24), dockX + 12, sy, Ui.FAINT, false);
        }
    }

    private record DocRow(int kind, String text, ApiSpec.Api api, int color, String desc) {
        DocRow(int kind, String text, ApiSpec.Api api, int color) { this(kind, text, api, color, null); }
        DocRow withDesc(String d) { return new DocRow(kind, text, api, color, d); }
    }

    private List<DocRow> docRows(int width) {
        List<DocRow> rows = new ArrayList<>();
        String q = docFilter.toLowerCase().trim();
        boolean filtering = !q.isEmpty();
        rows.add(new DocRow(0, "MINECRAFT.PY API", null, Ui.ACCENT));
        java.util.Map<String, List<ApiSpec.Api>> byCat = new java.util.LinkedHashMap<>();
        for (ApiSpec.Api a : ApiSpec.ALL) {
            if (filtering && !(a.name.toLowerCase().contains(q) || a.doc.toLowerCase().contains(q) || a.category.toLowerCase().contains(q))) continue;
            byCat.computeIfAbsent(a.category, k -> new ArrayList<>()).add(a);
        }
        for (var ce : byCat.entrySet()) {
            rows.add(new DocRow(6, ce.getKey().toUpperCase(), null, 0, String.valueOf(ce.getValue().size())));
            if (filtering || docOpen.contains(ce.getKey().toUpperCase())) for (ApiSpec.Api a : ce.getValue()) rows.add(new DocRow(2, "", a, 0));
        }
        if (!filtering) {
            rows.add(new DocRow(0, "MINECRAFT.PY NOTES", null, Ui.ACCENT));
            String[] tips = {
                    "Failed actions raise NpcError. Catch it:  try: ... except NpcError as e: print(e)",
                    "Scripts run in slices (600 steps per tick), so even `while True:` never freezes the game.",
                    "Only unlocked chunks can be seen or worked in. Targets outside raise NpcError (\"that area is locked\").",
                    "Other scripts can be imported by name: import tools. Worker scripts live in their own folder.",
            };
            for (String t : tips) rows.add(new DocRow(3, t, null, Ui.TEXT));
        }
        rows.add(new DocRow(0, "PYTHON SYNTAX", null, Ui.PURPLE));
        if (!filtering) rows.add(new DocRow(3, "Minecraft.py looks and feels like Python but runs on its own interpreter - no Python install needed. These are the standard parts it supports.", null, Ui.DIM));
        String[][] py = {
                {"STATEMENTS", null},
                {"if / elif / else", "Conditional branches. Indentation makes blocks."},
                {"while cond:", "Loop while a condition holds. break and continue work."},
                {"for x in iterable:", "Loop over a list, tuple, dict, string or range(n)."},
                {"def name(a, b=1):", "Define a function; return gives a value. Supports keyword arguments."},
                {"lambda x: x * 2", "A small anonymous function."},
                {"try / except / finally", "Handle errors: except NpcError as e. raise throws one."},
                {"import name / from name import x", "Load another script, or math / random."},
                {"global x", "Assign to a variable of the outer scope inside a function."},
                {"pass", "Do nothing (an empty block)."},
                {"OPERATORS", null},
                {"+ - * / // % **", "Arithmetic. / is true division, // floors, ** is power."},
                {"== != < <= > >=", "Comparison; chains such as 0 < x < 10 work."},
                {"and  or  not", "Boolean logic."},
                {"in  not in  is  is not", "Membership and identity tests."},
                {"x if cond else y", "Conditional expression."},
                {"+=  -=  *=  /=", "Augmented assignment."},
                {"VALUES", null},
                {"int  float  str  bool  None", "Numbers, text (\"..\" or '..'), True / False, None."},
                {"[1, 2]  (1, 2)  {\"a\": 1}", "list, tuple and dict literals; a[i], a[1:3] and a[-1] index and slice."},
                {"f\"x = {x:.1f}\"", "f-strings with format specs."},
                {"[x * 2 for x in a if x > 0]", "List comprehensions."},
                {"a, b = b, a", "Tuple unpacking."},
                {"BUILT-IN FUNCTIONS", null},
                {"print  len  range  repr", "print(...) writes to the console."},
                {"str  int  float  bool  list  tuple  dict", "Convert between types."},
                {"abs  min  max  sum  round  pow  divmod", "Number helpers."},
                {"sorted  reversed  enumerate  zip", "Work with sequences; sorted takes key= and reverse=."},
                {"any  all  isinstance  type  ord  chr", "Checks and character codes."},
                {"STRING METHODS", null},
                {"upper lower title capitalize strip lstrip rstrip", "Change case and trim."},
                {"split splitlines join replace format zfill", "Split, join and replace."},
                {"startswith endswith find index count", "Search a string."},
                {"isdigit isalpha ljust rjust center", "Test and pad."},
                {"LIST METHODS", null},
                {"append extend insert pop remove", "Add and remove items."},
                {"index count sort reverse copy clear", "Search and reorder."},
                {"DICT METHODS", null},
                {"get keys values items", "Read a dict."},
                {"pop update setdefault copy clear", "Change a dict."},
                {"MODULES", null},
                {"import math", "sqrt sin cos tan atan atan2 exp log log10 floor ceil hypot pow fabs, pi, e, inf."},
                {"import random", "random randint uniform choice shuffle."},
        };
        java.util.LinkedHashMap<String, List<String[]>> pySec = new java.util.LinkedHashMap<>();
        String curSec = "";
        for (String[] r : py) {
            if (r[1] == null) { curSec = r[0]; pySec.put(curSec, new ArrayList<>()); continue; }
            if (filtering && !(r[0].toLowerCase().contains(q) || r[1].toLowerCase().contains(q) || curSec.toLowerCase().contains(q))) continue;
            pySec.get(curSec).add(r);
        }
        for (var pe : pySec.entrySet()) {
            if (filtering && pe.getValue().isEmpty()) continue;
            rows.add(new DocRow(6, pe.getKey(), null, 0, String.valueOf(pe.getValue().size())));
            if (filtering || docOpen.contains(pe.getKey())) for (String[] r : pe.getValue()) rows.add(new DocRow(5, r[0], null, 0).withDesc(r[1]));
        }
        if (filtering) {
            if (byCat.isEmpty() && pySec.values().stream().allMatch(List::isEmpty)) rows.add(new DocRow(3, "No matches for \"" + docFilter + "\"", null, Ui.DIM));
            return rows;
        }
        rows.add(new DocRow(0, "EXAMPLE", null, Ui.ACCENT));
        String[] code = {
                "x, y, z = pos()",
                "for i in range(1, 9):",
                "    try:",
                "        mine(x + i, y, z)",
                "        goto(x + i, y, z)",
                "    except NpcError as e:",
                "        print(\"stuck:\", e)",
                "        break",
        };
        for (String c : code) rows.add(new DocRow(4, c, null, 0));
        return rows;
    }

    private void drawDocs(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        // search box
        int sx = x + 6, sy = y + 4, sw = w - 12, sh = 14;
        if (docFilterFocused) Ui.rrect(g, sx - 1, sy - 1, sw + 2, sh + 2, 5, Ui.ACCENT);
        Ui.rrect(g, sx, sy, sw, sh, 4, docFilterFocused ? 0xFF14141A : 0xFF18181F);
        String shownQ = docFilter;
        while (shownQ.length() > 1 && font.width(shownQ) > sw - 24) shownQ = shownQ.substring(1);
        if (!docFilter.isEmpty() || docFilterFocused) g.text(font, shownQ, sx + 5, sy + 3, Ui.TEXT, false);
        else g.text(font, "Search docs...", sx + 5, sy + 3, Ui.FAINT, false);
        if (docFilterFocused && (System.currentTimeMillis() / 500) % 2 == 0) g.fill(sx + 5 + font.width(shownQ), sy + 2, sx + 6 + font.width(shownQ), sy + sh - 2, Ui.TEXT);
        docSearchBox = new int[]{sx, sy, sw, sh};
        docSearchClear = null;
        if (!docFilter.isEmpty()) {
            boolean xh = Ui.in(mx, my, sx + sw - 13, sy + 1, 12, sh - 2);
            g.text(font, "x", sx + sw - 10, sy + 3, xh ? Ui.RED : Ui.FAINT, false);
            docSearchClear = new int[]{sx + sw - 13, sy + 1, 12, sh - 2};
        }
        y += 22;
        h -= 22;
        
        List<DocRow> rows = docRows(w);
        int pad = 8, inner = w - pad * 2 - 6;
        // measure
        int total = 4;
        List<Integer> heights = new ArrayList<>();
        for (DocRow r : rows) {
            int rh;
            switch (r.kind()) {
                case 0 -> rh = 18;
                case 1 -> rh = 13;
                case 2 -> rh = 13 + Ui.wrap(font, r.api().doc, inner - 8).size() * 10 + 6;
                case 3 -> rh = Ui.wrap(font, r.text(), inner).size() * 10 + 4;
                case 6 -> rh = 16;
                case 5 -> rh = 12 + Ui.wrap(font, r.desc(), inner - 8).size() * 10 + 4;
                default -> rh = 10;
            }
            heights.add(rh);
            total += rh;
        }
        docsScroll = Math.max(0, Math.min(docsScroll, Math.max(0, total - h + 6)));
        g.enableScissor(x, y, x + w, y + h);
        int cy = y + 4 - docsScroll;
        for (int i = 0; i < rows.size(); i++) {
            DocRow r = rows.get(i);
            int rh = heights.get(i);
            if (cy + rh >= y && cy <= y + h) {
                switch (r.kind()) {
                    case 0 -> {
                        g.text(font, r.text(), x + pad, cy + 7, r.color(), false);
                        g.fill(x + pad, cy + 16, x + w - pad - 6, cy + 17, Ui.EDGE);
                    }
                    case 1 -> g.text(font, r.text(), x + pad, cy + 3, Ui.FAINT, false);
                    case 2 -> {
                        ApiSpec.Api a = r.api();
                        boolean hover = Ui.in(mx, my, x + pad - 3, cy, inner + 6, rh - 2) && my >= y && my < y + h;
                        if (hover) {
                            g.fill(x + pad - 3, cy, x + pad + inner + 3, cy + rh - 2, 0x2238BDF8);
                            g.outline(x + pad - 3, cy, inner + 6, rh - 2, Ui.alpha(Ui.ACCENT, 0x80));
                        }
                        int tx = x + pad;

                        boolean locked = ClientData.apiLocked(a.name);
                        String badge = locked ? "LOCKED" : a.timed ? "TAKES TIME" : null;
                        int sigW = inner - (badge != null ? font.width(badge) + 12 : 0);
                        g.text(font, a.name, tx, cy + 2, 0xFF4EC9B0, false);
                        tx += font.width(a.name);
                        StringBuilder ps = new StringBuilder("(");
                        for (int k = 0; k < a.params.size(); k++) {
                            if (k > 0) ps.append(", ");
                            ps.append(a.params.get(k).name());
                            if (a.params.get(k).optional()) ps.append("?");
                        }
                        ps.append(")");
                        String pstr = Ui.fit(font, ps.toString(), Math.max(20, x + pad + sigW - tx));
                        g.text(font, pstr, tx, cy + 2, Ui.TEXT, false);
                        tx += font.width(pstr);
                        String rs = " -> " + a.returns;
                        if (tx + font.width(rs) <= x + pad + sigW) g.text(font, rs, tx, cy + 2, Ui.FAINT, false);
                        if (badge != null) {
                            int bc = locked ? Ui.RED : Ui.AMBER;
                            int tw = font.width(badge) + 6;
                            g.fill(x + w - pad - 6 - tw, cy + 1, x + w - pad - 6, cy + 11, Ui.alpha(bc, 0x28));
                            g.text(font, badge, x + w - pad - 3 - tw, cy + 2, bc, false);
                        }
                        List<String> dl = Ui.wrap(font, a.doc, inner - 8);
                        for (int k = 0; k < dl.size(); k++) g.text(font, dl.get(k), x + pad + 4, cy + 13 + k * 10, Ui.DIM, false);
                        docHits.add(new DocHit(x + pad - 3, cy, inner + 6, rh - 2, a));
                    }
                    case 6 -> {
                        boolean fo = docFilter.trim().isEmpty() ? docOpen.contains(r.text()) : true;
                        boolean hv = Ui.in(mx, my, x + pad - 3, cy, inner + 6, rh - 1) && my >= y && my < y + h;
                        if (hv) Ui.rrect(g, x + pad - 3, cy, inner + 6, rh - 1, 4, 0xFF1E1E26);
                        g.text(font, (fo ? "v " : "> ") + r.text(), x + pad, cy + 4, hv ? Ui.TEXT : Ui.DIM, false);
                        String cnt = r.desc();
                        g.text(font, cnt, x + pad + inner - font.width(cnt), cy + 4, Ui.FAINT, false);
                        if (docFilter.trim().isEmpty() && cy >= y - 4 && cy + rh <= y + h + 4) folderHits.add(new FolderHit(x + pad - 3, Math.max(cy, y), inner + 6, rh - 1, r.text()));
                    }
                    case 5 -> {
                        g.text(font, font.plainSubstrByWidth(r.text(), inner), x + pad, cy + 2, 0xFF4EC9B0, false);
                        List<String> dl = Ui.wrap(font, r.desc(), inner - 8);
                        for (int k = 0; k < dl.size(); k++) g.text(font, dl.get(k), x + pad + 4, cy + 13 + k * 10, Ui.DIM, false);
                    }
                    case 3 -> {
                        List<String> wl = Ui.wrap(font, r.text(), inner);
                        for (int k = 0; k < wl.size(); k++) g.text(font, wl.get(k), x + pad, cy + 2 + k * 10, 0xFFC4CAD8, false);
                    }
                    default -> {
                        g.fill(x + pad - 2, cy, x + w - pad - 4, cy + 10, 0xFF0A0D13);
                        g.text(font, r.text(), x + pad + 2, cy + 1, 0xFFB8C0D4, false);
                    }
                }
            }
            cy += rh;
        }
        g.disableScissor();
        if (total > h) {
            int th = Math.max(14, h * h / total);
            scrollBar(g, x + w - 5, y, h, th, total - h, docsScroll, v -> docsScroll = v);
        }
    }

    // ================================================================ console

    private void toggleStopOnError() {
        AdminState.stopOnError = !AdminState.stopOnError;
        sendOptions();
    }

    private void sendOptions() {
        JsonObject o = new JsonObject();
        o.addProperty("t", "opt");
        o.addProperty("stopOnError", AdminState.stopOnError);
        AdminState.send(o);
    }

    private void drawConsole(GuiGraphicsExtractor g, NpcInfo sel) {
        Ui.card(g, dockX, conY, dockW, conH);
        collapseBtn(g, dockX + 10, conY + 8, consoleOpen ? 3 : 2, consoleOpen ? "Collapse console" : "Expand console", () -> consoleOpen = !consoleOpen);
        g.text(font, "Console", dockX + 38, conY + 10, Ui.TEXT, false);
        if (sel != null) Ui.chip(g, font, dockX + 38 + font.width("Console") + 8, conY + 8, sel.name(), statusColor(sel));
        int chipEnd = dockX + 38 + font.width("Console") + 8 + (sel == null ? 0 : font.width(sel.name()) + 16);
        if (dockX + dockW - 100 > chipEnd + 4) {
            button(g, dockX + dockW - 100, conY + 6, 44, 16, "Halt", Ui.GREEN, AdminState.stopOnError, true, this::toggleStopOnError);
            if (Ui.in(mx, my, dockX + dockW - 100, conY + 6, 44, 16)) tip = "NpcErrors stop the script: " + (AdminState.stopOnError ? "ON" : "OFF") + " (click to toggle)";
        }
        Deque<String> log = sel == null ? null : ClientData.LOGS.get(sel.id());
        button(g, dockX + dockW - 52, conY + 6, 44, 16, "Clear", Ui.DIM, false, log != null && !log.isEmpty(), () -> {
            if (log != null) log.clear();
            consoleScroll = 0;
        });
        if (conH < 44) return;
        int top = conY + 28, bottom = conY + conH - 8;
        int tx = dockX + 14;
        int inner = dockW - 30;
        if (log == null || log.isEmpty()) {
            String hint = sel == null ? "Select a worker to see its output." : "Output of print() and errors appear here.";
            g.text(font, hint, tx, top + 2, Ui.FAINT, false);
            return;
        }
        record Row(String text, int color, int line) {}
        List<Row> rows = new ArrayList<>();
        List<String> all = new ArrayList<>(log);
        for (String l : all.subList(Math.max(0, all.size() - 100), all.size())) {
            int color = Ui.TEXT;
            if (l.startsWith("!")) color = 0xFFFF8F8F;
            else if (l.startsWith(">")) color = 0xFF8EA4D8;
            else if (l.startsWith("[say]")) color = Ui.AMBER;
            int ref = 0;
            Matcher m = LINE_REF.matcher(l);
            if (l.startsWith("!") && m.find()) ref = Integer.parseInt(m.group(1));
            List<String> wrapped = Ui.wrap(font, l, inner);
            for (int k = 0; k < wrapped.size(); k++) rows.add(new Row((k > 0 ? "  " : "") + wrapped.get(k), color, k == 0 ? ref : 0));
        }
        int cap = Math.max(1, (bottom - top) / 10);
        consoleScroll = Math.max(0, Math.min(consoleScroll, Math.max(0, rows.size() - cap)));
        int endIdx = rows.size() - consoleScroll;
        int startIdx = Math.max(0, endIdx - cap);
        g.enableScissor(dockX + 6, top, dockX + dockW - 6, bottom);
        int y = bottom - (endIdx - startIdx) * 10;
        for (int i = startIdx; i < endIdx; i++, y += 10) {
            Row r = rows.get(i);
            boolean hover = r.line() > 0 && Ui.in(mx, my, dockX + 8, y, dockW - 16, 10);
            if (hover) Ui.rrect(g, dockX + 8, y - 1, dockW - 16, 11, 3, 0x30FF7070);
            g.text(font, r.text(), tx, y + 1, r.color(), false);
            consoleHits.add(new ConsoleHit(y, r.line()));
        }
        g.disableScissor();
        if (rows.size() > cap) {
            int th = Math.max(10, (bottom - top) * cap / rows.size());
            final int rng = rows.size() - cap;
            scrollBar(g, dockX + dockW - 9, top, bottom - top, th, rng, rng - consoleScroll, v -> consoleScroll = rng - v);
        }
    }

    // ================================================================ hints & onboarding

    private boolean handsSynced, npcWasSwinging;

    /** Feeds the followed worker's held item and swings into the local player, so vanilla's own first-person hand renderer draws them. */
    private void syncHands() {
        var p = minecraft.player;
        if (p == null) return;
        if (AdminState.followId >= 0 && minecraft.level != null && minecraft.level.getEntity(AdminState.followId) instanceof net.minecraft.world.entity.LivingEntity npc) {
            var held = npc.getMainHandItem();
            if (!net.minecraft.world.item.ItemStack.matches(p.getMainHandItem(), held)) p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, held.copy());
            boolean sw = npc.isSwinging();
            if (sw && !p.isSwinging()) p.swing(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
            npcWasSwinging = sw;
            p.firstPersonHandsAndItems().tick(p);   // vanilla skips this for spectators, which would leave the hand lowered out of view
            if (minecraft.options.getCameraType() != net.minecraft.client.CameraType.FIRST_PERSON) minecraft.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
            handsSynced = true;
        } else if (handsSynced) {
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, net.minecraft.world.item.ItemStack.EMPTY);
            if (AdminState.active) minecraft.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
            handsSynced = false;
            npcWasSwinging = false;
        }
    }
    /** Small isometric compass in the bottom-left of the world view: N/E/S/W around a faint ground ring, turning with the camera. */
    private void drawCompass(GuiGraphicsExtractor g) {
        int cx = leftW + M + 26, cy = height - M - 18;
        double ox = AdminState.fx, oy = AdminState.fy, oz = AdminState.fz;
        double[] p0 = AdminState.project(ox, oy, oz, width, height);
        double maxDx = 0.0001;
        for (int i = 0; i < 24; i++) {
            double a = i * Math.PI / 12;
            double[] q = AdminState.project(ox + Math.cos(a), oy, oz + Math.sin(a), width, height);
            maxDx = Math.max(maxDx, Math.abs(q[0] - p0[0]));
        }
        double k = 17.0 / maxDx;
        for (int i = 0; i < 48; i++) {
            double a = i * Math.PI / 24;
            double[] q = AdminState.project(ox + Math.cos(a), oy, oz + Math.sin(a), width, height);
            int px = (int) Math.round(cx + (q[0] - p0[0]) * k), py = (int) Math.round(cy + (q[1] - p0[1]) * k);
            g.fill(px, py, px + 1, py + 1, 0x66FFFFFF);
        }
        String[] names = {"N", "E", "S", "W"};
        double[][] dirs = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}}; // N = -Z, E = +X
        for (int i = 0; i < 4; i++) {
            double[] q = AdminState.project(ox + dirs[i][0], oy, oz + dirs[i][1], width, height);
            int lx = (int) Math.round(cx + (q[0] - p0[0]) * k), ly = (int) Math.round(cy + (q[1] - p0[1]) * k);
            g.text(font, names[i], lx - font.width(names[i]) / 2, ly - 4, i == 0 ? Ui.RED : 0xCCFFFFFF, true);
        }
    }

    private void drawFollowBadge(GuiGraphicsExtractor g) {
        String s = "Esc to return";
        int pw = font.width(s) + 24, x = width / 2 - pw / 2;
        Ui.card(g, x, M, pw, 22);
        Ui.rrect(g, x + 6, M + 6, 22, 10, 3, 0xFF2A2A34);
        g.text(font, "Esc", x + 10, M + 7, Ui.TEXT, false);
        g.text(font, "to return", x + 34, M + 7, Ui.DIM, false);
    }

    private void drawHints(GuiGraphicsExtractor g) {
        String[][] keys = {{"WASD", "pan"}, {"Q E", "rotate"}, {"Wheel", "zoom"}, {"Esc", "menu"}};
        int total = 0;
        for (String[] k : keys) total += font.width(k[0]) + 8 + 4 + font.width(k[1]) + 12;
        total -= 12;
        int pw = total + 20;
        int x = (leftW + dockX - M) / 2 - pw / 2;
        if (x < leftW) return;
        int y = hintY;
        Ui.card(g, x, y, pw, 20);
        x += 10;
        for (String[] k : keys) {
            int kw = font.width(k[0]) + 8;
            Ui.rrect(g, x, y + 4, kw, 12, 3, 0xFF2A2A34);
            g.text(font, k[0], x + 4, y + 6, Ui.TEXT, false);
            x += kw + 4;
            g.text(font, k[1], x, y + 6, Ui.DIM, false);
            x += font.width(k[1]) + 12;
        }
    }

    private void drawWelcome(GuiGraphicsExtractor g) {
        int w = Math.min(240, dockX - leftW - M - 16);
        if (w < 160) return;
        int x = (leftW + dockX - M) / 2 - w / 2, y = M + 34;
        boolean prog = ClientData.restricted();
        String[] steps = prog ? new String[]{"1   Spawn a worker, then write its script", "2   Workers earn advancements = credits", "3   Spend credits in the Unlock Tree"}
                : new String[]{"1   Press + to spawn a worker", "2   Select it and write its script", "3   Press Run and watch it work"};
        int h = 44 + steps.length * 14 + 32;
        Ui.card(g, x, y, w, h);
        g.text(font, "Welcome, admin", x + 14, y + 14, 0xFFFFFFFF, false);
        g.text(font, prog ? "Start by chopping a tree: mine() a log." : "Program workers to build your base.", x + 14, y + 27, Ui.DIM, false);
        for (int i = 0; i < steps.length; i++) g.text(font, steps[i], x + 14, y + 46 + i * 14, Ui.TEXT, false);
        button(g, x + 14, y + h - 28, w - 28, 18, "Spawn your first worker", Ui.GREEN, true, true, this::spawn);
    }
}
