package dev.minecraftpy.client;

import dev.minecraftpy.MinecraftPyMod;
import net.minecraft.client.Minecraft;

import java.lang.reflect.Field;

/**
 * The isometric camera swings across a large arc when rotating. Occlusion / back-face culling that is computed from the
 * camera position (asynchronously in Sodium) lags behind and leaves block sides missing for a moment, so it is
 * switched off while the admin view is active (in memory only, restored afterwards).
 */
public final class RenderCompat {
    private static boolean applied;
    private static Object perf;
    private static boolean oldFace, oldFog, oldSmart;
    private static Field fFace, fFog;

    private RenderCompat() {}

    public static void apply(Minecraft mc) {
        if (applied) return;
        applied = true;
        oldSmart = mc.smartCull;
        mc.smartCull = false;
        try {
            Class<?> mod = Class.forName("net.caffeinemc.mods.sodium.client.SodiumClientMod");
            Object opts = mod.getMethod("options").invoke(null);
            perf = opts.getClass().getField("performance").get(opts);
            fFace = perf.getClass().getField("useBlockFaceCulling");
            fFog = perf.getClass().getField("useFogOcclusion");
            oldFace = fFace.getBoolean(perf);
            oldFog = fFog.getBoolean(perf);
            fFace.setBoolean(perf, false);
            fFog.setBoolean(perf, false);
            MinecraftPyMod.LOG.info("RenderCompat: Sodium face/fog culling disabled (was face={} fog={})", oldFace, oldFog);
        } catch (ClassNotFoundException e) {
            perf = null; // no Sodium
        } catch (Throwable t) {
            perf = null;
            MinecraftPyMod.LOG.warn("RenderCompat: could not adjust Sodium options: {}", t.toString());
        }
    }

    public static void restore(Minecraft mc) {
        if (!applied) return;
        applied = false;
        mc.smartCull = oldSmart;
        if (perf != null) {
            try {
                fFace.setBoolean(perf, oldFace);
                fFog.setBoolean(perf, oldFog);
            } catch (Throwable ignored) { }
            perf = null;
        }
    }
}