package dev.minecraftpy.mixin;

import dev.minecraftpy.DevWorld;
import dev.minecraftpy.client.DevMode;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Remembers whether the world being created uses the Developer game mode. */
@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenMixin {
    @Shadow
    public abstract WorldCreationUiState getUiState();

    @Inject(method = "onCreate", at = @At("HEAD"))
    private void minecraft_py$rememberDeveloper(CallbackInfo ci) {
        DevWorld.pendingNew = getUiState().getGameMode() == DevMode.DEVELOPER;
    }
}