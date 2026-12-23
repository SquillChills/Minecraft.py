package dev.minecraftpy.mixin;

import dev.minecraftpy.client.AdminState;
import dev.minecraftpy.client.ClientData;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Entities standing in locked (never-sent) chunks would float in the void; don't draw them in admin view. */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void minecraft_py$hideLocked(Entity entity, Frustum frustum, double x, double y, double z, float partial,
                                    CallbackInfoReturnable<Boolean> cir) {
        if (AdminState.active && entity.getId() == AdminState.followId) { cir.setReturnValue(false); return; }
        if (AdminState.active && entity instanceof net.minecraft.client.player.LocalPlayer) { cir.setReturnValue(false); return; }
        // workers are always drawn in admin view: the vanilla distance / frustum checks assume a camera at the player, and a worker
        // nudged just past a chunk edge must not vanish
        if (AdminState.active && entity instanceof dev.minecraftpy.entity.NpcEntity) { cir.setReturnValue(true); return; }
        if (AdminState.active) {
            // every other entity in an unlocked chunk is drawn too: the vanilla frustum / distance culling is built for a camera at
            // the player and makes entities pop out while the isometric camera pans
            cir.setReturnValue(ClientData.isUnlocked(entity.getX(), entity.getZ()));
        }
    }
}