package dev.pyadmin.mixin;

import dev.pyadmin.BiomePicker;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Developer worlds: one biome per chunk (see {@link BiomePicker}). */
@Mixin(MultiNoiseBiomeSource.class)
public abstract class MultiNoiseBiomeSourceMixin {
    @Inject(method = "createResolver", at = @At("RETURN"), cancellable = true)
    private void pyadmin$resolver(CallbackInfoReturnable<NoiseBiomeResolver> cir) {
        cir.setReturnValue(BiomePicker.wrap(cir.getReturnValue(), ((BiomeSource) (Object) this).possibleBiomes()));
    }

    @Inject(method = "createResolverForChunk", at = @At("RETURN"), cancellable = true)
    private void pyadmin$chunkResolver(CallbackInfoReturnable<NoiseBiomeResolver> cir) {
        cir.setReturnValue(BiomePicker.wrap(cir.getReturnValue(), ((BiomeSource) (Object) this).possibleBiomes()));
    }
}