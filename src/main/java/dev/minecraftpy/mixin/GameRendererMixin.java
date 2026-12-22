package dev.minecraftpy.mixin;

import dev.minecraftpy.client.AdminState;
import net.minecraft.client.CameraType;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla skips the first-person hands for spectators / third-person; while viewing through a worker we want them (the real viewmodel). */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Redirect(method = "renderItemInHand", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;getPlayerMode()Lnet/minecraft/world/level/GameType;"))
    private GameType minecraft_py$showHands(MultiPlayerGameMode gm) {
        return AdminState.active && AdminState.followId >= 0 ? GameType.SURVIVAL : gm.getPlayerMode();
    }

    @Redirect(method = "renderItemInHand", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/CameraType;isFirstPerson()Z"))
    private boolean minecraft_py$firstPerson(CameraType type) {
        return (AdminState.active && AdminState.followId >= 0) || type.isFirstPerson();
    }

    /** The local player is an invisible spectator with its own skin; the hand shown is the worker's (a default-skin Steve). */
    @Inject(method = "renderItemInHand", at = @At("HEAD"))
    private void minecraft_py$workerHand(net.minecraft.client.renderer.state.level.CameraRenderState cam, net.minecraft.client.renderer.state.level.PlayerRenderState ps,
                                    com.mojang.renderpearl.api.textures.GpuTextureView view, CallbackInfo ci) {
        if (AdminState.active && AdminState.followId >= 0 && ps.avatarRenderState != null) {
            ps.avatarRenderState.isInvisible = false;
            ps.avatarRenderState.skin = net.minecraft.client.resources.DefaultPlayerSkin.getDefaultSkin();
        }
    }
}