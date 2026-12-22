package dev.pyadmin;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In Developer worlds only a few chunks are "unlocked": only those are sent to the client (so only they render) and only
 * inside them can NPCs move, mine, place or look. A new world starts with exactly one unlocked chunk (the one the admin
 * spawns in). {@link #unlock} is the hook for a future unlock tree.
 */
public final class ChunkLock {
    private static final Set<Long> UNLOCKED = ConcurrentHashMap.newKeySet();
    private static volatile boolean active;
    private static MinecraftServer server;

    private ChunkLock() {}

    private static Path file(MinecraftServer s) {
        return s.getWorldPath(LevelResource.ROOT).resolve("pyadmin_chunks.json");
    }

    /** Call when a server starts (after the world has been marked as a Developer world). */
    public static void load(MinecraftServer s) {
        server = s;
        UNLOCKED.clear();
        active = DevWorld.isDeveloper(s);
        PyAdminMod.LOG.info("ChunkLock.load: developer={}", active);
        if (!active) return;
        try {
            if (Files.exists(file(s))) {
                JsonObject o = JsonParser.parseString(Files.readString(file(s))).getAsJsonObject();
                for (var e : o.getAsJsonArray("chunks")) {
                    JsonArray c = e.getAsJsonArray();
                    UNLOCKED.add(ChunkPos.pack(c.get(0).getAsInt(), c.get(1).getAsInt()));
                }
            }
        } catch (Exception e) {
            PyAdminMod.LOG.warn("Could not read pyadmin_chunks.json; starting with the spawn chunk only", e);
            UNLOCKED.clear();
        }
    }

    public static void unload() {
        active = false;
        server = null;
        UNLOCKED.clear();
    }

    public static boolean active() { return active; }

    public static boolean isUnlocked(int cx, int cz) {
        return !active || UNLOCKED.contains(ChunkPos.pack(cx, cz));
    }

    public static boolean isUnlocked(long chunkPos) {
        return !active || UNLOCKED.contains(chunkPos);
    }

    public static boolean isUnlocked(BlockPos p) {
        return isUnlocked(p.getX() >> 4, p.getZ() >> 4);
    }

    public static boolean isUnlocked(double x, double z) {
        return isUnlocked((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4);
    }

    /** The first admin to be sent chunks picks the starting chunk. */
    public static void ensureInitial(ServerPlayer p) {
        if (!active || !UNLOCKED.isEmpty()) return;
        ChunkPos c = p.chunkPosition();
        PyAdminMod.LOG.info("ChunkLock: initial chunk {}", c);
        UNLOCKED.add(ChunkPos.pack(c.x(), c.z()));
        save();
    }

    /** Unlocks one more chunk and starts sending it to everyone who can see it. */
    public static void unlock(int cx, int cz) {
        if (!active || server == null || !UNLOCKED.add(ChunkPos.pack(cx, cz))) return;
        save();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.level().hasChunk(cx, cz)) {
                LevelChunk chunk = p.level().getChunk(cx, cz);
                p.connection.chunkSender.markChunkPendingToSend(chunk);
            }
        }
    }

    private static void save() {
        if (server == null) return;
        JsonObject o = new JsonObject();
        o.add("chunks", list());
        try {
            Files.writeString(file(server), o.toString());
        } catch (IOException e) {
            PyAdminMod.LOG.error("Could not save pyadmin_chunks.json", e);
        }
    }

    private static JsonArray list() {
        JsonArray arr = new JsonArray();
        for (long l : UNLOCKED) {
            JsonArray c = new JsonArray();
            c.add(ChunkPos.getX(l));
            c.add(ChunkPos.getZ(l));
            arr.add(c);
        }
        return arr;
    }

    public static JsonObject message() {
        JsonObject m = new JsonObject();
        m.addProperty("t", "chunks");
        m.add("list", list());
        return m;
    }

    /** Pulls a position back inside the nearest unlocked chunk (with a small margin). */
    public static Vec3 clamp(Vec3 p, double margin) {
        if (!active || UNLOCKED.isEmpty() || isUnlocked(p.x, p.z)) return p;
        double best = Double.MAX_VALUE;
        Vec3 out = p;
        for (long l : UNLOCKED) {
            double minX = ChunkPos.getX(l) * 16 + margin, maxX = ChunkPos.getX(l) * 16 + 16 - margin;
            double minZ = ChunkPos.getZ(l) * 16 + margin, maxZ = ChunkPos.getZ(l) * 16 + 16 - margin;
            double x = Math.max(minX, Math.min(maxX, p.x)), z = Math.max(minZ, Math.min(maxZ, p.z));
            double d = (x - p.x) * (x - p.x) + (z - p.z) * (z - p.z);
            if (d < best) {
                best = d;
                out = new Vec3(x, p.y, z);
            }
        }
        return out;
    }
}
