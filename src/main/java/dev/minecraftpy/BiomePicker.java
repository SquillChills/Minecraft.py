package dev.minecraftpy;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Developer worlds give every chunk its own biome. The pick is a pure function of (seed, chunk), so the server can tell
 * which nearby chunks are forests (have logs) without generating them.
 */
public final class BiomePicker {
    private BiomePicker() {}

    /** Land biomes a chunk may become. Terrain shape still comes from the normal noise; only the biome changes. */
    private static final List<String> NAMES = List.of(
            "forest", "birch_forest", "dark_forest", "taiga", "jungle", "flower_forest", "old_growth_birch_forest", "cherry_grove",
            "plains", "sunflower_plains", "meadow", "desert", "savanna", "snowy_plains", "snowy_taiga", "swamp", "badlands");
    /** Biomes that reliably grow trees (logs are the only way to start the game). */
    private static final Set<String> LOGS = Set.of(
            "forest", "birch_forest", "dark_forest", "taiga", "jungle", "flower_forest", "old_growth_birch_forest", "cherry_grove");
    private static final List<String> LOG_NAMES = NAMES.stream().filter(LOGS::contains).toList();

    private static volatile long seed;

    public static void setSeed(long s) { seed = s; }

    private static int hash(int cx, int cz) {
        long h = seed * 0x9E3779B97F4A7C15L ^ (cx * 0x632BE59BD9B4E019L) ^ (cz * 0x85157AF5L + 0x7F4A7C15L);
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return (int) (h >>> 1) & 0x7fffffff;
    }

    public static String nameFor(int cx, int cz) {
        int h = hash(cx, cz);
        // half of all chunks are forests, the rest spread over the other biomes
        if ((h & 1) == 0) return LOG_NAMES.get((h >>> 1) % LOG_NAMES.size());
        return NAMES.get((h >>> 1) % NAMES.size());
    }

    public static boolean hasLogs(int cx, int cz) { return LOGS.contains(nameFor(cx, cz)); }

    /** Wraps a vanilla resolver so each chunk (16x16 blocks = 4x4 quarts) gets one biome. */
    public static NoiseBiomeResolver wrap(NoiseBiomeResolver orig, Set<Holder<Biome>> possible) {
        Map<String, Holder<Biome>> byName = new HashMap<>();
        for (Holder<Biome> h : possible) {
            h.unwrapKey().ifPresent(k -> {
                if (k.identifier().getNamespace().equals("minecraft")) byName.put(k.identifier().getPath(), h);
            });
        }
        return (qx, qy, qz) -> {
            if (!ChunkLock.active()) return orig.getNoiseBiome(qx, qy, qz);
            Holder<Biome> b = byName.get(nameFor(qx >> 2, qz >> 2));
            return b != null ? b : orig.getNoiseBiome(qx, qy, qz);
        };
    }
}