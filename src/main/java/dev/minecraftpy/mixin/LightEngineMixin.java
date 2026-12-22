package dev.minecraftpy.mixin;

import dev.minecraftpy.client.AdminState;
import dev.minecraftpy.client.ClientData;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Locked chunks are emptied on the client, so the faces on the edge of the unlocked chunk look into "air".
 * That air must be bright (not the pitch-black underground light the server sent), or the walls render black.
 */
@Mixin(LevelLightEngine.class)
public abstract class LightEngineMixin {
    @ModifyVariable(method = "queueSectionData", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private DataLayer minecraft_py$brightNeighbours(DataLayer data, LightLayer layer, SectionPos pos) {
        if (data == null || !AdminState.developer || !ClientData.lockActive || ClientData.chunks.isEmpty()) return data;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.level.getLightEngine() != (Object) this) return data; // client level only
        if (ClientData.isUnlocked(pos.x() * 16.0, pos.z() * 16.0)) return data;
        return new DataLayer(layer == LightLayer.SKY ? 15 : 0);
    }
}