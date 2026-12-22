package dev.minecraftpy.mixin;

import dev.minecraftpy.client.AdminState;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While admin view is active, put the camera on the isometric rig instead of the player's head. */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Shadow
    private boolean detached;

    @Inject(method = "update", at = @At("TAIL"))
    private void minecraft_py$isometric(DeltaTracker deltaTracker, CallbackInfo ci) {
        if (!AdminState.active) return;
        if (AdminState.followId >= 0) {
            net.minecraft.world.entity.Entity e = net.minecraft.client.Minecraft.getInstance().level == null ? null
                    : net.minecraft.client.Minecraft.getInstance().level.getEntity(AdminState.followId);
            if (e != null) {
                float pt = deltaTracker.getGameTimeDeltaPartialTick(false);
                net.minecraft.world.phys.Vec3 eye = e.getEyePosition(pt);
                setRotation(e.getViewYRot(pt), e.getViewXRot(pt));
                setPosition(eye.x, eye.y, eye.z);
                this.detached = false;
                return;
            }
            AdminState.followId = -1;
        }
        double[] c = AdminState.camPos();
        setRotation(AdminState.yaw, AdminState.PITCH);
        setPosition(c[0], c[1], c[2]);
        this.detached = true; // third-person style: no first-person hand
    }
}
