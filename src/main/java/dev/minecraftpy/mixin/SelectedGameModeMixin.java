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

/** Adds PROGRESSION and SANDBOX constants to the Create World screen's game mode enum (both play as Creative + admin view). */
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
    private static void minecraft_py$addModes(CallbackInfo ci) {
        SelectedGameMode prog = minecraft_py$construct("PROGRESSION", $VALUES.length, "progression", GameType.CREATIVE);
        SelectedGameMode sandbox = minecraft_py$construct("SANDBOX", $VALUES.length + 1, "sandbox", GameType.CREATIVE);
        DevMode.PROGRESSION = prog;
        DevMode.SANDBOX = sandbox;
        SelectedGameMode[] extended = Arrays.copyOf($VALUES, $VALUES.length + 2);
        extended[extended.length - 2] = prog;
        extended[extended.length - 1] = sandbox;
        $VALUES = extended;
    }
}
