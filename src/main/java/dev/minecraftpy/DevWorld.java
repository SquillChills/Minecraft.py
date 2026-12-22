package dev.minecraftpy;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** A "Developer" world has a marker file in its folder; joining one drops you straight into the admin view. */
public final class DevWorld {
    /** Set by the Create World screen's Developer Mode button; consumed when the new world's server starts. */
    public static volatile boolean pendingNew;

    private DevWorld() {}

    private static Path marker(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("minecraft_py_developer");
    }

    public static boolean isDeveloper(MinecraftServer server) {
        return Files.exists(marker(server));
    }

    public static void mark(MinecraftServer server) {
        try {
            Files.writeString(marker(server), "Minecraft.py developer world\n");
        } catch (IOException e) {
            MinecraftPyMod.LOG.error("Could not mark world as Developer", e);
        }
    }
}