package dev.minecraftpy.mixin;

import dev.minecraftpy.ChunkLock;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Picks the starting chunk when the first chunk is queued for an admin in a Developer world.
 * (Locked chunks are still sent, because the vanilla renderer needs neighbouring chunks;
 * the client simply does not draw them.)
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin {
    @Inject(method = "markChunkPendingToSend(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/level/chunk/LevelChunk;)V",
            at = @At("HEAD"))
    private static void minecraft_py$initial(ServerPlayer player, LevelChunk chunk, CallbackInfo ci) {
        if (ChunkLock.active()) ChunkLock.ensureInitial(player, false);
    }
}