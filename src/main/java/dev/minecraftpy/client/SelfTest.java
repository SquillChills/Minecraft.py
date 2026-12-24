package dev.minecraftpy.client;

import com.google.gson.JsonObject;
import dev.minecraftpy.DevWorld;
import dev.minecraftpy.MinecraftPyMod;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.util.ArrayList;
import java.util.List;

/**
 * Developer aid, only active with -Dminecraft_py.selftest=true: creates a Developer world, spawns a worker, runs a test
 * script through the real network path, takes screenshots (run/screenshots) and quits.
 */
final class SelfTest {
    private static final String SCRIPT = String.join("\n",
            "x, y, z = pos()",
            "print('start', x, y, z)",
            "print('surface_y', surface_y(x, z))",
            "print('below', block_at(x, y - 1, z))",
            "found = blocks('*grass_block', radius=5, limit=5)",
            "print('found', len(found), 'blocks')",
            "try:",
            "    block_at(x + 40, y, z)",
            "except NpcError as e:",
            "    print('locked ok:', e)",
            "try:",
            "    goto(x + 40, y, z)",
            "except NpcError as e:",
            "    print('move locked ok:', e)",
            "for d in [East]:",
            "    try:",
            "        print('move', d, move(d))",
            "    except NpcError as e:",
            "        print('move failed', d, e)",
            "print('cost', cost('crafting_table'), cost('wooden_pickaxe'))",
            "print('planks', craft('oak_planks'))",
            "print('table', craft('crafting_table'))",
            "try:",
            "    craft('wooden_pickaxe')",
            "except NpcError as e:",
            "    print('pick err', e)",
            "print('inv', inventory())",
            "got = mine(x, y - 1, z)",
            "print('mined', got)",
            "print('inventory', inventory())",
            "print('moved to', pos())",
            "total = 0",
            "for i in range(5000):",
            "    total += i",
            "print('sum', total, f'{total / 7:.2f}')",
            "say('selftest done')",
            "n = 0",
            "while True:",
            "    n += 1",
            "    wait(0.5)",
            "    if n >= 40:",
            "        break",
            "");

    /** -Dminecraft_py.selftest.script=<file>: run that script instead of the API checks and watch it for ~60 s. */
    private static final String SCRIPT_FILE = System.getProperty("minecraft_py.selftest.script");
    private static String script() {
        if (SCRIPT_FILE == null) return SCRIPT;
        try { return java.nio.file.Files.readString(java.nio.file.Path.of(SCRIPT_FILE)); } catch (Exception e) { return SCRIPT; }
    }

    private static int tick, phase, mark;

    private SelfTest() {}

    static void install() {
        ClientTickEvents.END_CLIENT_TICK.register(SelfTest::onTick);
    }

    private static void log(String m) { MinecraftPyMod.LOG.info("SELFTEST {}", m); }

    private static void onTick(Minecraft mc) {
        tick++;
        if (tick % 200 == 0 && phase > 0) {
            log("state: phase=" + phase + " level=" + (mc.level != null) + " screen=" + (mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName())
                    + " active=" + AdminState.active + " dev=" + AdminState.developer + " chunks=" + ClientData.chunks + " npcs=" + ClientData.npcs.size());
        }
        try {
            step(mc);
        } catch (Throwable t) {
            MinecraftPyMod.LOG.error("SELFTEST crashed", t);
            mc.stop();
        }
    }

    private static void step(Minecraft mc) {
        switch (phase) {
            case 0 -> {
                if (tick % 100 == 0) log("waiting: screen=" + (mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName()) + " overlay=" + (mc.gui.overlay() != null));
                if (mc.level == null && mc.gui.screen() != null && mc.gui.overlay() == null && tick > 80) {
                    log("creating developer world");
                    DevWorld.pendingNew = "progression".equalsIgnoreCase(System.getProperty("minecraft_py.selftest.mode")) ? DevWorld.Mode.PROGRESSION : DevWorld.Mode.SANDBOX;
                    LevelSettings ls = new LevelSettings("minecraft_py-selftest-" + (System.currentTimeMillis() / 1000), GameType.CREATIVE,
                            new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), true, WorldDataConfiguration.DEFAULT);
                    mc.createWorldOpenFlows().createFreshLevel(ls.levelName(), ls, WorldOptions.defaultWithRandomSeed(),
                            WorldPresets::createNormalWorldDimensions, new TitleScreen());
                    phase = 1;
                    mark = tick;
                }
            }
            case 1 -> {
                if (mc.level != null && mc.player != null && AdminState.active && !ClientData.chunks.isEmpty() && tick - mark > 100) {
                    log("in world: developer=" + AdminState.developer + " chunks=" + ClientData.chunks + " centered=" + AdminState.centered
                            + " focus=" + (int) AdminState.fx + "," + (int) AdminState.fy + "," + (int) AdminState.fz);
                    log("client chunks loaded=" + mc.level.getChunkSource().getLoadedChunksCount()
                            + " blockUnderPlayer=" + mc.level.getBlockState(mc.player.blockPosition().below()));
                    {
                        int bx = mc.player.blockPosition().getX() >> 4 << 4, bz = mc.player.blockPosition().getZ() >> 4 << 4;
                        int[] cnt = new int[2];
                        for (int dx = 0; dx < 16; dx++) for (int dz = 0; dz < 16; dz++) for (int yy = 40; yy < 100; yy++) {
                            if (!mc.level.getBlockState(new net.minecraft.core.BlockPos(bx + dx, yy, bz + dz)).isAir()) cnt[0]++;
                            if (!mc.level.getBlockState(new net.minecraft.core.BlockPos(bx + 16 + dx, yy, bz + dz)).isAir()) cnt[1]++;
                        }
                        log("nonair own=" + cnt[0] + " neighbour=" + cnt[1] + " lockActive=" + ClientData.lockActive + " fy=" + AdminState.fy
                                + " cut=" + AdminState.cut);
                    }
                    Screenshot.grab(mc, false);
                    JsonObject o = new JsonObject();
                    o.addProperty("t", "spawn");
                    o.addProperty("x", Math.floor(AdminState.fx) + 0.5);
                    o.addProperty("y", AdminState.fy);
                    o.addProperty("z", Math.floor(AdminState.fz) + 0.5);
                    AdminState.send(o);
                    phase = 2;
                    mark = tick;
                }
            }
            case 2 -> {
                if (!ClientData.npcs.isEmpty()) {
                    log("npc spawned: " + ClientData.npcs.get(0));
                    phase = 3;
                    mark = tick;
                } else if (tick - mark > 400) fail(mc, "no npc appeared");
            }
            case 3 -> {
                ClientData.Doc d = ClientData.selected < 0 ? null : ClientData.DOCS.get(ClientData.selected);
                if (d != null) {
                    log("auto-selected=" + ClientData.selected);
                    net.minecraft.client.gui.screens.Screen sc = mc.gui.screen();
                    if (sc != null) {
                        int w = mc.getWindow().getGuiScaledWidth();
                        String before = d.editor.text();
                        long h = mc.getWindow().handle();
                        double gs = mc.getWindow().getGuiScale();
                        mc.mouseHandler.onMove(h, w * 0.8 * gs, 120 * gs, 0, 0);
                        mc.mouseHandler.onButton(h, new net.minecraft.client.input.MouseButtonInfo(0, 0), 1);
                        mc.mouseHandler.onButton(h, new net.minecraft.client.input.MouseButtonInfo(0, 0), 0);
                        mc.keyboardHandler.keyPress(h, 1, new net.minecraft.client.input.KeyEvent(90, 44, 0, false));
                        mc.keyboardHandler.charTyped(h, new net.minecraft.client.input.CharacterEvent('Z'));
                        mc.keyboardHandler.keyPress(h, 0, new net.minecraft.client.input.KeyEvent(90, 44, 0, false));
                        for (char ch : "hello".toCharArray()) mc.keyboardHandler.charTyped(h, new net.minecraft.client.input.CharacterEvent(ch));
                        try { var fld = mc.textInputManager().getClass().getDeclaredField("textInputEnabled"); fld.setAccessible(true); log("textInputEnabled=" + fld.get(mc.textInputManager())); } catch (Throwable t) { log("reflect fail " + t); }
                        net.minecraft.client.Screenshot.grab(mc, false);
                        log("typing works=" + !before.equals(d.editor.text()) + " screen=" + sc.getClass().getSimpleName());
                    }
                    d.editor.setText(script());
                    var srv = mc.getSingleplayerServer();
                    if (srv != null) srv.execute(() -> { for (var np : dev.minecraftpy.entity.NpcEntity.REGISTRY) { if (!BARE) { np.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE_PICKAXE)); np.inventory.addItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_LOG, 2)); } if (KIT) kit(np); if (BARE) { dev.minecraftpy.script.ScriptSession.stopOnError = true; if (TICKRATE > 0) np.level().getServer().tickRateManager().setTickRate(TICKRATE); } } });
                    JsonObject save = new JsonObject();
                    save.addProperty("t", "save");
                    save.addProperty("name", d.name);
                    save.addProperty("src", script());
                    AdminState.send(save);
                    JsonObject run = new JsonObject();
                    run.addProperty("t", "run");
                    run.addProperty("id", ClientData.selected);
                    run.addProperty("name", d.name);
                    AdminState.send(run);
                    phase = 4;
                    mark = tick;
                    log("script sent");
                } else if (tick - mark > 400) fail(mc, "script never loaded");
            }
            case 4 -> {
                if (Boolean.getBoolean("minecraft_py.selftest.ui")) { uiTour(mc, tick - mark); return; }
                if (SCRIPT_FILE != null) {
                    int t = tick - mark;
                    if (t == 1 && Boolean.getBoolean("minecraft_py.selftest.clear")) {
                        // open sky around the worker so nothing can legitimately hide it from the camera
                        var srv = mc.getSingleplayerServer();
                        if (srv != null) srv.execute(() -> { for (var np : dev.minecraftpy.entity.NpcEntity.REGISTRY) {
                            var b = np.blockPosition();
                            for (int dx = -14; dx <= 14; dx++) for (int dz = -14; dz <= 14; dz++) for (int dy = 0; dy <= 30; dy++)
                                np.level().setBlock(b.offset(dx, dy, dz), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
                        } });
                    }
                    if (KIT && t == 5) {
                        JsonObject sp = new JsonObject();
                        sp.addProperty("t", "spawn");
                        sp.addProperty("x", Math.floor(AdminState.fx) + 4.5);
                        sp.addProperty("y", AdminState.fy);
                        sp.addProperty("z", Math.floor(AdminState.fz) + 0.5);
                        AdminState.send(sp);
                    }
                    if (t % (BARE ? 1200 : 150) == 0) {
                        Screenshot.grab(mc, false);
                        log("watch t=" + t + " npc=" + ClientData.selectedInfo());
                    }
                    if (t >= (WATCH_TICKS > 0 ? WATCH_TICKS : KIT ? 3600 : 1500) || (t > 100 && ClientData.selectedInfo() != null && !ClientData.selectedInfo().running())) {
                        dumpConsole();
                        Screenshot.grab(mc, false);
                        phase = 5;
                        mark = tick;
                    }
                    return;
                }
                if (tick - mark == 20) { try { var fld = mc.textInputManager().getClass().getDeclaredField("textInputEnabled"); fld.setAccessible(true); log("later textInputEnabled=" + fld.get(mc.textInputManager())); } catch (Throwable t) { log("reflect fail " + t); } }
                if (tick - mark == 60) {
                    JsonObject sv = new JsonObject();
                    sv.addProperty("t", "save"); sv.addProperty("name", ClientData.DOCS.get(ClientData.selected).name);
                    sv.addProperty("src", "say('Hello! This is a speech bubble test.')\nwait(8)\n");
                    AdminState.send(sv);
                    JsonObject rn = new JsonObject();
                    rn.addProperty("t", "run"); rn.addProperty("id", ClientData.selected); rn.addProperty("name", ClientData.DOCS.get(ClientData.selected).name);
                    AdminState.send(rn);
                }
                if (tick - mark == 80) Screenshot.grab(mc, false);
                if (tick - mark == 100) AdminState.targetYaw += 90f;
                if (tick - mark == 108) Screenshot.grab(mc, false);
                if (tick - mark == 150) { AdminState.followId = ClientData.selected; var s2 = mc.getSingleplayerServer(); if (s2 != null) s2.execute(() -> { for (var np : dev.minecraftpy.entity.NpcEntity.REGISTRY) np.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, net.minecraft.world.item.ItemStack.EMPTY); }); }
                if (tick - mark == 158) Screenshot.grab(mc, false);
                if (tick - mark == 160) { long hh = mc.getWindow().handle(); mc.keyboardHandler.keyPress(hh, 1, new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 41, 0, false)); mc.keyboardHandler.keyPress(hh, 0, new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 41, 0, false)); }
                if (tick - mark == 165) log("after esc follow=" + AdminState.followId + " screen=" + (mc.gui.screen() == null ? "null" : mc.gui.screen().getClass().getSimpleName()));
                if (tick - mark == 170) { log("follow view"); Screenshot.grab(mc, false); AdminState.followId = -1; }
                if (tick - mark == 180) AdminState.zoom = 3.5f;
                if (tick - mark == 182) { var s3 = mc.getSingleplayerServer(); if (s3 != null) s3.execute(() -> { for (var np : dev.minecraftpy.entity.NpcEntity.REGISTRY) { var b = np.blockPosition(); for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = 0; dy <= 2; dy++) { if (dx == 0 && dz == 0 && dy < 2) continue; np.level().setBlock(b.offset(dx, dy, dz), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3); } } }); log("silhouette test: NPC enclosed in stone"); }
                if (tick - mark == 215) Screenshot.grab(mc, false);
                if (tick - mark == 225) {
                    int gw = mc.getWindow().getGuiScaledWidth();
                    int cardL = Math.max(130, Math.min(170, (int) (gw * 0.16)));
                    log("click result=" + mc.gui.screen().mouseClicked(new net.minecraft.client.input.MouseButtonEvent(8 + cardL - 17, 25, new net.minecraft.client.input.MouseButtonInfo(1, 0)), false) + " at " + (8 + cardL - 17) + ",25 gw=" + gw);
                }
                if (tick - mark == 228) { try { var fd = mc.gui.screen().getClass().getDeclaredField("dockOpen"); fd.setAccessible(true); fd.set(mc.gui.screen(), false); log("dock collapsed"); } catch (Throwable t) { log("dock err " + t); } }
                if (tick - mark == 236) Screenshot.grab(mc, false);
                if (tick - mark == 238) { try { var fd = mc.gui.screen().getClass().getDeclaredField("dockOpen"); fd.setAccessible(true); fd.set(mc.gui.screen(), true); } catch (Throwable t) { } }
                if (tick - mark == 240) { try { var fl = mc.gui.screen().getClass().getDeclaredField("rosterOpen"); fl.setAccessible(true); log("rosterOpen=" + fl.get(mc.gui.screen()) + " screen=" + mc.gui.screen().getClass().getSimpleName()); } catch (Throwable t) { log("refl " + t); } }
                if (tick - mark == 245) Screenshot.grab(mc, false);
                if (tick - mark == 270) {
                    dumpConsole();
                    Screenshot.grab(mc, false);
                    phase = 5;
                    mark = tick;
                }
            }
            case 5 -> {
                if (tick - mark > 40) {
                    dumpConsole();
                    log("DONE");
                    mc.stop();
                    phase = 6;
                }
            }
            default -> { }
        }
    }

    /** -Dminecraft_py.selftest.kit=true: items and nearby blocks / a cow so every API can be exercised; NpcErrors raise. */
    /** -Dminecraft_py.selftest.bare=true: the worker starts with nothing (a real new game); .tickrate=N runs the server faster; .ticks=N watch length. */
    private static final boolean BARE = Boolean.getBoolean("minecraft_py.selftest.bare");
    private static final float TICKRATE = Float.parseFloat(System.getProperty("minecraft_py.selftest.tickrate", "0"));
    private static final int WATCH_TICKS = Integer.getInteger("minecraft_py.selftest.ticks", 0);
    private static final boolean KIT = Boolean.getBoolean("minecraft_py.selftest.kit");

    private static void kit(dev.minecraftpy.entity.NpcEntity np) {
        dev.minecraftpy.script.ScriptSession.stopOnError = true;
        var it = net.minecraft.world.item.Items.class;
        np.inventory.addItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WOODEN_HOE));
        np.inventory.addItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
        np.inventory.addItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.FISHING_ROD));
        np.inventory.addItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WHEAT_SEEDS, 8));
        np.inventory.addItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL, 8));
        np.inventory.addItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BREAD, 2));
        np.inventory.addItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BONE_MEAL, 16));
        np.inventory.addItem(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE, 16));
        var lv = (net.minecraft.server.level.ServerLevel) np.level();
        var b = np.blockPosition();
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 6; dz++) { // open grass floor with free air above
            lv.setBlock(b.offset(dx, -1, dz), net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            for (int dy = 0; dy <= 4; dy++) lv.setBlock(b.offset(dx, dy, dz), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
        }
        lv.setBlock(b.offset(2, -1, 2), net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(), 3);
        lv.setBlock(b.east(), net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState(), 3);
        lv.setBlock(b.north(), net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState(), 3);
        lv.setBlock(b.west(), net.minecraft.world.level.block.Blocks.LEVER.defaultBlockState(), 3);
        var cow = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getValue(net.minecraft.resources.Identifier.withDefaultNamespace("cow")).create(lv, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        if (cow != null) { cow.setPos(b.getX() + 0.5, b.getY(), b.getZ() + 3.5); lv.addFreshEntity(cow); }
    }

    private static void ui(Minecraft mc, String field, Object v) {
        try { var f = mc.gui.screen().getClass().getDeclaredField(field); f.setAccessible(true); f.set(mc.gui.screen(), v); } catch (Throwable t) { log("ui set " + field + " " + t); }
    }

    /** -Dminecraft_py.selftest.ui=true: screenshots of every panel at the default window size, then maximized. */
    /** Set during the UI tour so screenshots of the Unlock Tree are not covered by a hover tooltip. */
    static boolean hideMouse;

    private static void uiTour(Minecraft mc, int t) {
        hideMouse = true;
        if (mc.gui.screen() == null) return;
        if (t == 1 && Integer.getInteger("minecraft_py.selftest.guiscale") != null) { mc.options.guiScale().set(Integer.getInteger("minecraft_py.selftest.guiscale")); mc.resizeGui(); }
        if (t == 30) log("ui size " + mc.getWindow().getGuiScaledWidth() + "x" + mc.getWindow().getGuiScaledHeight());
        if (t == 40 || t == 200) Screenshot.grab(mc, false);
        if (t == 50 || t == 210) ui(mc, "docsOpen", true);
        if (t == 60 || t == 220) Screenshot.grab(mc, false);
        if (t == 62 || t == 222) ui(mc, "docFilter", "sm");
        if (t == 70 || t == 230) Screenshot.grab(mc, false);
        if (t == 72 || t == 232) { ui(mc, "docsOpen", false); ui(mc, "docFilter", ""); }
        if (t == 80 || t == 240) {
            try { var m = mc.gui.screen().getClass().getDeclaredMethod("openInventory", int.class); m.setAccessible(true); m.invoke(mc.gui.screen(), ClientData.selected); } catch (Throwable e) { log("inv " + e); }
        }
        if (t == 95 || t == 255) { Screenshot.grab(mc, false); ui(mc, "invId", -1); }
        if (t == 110 && Integer.getInteger("minecraft_py.selftest.guiscale") == null) collabStart(mc);
        if (t == 140 && Integer.getInteger("minecraft_py.selftest.guiscale") == null) collabCheck(mc);
        if (t == 96 || t == 256) unlockToggle(mc, -1);
        if (t == 98 || t == 258) Screenshot.grab(mc, false);
        if (t == 99 || t == 259) unlockToggle(mc, 1);
        if (t == 99 + 3 || t == 259 + 3) Screenshot.grab(mc, false);
        if (t == 99 + 4 || t == 259 + 4) unlockToggle(mc, -2);
        if (t == 100) { mc.getWindow().setFullscreen(true); log("toggled fullscreen"); }
        if (t == 190) log("ui size " + mc.getWindow().getGuiScaledWidth() + "x" + mc.getWindow().getGuiScaledHeight());
        if (t == 285) { dumpConsole(); phase = 5; mark = tick; }
    }

    private static String collabName;

    /** Co-editing check: a local edit and a "collaborator's" server-side edit happen at the same moment; both must survive. */
    private static void collabStart(Minecraft mc) {
        var d = ClientData.DOCS.get(ClientData.selected);
        var srv = mc.getSingleplayerServer();
        if (d == null || srv == null) { log("COLLAB no doc/server"); return; }
        collabName = d.name;
        d.editor.insertText("# local edit\n");
        srv.execute(() -> {
            var p = srv.getPlayerList().getPlayers().get(0);
            String cur = dev.minecraftpy.script.ScriptSync.text(collabName);
            dev.minecraftpy.script.ScriptSync.edit(p, collabName, dev.minecraftpy.script.ScriptSync.rev(collabName), cur + "\n# remote edit");
        });
    }

    private static void collabCheck(Minecraft mc) {
        var d = ClientData.DOCS.get(ClientData.selected);
        var srv = mc.getSingleplayerServer();
        if (d == null || srv == null) return;
        String client = d.editor.text();
        String server = dev.minecraftpy.script.ScriptSync.text(collabName);
        log("COLLAB client has both=" + (client.contains("# local edit") && client.contains("# remote edit"))
                + " server has both=" + (server.contains("# local edit") && server.contains("# remote edit"))
                + " identical=" + client.equals(server) + " dirty=" + d.editor.dirty);
    }

    /** Opens / closes the Unlock Tree window; tab >= 0 also switches its tab. */
    private static void unlockToggle(Minecraft mc, int tab) {
        try {
            var f = mc.gui.screen().getClass().getDeclaredField("unlock");
            f.setAccessible(true);
            Object panel = f.get(mc.gui.screen());
            if (tab == -1) { var m = panel.getClass().getDeclaredMethod("toggle"); m.setAccessible(true); m.invoke(panel); }
            else if (tab == -2) { var o = panel.getClass().getDeclaredField("open"); o.setAccessible(true); o.set(panel, false); }
            else { var tf = panel.getClass().getDeclaredField("tab"); tf.setAccessible(true); tf.set(panel, tab); }
        } catch (Throwable e) { log("unlock " + e); }
    }

    private static void dumpConsole() {
        List<String> lines = new ArrayList<>(ClientData.log(ClientData.selected));
        for (String l : lines) log("console| " + l);
        log("npc state: " + ClientData.selectedInfo());
    }

    private static void fail(Minecraft mc, String why) {
        log("FAILED: " + why);
        mc.stop();
        phase = 6;
    }
}
