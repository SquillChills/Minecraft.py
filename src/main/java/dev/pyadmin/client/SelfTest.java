package dev.pyadmin.client;

import com.google.gson.JsonObject;
import dev.pyadmin.DevWorld;
import dev.pyadmin.PyAdminMod;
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
 * Developer aid, only active with -Dpyadmin.selftest=true: creates a Developer world, spawns a worker, runs a test
 * script through the real network path, takes screenshots (run/screenshots) and quits.
 */
final class SelfTest {
    private static final String SCRIPT = String.join("\n",
            "x, y, z = npc.pos()",
            "print('start', x, y, z)",
            "print('surface_y', npc.surface_y(x, z))",
            "print('below', npc.block_at(x, y - 1, z))",
            "found = npc.find('*grass_block', radius=5, limit=5)",
            "print('found', len(found), 'blocks')",
            "try:",
            "    npc.block_at(x + 40, y, z)",
            "except NpcError as e:",
            "    print('locked ok:', e)",
            "try:",
            "    npc.move_to(x + 40, y, z)",
            "except NpcError as e:",
            "    print('move locked ok:', e)",
            "got = npc.mine(x, y - 1, z)",
            "print('mined', got)",
            "print('inventory', npc.inventory())",
            "npc.move_to(x + 3, y, z)",
            "print('moved to', npc.pos())",
            "total = 0",
            "for i in range(5000):",
            "    total += i",
            "print('sum', total, f'{total / 7:.2f}')",
            "npc.say('selftest done')",
            "n = 0",
            "while True:",
            "    n += 1",
            "    npc.wait(0.5)",
            "    if n >= 40:",
            "        break",
            "");

    private static int tick, phase, mark;

    private SelfTest() {}

    static void install() {
        ClientTickEvents.END_CLIENT_TICK.register(SelfTest::onTick);
    }

    private static void log(String m) { PyAdminMod.LOG.info("SELFTEST {}", m); }

    private static void onTick(Minecraft mc) {
        tick++;
        if (tick % 200 == 0 && phase > 0) {
            log("state: phase=" + phase + " level=" + (mc.level != null) + " screen=" + (mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName())
                    + " active=" + AdminState.active + " dev=" + AdminState.developer + " chunks=" + ClientData.chunks + " npcs=" + ClientData.npcs.size());
        }
        try {
            step(mc);
        } catch (Throwable t) {
            PyAdminMod.LOG.error("SELFTEST crashed", t);
            mc.stop();
        }
    }

    private static void step(Minecraft mc) {
        switch (phase) {
            case 0 -> {
                if (tick % 100 == 0) log("waiting: screen=" + (mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName()) + " overlay=" + (mc.gui.overlay() != null));
                if (mc.level == null && mc.gui.screen() != null && mc.gui.overlay() == null && tick > 80) {
                    log("creating developer world");
                    DevWorld.pendingNew = true;
                    LevelSettings ls = new LevelSettings("pyadmin-selftest-" + (System.currentTimeMillis() / 1000), GameType.CREATIVE,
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
                    d.editor.setText(SCRIPT);
                    JsonObject save = new JsonObject();
                    save.addProperty("t", "save");
                    save.addProperty("name", d.name);
                    save.addProperty("src", SCRIPT);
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
                if (tick - mark == 20) { try { var fld = mc.textInputManager().getClass().getDeclaredField("textInputEnabled"); fld.setAccessible(true); log("later textInputEnabled=" + fld.get(mc.textInputManager())); } catch (Throwable t) { log("reflect fail " + t); } }
                if (tick - mark == 150) AdminState.followId = ClientData.selected;
                if (tick - mark == 170) { log("follow view"); Screenshot.grab(mc, false); AdminState.followId = -1; }
                if (tick - mark == 180) AdminState.zoom = 3.5f;
                if (tick - mark == 215) Screenshot.grab(mc, false);
                if (tick - mark == 260) {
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