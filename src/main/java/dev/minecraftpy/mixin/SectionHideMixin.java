package dev.minecraftpy.mixin;

import dev.minecraftpy.client.AdminState;
import dev.minecraftpy.client.ClientData;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** Terrain sections in locked chunks are never drawn in Developer worlds. */
@Mixin(SectionOcclusionGraph.class)
public abstract class SectionHideMixin {
    @Inject(method = "addSectionsInFrustum", at = @At("RETURN"))
    private void minecraft_py$hide(Frustum frustum, List<SectionRenderDispatcher.RenderSection> visible,
                              List<SectionRenderDispatcher.RenderSection> nearby, CallbackInfo ci) {
        if (!AdminState.developer || !ClientData.lockActive) return;
        visible.removeIf(PyHide::locked);
        nearby.removeIf(PyHide::locked);
    }

    private static final class PyHide {
        static boolean locked(SectionRenderDispatcher.RenderSection s) {
            long c = ChunkPos.fromSectionNode(s.getSectionNode());
            return !ClientData.isUnlocked(ChunkPos.getX(c) * 16.0, ChunkPos.getZ(c) * 16.0);
        }
    }
}