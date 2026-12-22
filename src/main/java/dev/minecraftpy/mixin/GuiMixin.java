package dev.minecraftpy.mixin;

import dev.minecraftpy.client.AdminState;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * No vanilla HUD (crosshair, hotbar, chat...) while the admin view is active. The Hud as a whole must still run: the
 * first-person hand of a followed worker is composited by it, so only its visible parts are cancelled.
 */
@Mixin(Hud.class)
public abstract class GuiMixin {
    @Inject(method = {"extractCrosshair", "extractHotbarAndDecorations", "extractEffects", "extractBossOverlay", "extractScoreboardSidebar",
            "extractOverlayMessage", "extractTitle", "extractChat", "extractSubtitleOverlay", "extractDemoOverlay", "extractSleepOverlay"},
            at = @At("HEAD"), cancellable = true)
    private void minecraft_py$noHud(CallbackInfo ci) {
        if (AdminState.active) ci.cancel();
    }
}