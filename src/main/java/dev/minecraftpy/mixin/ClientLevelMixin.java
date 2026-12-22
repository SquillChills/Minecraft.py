package dev.minecraftpy.mixin;

import dev.minecraftpy.client.AdminState;
import dev.minecraftpy.client.ClientData;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Block updates from the server (flowing water and lava, growth, ...) for locked chunks are ignored,
 * otherwise they would refill the emptied chunk and bring terrain back.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
    private static boolean minecraft_py$locked(BlockPos pos) {
        return AdminState.developer && ClientData.lockActive && !ClientData.chunks.isEmpty()
                && !ClientData.isUnlocked(pos.getX(), pos.getZ());
    }

    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("HEAD"), cancellable = true)
    private void minecraft_py$setBlock(BlockPos pos, BlockState state, int flags, int depth, CallbackInfoReturnable<Boolean> cir) {
        if (minecraft_py$locked(pos)) cir.setReturnValue(false);
    }

    @Inject(method = "setServerVerifiedBlockState", at = @At("HEAD"), cancellable = true)
    private void minecraft_py$verified(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        if (minecraft_py$locked(pos)) ci.cancel();
    }
}