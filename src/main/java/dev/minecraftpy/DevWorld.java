package dev.minecraftpy;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A Minecraft.py world has a marker file in its folder; joining one drops you straight into the admin view.
 * The marker says which mode the world was created in: "progression" (unlock tree, earn credits from advancements)
 * or "sandbox" (everything unlocked and free).
 */
public final class DevWorld {
    public enum Mode { NONE, PROGRESSION, SANDBOX }

    /** Set by the Create World screen when a Minecraft.py mode is chosen; consumed when the new world's server starts. */
    public static volatile Mode pendingNew = Mode.NONE;

    private DevWorld() {}

    private static Path marker(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("minecraft_py_developer");
    }

    public static Mode mode(MinecraftServer server) {
        try {
            Path m = marker(server);
            if (!Files.exists(m)) return Mode.NONE;
            // worlds made before the two modes existed have a marker without a mode: they keep everything unlocked
            return Files.readString(m).strip().toLowerCase().startsWith("progression") ? Mode.PROGRESSION : Mode.SANDBOX;
        } catch (IOException e) {
            return Mode.NONE;
        }
    }

    public static boolean isDeveloper(MinecraftServer server) {
        return mode(server) != Mode.NONE;
    }

    public static void mark(MinecraftServer server, Mode mode) {
        try {
            Files.writeString(marker(server), mode.name().toLowerCase() + "\n");
        } catch (IOException e) {
            MinecraftPyMod.LOG.error("Could not mark world as a Minecraft.py world", e);
        }
    }
}
