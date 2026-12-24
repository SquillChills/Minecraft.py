package dev.minecraftpy;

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
        return s.getWorldPath(LevelResource.ROOT).resolve("minecraft_py_chunks.json");
    }

    /** Call when a server starts (after the world has been marked as a Developer world). */
    public static void load(MinecraftServer s) {
        server = s;
        UNLOCKED.clear();
        active = DevWorld.isDeveloper(s);
        BiomePicker.setSeed(s.getWorldGenSettings().options().seed());
        MinecraftPyMod.LOG.info("ChunkLock.load: developer={}", active);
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
            MinecraftPyMod.LOG.warn("Could not read minecraft_py_chunks.json; starting with the spawn chunk only", e);
            UNLOCKED.clear();
        }
    }

    public static void unload() {
        active = false;
        server = null;
        UNLOCKED.clear();
    }

    public static boolean active() { return active; }

    /** A copy of the unlocked chunk set (packed ChunkPos longs). */
    public static java.util.Set<Long> unlockedChunks() { return new java.util.HashSet<>(UNLOCKED); }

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

    /**
     * The first admin to be sent chunks picks the starting chunk: the nearest chunk whose biome grows trees, because logs are
     * the only way to start the game. With {@code verify} the generated chunk is checked for real logs (and given a few
     * trees if it somehow has none).
     */
    public static void ensureInitial(ServerPlayer p, boolean verify) {
        if (!active || !UNLOCKED.isEmpty()) return;
        ChunkPos here = p.chunkPosition();
        int bx = here.x(), bz = here.z();
        int best = Integer.MAX_VALUE;
        int cx = bx, cz = bz;
        boolean found = false;
        java.util.List<int[]> cands = new java.util.ArrayList<>();
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) if (BiomePicker.hasLogs(bx + dx, bz + dz)) cands.add(new int[]{dx * dx + dz * dz, bx + dx, bz + dz});
        cands.sort(java.util.Comparator.comparingInt(a -> a[0]));
        for (int[] c : cands) {
            if (!verify || countLogs(p.level().getChunk(c[1], c[2])) >= 4) {
                cx = c[1];
                cz = c[2];
                found = true;
                break;
            }
        }
        if (!found && !cands.isEmpty()) {
            cx = cands.get(0)[1];
            cz = cands.get(0)[2];
            if (verify) plantTrees(p.level().getChunk(cx, cz));
        }
        MinecraftPyMod.LOG.info("ChunkLock: initial chunk [{}, {}] biome={} (player in [{}, {}])", cx, cz, BiomePicker.nameFor(cx, cz), bx, bz);
        UNLOCKED.add(ChunkPos.pack(cx, cz));
        save();
    }

    private static int countLogs(LevelChunk chunk) {
        int n = 0;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int top = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z);
                for (int y = top - 1; y > top - 16 && y > chunk.getMinY(); y--) {
                    m.set(chunk.getPos().getMinBlockX() + x, y, chunk.getPos().getMinBlockZ() + z);
                    if (chunk.getBlockState(m).is(net.minecraft.tags.BlockTags.LOGS)) n++;
                }
            }
        }
        return n;
    }

    /** Safety net: a few small oak trees so the starting chunk can never be log-less. */
    private static void plantTrees(LevelChunk chunk) {
        var level = chunk.getLevel();
        int[][] spots = {{4, 4}, {11, 5}, {7, 11}};
        for (int[] s : spots) {
            int x = chunk.getPos().getMinBlockX() + s[0], z = chunk.getPos().getMinBlockZ() + s[1];
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            for (int i = 0; i < 5; i++) level.setBlock(new BlockPos(x, y + i, z), net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState(), 2);
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 3; dy <= 5; dy++) {
                    BlockPos p = new BlockPos(x + dx, y + dy, z + dz);
                    if (level.getBlockState(p).isAir()) level.setBlock(p, net.minecraft.world.level.block.Blocks.OAK_LEAVES.defaultBlockState(), 2);
                }
            }
        }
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
            MinecraftPyMod.LOG.error("Could not save minecraft_py_chunks.json", e);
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
