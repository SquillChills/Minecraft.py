package dev.pyadmin.mixin;

import dev.pyadmin.client.AdminState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No vanilla HUD (crosshair, hotbar...) while the isometric admin view is active. */
@Mixin(Hud.class)
public abstract class GuiMixin {
    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void pyadmin$noHud(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (AdminState.active) ci.cancel();
    }
}