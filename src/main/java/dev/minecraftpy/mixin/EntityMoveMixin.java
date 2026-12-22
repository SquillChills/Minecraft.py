package dev.minecraftpy.mixin;

import dev.minecraftpy.ChunkLock;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Entities standing in an unlocked chunk cannot walk, get knocked or fall sideways into a locked chunk. */
@Mixin(Entity.class)
public abstract class EntityMoveMixin {
    @ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Vec3 minecraft_py$stayUnlocked(Vec3 mv) {
        Entity self = (Entity) (Object) this;
        if (!ChunkLock.active() || self.level().isClientSide() || self instanceof ServerPlayer) return mv;
        if (mv.x == 0 && mv.z == 0) return mv;
        double x = self.getX(), z = self.getZ();
        if (!ChunkLock.isUnlocked(x, z)) return mv; // already outside: let it walk back
        double hw = self.getBbWidth() / 2.0;
        double mx = mv.x, mz = mv.z;
        if (mx != 0 && !ChunkLock.isUnlocked(x + mx + Math.signum(mx) * hw, z)) mx = 0;
        if (mz != 0 && !ChunkLock.isUnlocked(x + mx, z + mz + Math.signum(mz) * hw)) mz = 0;
        return (mx == mv.x && mz == mv.z) ? mv : new Vec3(mx, mv.y, mz);
    }
}
