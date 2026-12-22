package dev.minecraftpy.mixin;

import dev.minecraftpy.client.DevMode;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState.SelectedGameMode;
import net.minecraft.world.level.GameType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;

/** Adds a DEVELOPER constant to the Create World screen's game mode enum (it plays as Creative + admin view). */
@Mixin(SelectedGameMode.class)
public abstract class SelectedGameModeMixin {
    @Shadow
    @Final
    @Mutable
    private static SelectedGameMode[] $VALUES;

    @Invoker("<init>")
    private static SelectedGameMode minecraft_py$construct(String name, int ordinal, String key, GameType type) {
        throw new AssertionError();
    }

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void minecraft_py$addDeveloper(CallbackInfo ci) {
        SelectedGameMode dev = minecraft_py$construct("DEVELOPER", $VALUES.length, "developer", GameType.CREATIVE);
        DevMode.DEVELOPER = dev;
        SelectedGameMode[] extended = Arrays.copyOf($VALUES, $VALUES.length + 1);
        extended[extended.length - 1] = dev;
        $VALUES = extended;
    }
}