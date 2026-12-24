package dev.minecraftpy.mixin;

import dev.minecraftpy.client.DevMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.Arrays;

/** Makes the Game Mode cycle button offer Progression and Sandbox after Survival / Hardcore / Creative. */
@Mixin(targets = "net.minecraft.client.gui.screens.worldselection.CreateWorldScreen$GameTab")
public abstract class GameTabMixin {
    @ModifyArg(method = "<init>",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/CycleButton$Builder;withValues([Ljava/lang/Object;)Lnet/minecraft/client/gui/components/AbstractCycleButton$Builder;",
                    ordinal = 0),
            index = 0)
    private Object[] minecraft_py$addModes(Object[] values) {
        Object[] out = Arrays.copyOf(values, values.length + 2);
        out[values.length] = DevMode.PROGRESSION;
        out[values.length + 1] = DevMode.SANDBOX;
        return out;
    }
}