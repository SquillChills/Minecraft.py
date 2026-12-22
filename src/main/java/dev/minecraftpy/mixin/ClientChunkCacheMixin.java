package dev.minecraftpy.mixin;

import dev.minecraftpy.client.ClientData;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;

/**
 * In Developer worlds a locked chunk is received as normal (the vanilla renderer wants neighbours)
 * but immediately emptied on the client, so only unlocked chunks have terrain and the
 * faces on the edge of an unlocked chunk are drawn correctly.
 */
@Mixin(ClientChunkCache.class)
public abstract class ClientChunkCacheMixin {
    @Shadow @Final private ClientLevel level;

    @Inject(method = "replaceWithPacketData", at = @At("RETURN"))
    private void minecraft_py$empty(int x, int z, ClientboundLevelChunkPacketData data, CallbackInfoReturnable<LevelChunk> cir) {
        dev.minecraftpy.client.ChunkSweep.forget(x, z);
        LevelChunk chunk = cir.getReturnValue();
        if (chunk == null || !ClientData.lockActive || ClientData.chunks.isEmpty() || ClientData.isUnlocked(x * 16.0, z * 16.0)) return;
        dev.minecraftpy.client.ChunkSweep.empty(level, chunk);
    }
}