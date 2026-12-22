package dev.minecraftpy.mixin;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.minecraftpy.client.AdminState;
import net.minecraft.client.renderer.Projection;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Swap the world's perspective projection for a centred orthographic one while admin view is active.
 * GUI projections are orthographic already and are left alone.
 */
@Mixin(Projection.class)
public abstract class ProjectionMixin {
    @Shadow
    private ProjectionType projectionType;

    @Inject(method = "getMatrix", at = @At("HEAD"), cancellable = true)
    private void minecraft_py$ortho(Matrix4f dest, CallbackInfoReturnable<Matrix4f> cir) {
        if (!AdminState.active || AdminState.followId >= 0 || projectionType != ProjectionType.PERSPECTIVE) return;
        Projection self = (Projection) (Object) this;
        float aspect = self.width() / self.height();
        float halfH = AdminState.zoom;
        float halfW = halfH * aspect;
        boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
        // shift the view so the focus point sits in the middle of the free area between the UI panels
        float sx = halfW * (1f - 2f * AdminState.centerX), sy = halfH * (2f * AdminState.centerY - 1f);
        // Minecraft 26.x uses reverse-Z (depth test GREATER): vanilla passes far, near to JOML, so do the same.
        cir.setReturnValue(dest.setOrtho(-halfW + sx, halfW + sx, -halfH + sy, halfH + sy, AdminState.far(), AdminState.near(), zeroToOne));
    }

    /** The camera caches matrices by version; our matrix changes with the zoom, so always report a new version. */
    @Inject(method = "getMatrixVersion", at = @At("HEAD"), cancellable = true)
    private void minecraft_py$version(CallbackInfoReturnable<Long> cir) {
        if (AdminState.active && AdminState.followId < 0 && projectionType == ProjectionType.PERSPECTIVE) {
            cir.setReturnValue((1L << 40) + (++AdminState.version));
        }
    }
}
