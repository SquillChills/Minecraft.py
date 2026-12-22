package dev.minecraftpy.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** Empties every loaded chunk that is not unlocked (so no terrain outside the unlocked area is ever drawn). */
public final class ChunkSweep {
    private static ClientLevel level;
    private static final Set<Long> DONE = new HashSet<>();
    private static int lastChunkCount = -1;

    private ChunkSweep() {}

    public static void empty(ClientLevel lvl, LevelChunk chunk) {
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) sections[i] = new LevelChunkSection(lvl.palettedContainerFactory());
        for (var pos : new ArrayList<>(chunk.getBlockEntitiesPos())) chunk.removeBlockEntity(pos);
    }

    public static void tick(Minecraft mc) {
        ClientLevel lvl = mc.level;
        if (lvl == null || mc.player == null || !AdminState.developer || !ClientData.lockActive || ClientData.chunks.isEmpty()) return;
        if (lvl != level || ClientData.chunks.size() != lastChunkCount) {
            level = lvl;
            lastChunkCount = ClientData.chunks.size();
            DONE.clear();
        }
        int pcx = mc.player.blockPosition().getX() >> 4, pcz = mc.player.blockPosition().getZ() >> 4;
        int r = Math.min(40, mc.options.getEffectiveRenderDistance() + 2);
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int cx = pcx + dx, cz = pcz + dz;
                if (ClientData.isUnlocked(cx * 16.0, cz * 16.0)) continue;
                long key = ChunkPos.pack(cx, cz);
                if (DONE.contains(key)) continue;
                LevelChunk ch = lvl.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                if (ch == null) continue;
                empty(lvl, ch);
                DONE.add(key);
                lvl.setSectionRangeDirty(cx - 1, lvl.getMinSectionY(), cz - 1, cx + 1, lvl.getMaxSectionY(), cz + 1);
            }
        }
    }

    public static void forget(int cx, int cz) {
        DONE.remove(ChunkPos.pack(cx, cz));
    }
}