package dev.pyadmin.script;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import dev.pyadmin.ChunkLock;
import dev.pyadmin.entity.NpcEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The timed actions a script can ask an NPC to perform. */
public final class Actions {
    private Actions() {}

    static JsonObject posJson(NpcEntity n) {
        JsonObject o = new JsonObject();
        o.addProperty("x", n.getBlockX());
        o.addProperty("y", n.getBlockY());
        o.addProperty("z", n.getBlockZ());
        return o;
    }

    static String blockId(BlockState s) {
        return BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString();
    }

    // ------------------------------------------------------------------ move

    public static final class Move extends NpcAction {
        private final double x, y, z;
        private int ticks, timeout, retries;

        public Move(int bx, int by, int bz) {
            x = bx + 0.5;
            y = by;
            z = bz + 0.5;
        }

        private boolean close(NpcEntity n, double r, double dy) {
            double dx = n.getX() - x, dz = n.getZ() - z;
            return dx * dx + dz * dz <= r * r && Math.abs(n.getY() - y) <= dy;
        }

        @Override
        protected void init(NpcEntity n) {
            if (!ChunkLock.isUnlocked(x, z)) {
                fail("that area is locked");
                return;
            }
            double dx = n.getX() - x, dz = n.getZ() - z;
            timeout = 100 + (int) (Math.sqrt(dx * dx + dz * dz) * 25);
            if (close(n, 0.5, 1.6)) {
                succeed(posJson(n));
                return;
            }
            if (!n.getNavigation().moveTo(x, y, z, 1.0)) {
                if (close(n, 1.5, 4)) succeed(posJson(n));
                else fail("no path to (" + (int) Math.floor(x) + ", " + (int) y + ", " + (int) Math.floor(z) + ")");
            }
        }

        @Override
        protected void run(NpcEntity n) {
            ticks++;
            PathNavigation nav = n.getNavigation();
            if (close(n, 0.6, 1.6)) {
                nav.stop();
                succeed(posJson(n));
                return;
            }
            if (nav.isDone()) {
                if (close(n, 1.6, 5)) {
                    succeed(posJson(n));
                    return;
                }
                if (retries++ < 2 && nav.moveTo(x, y, z, 1.0)) return;
                fail("blocked: could not reach target");
                return;
            }
            if (ticks > timeout) {
                nav.stop();
                fail("timed out while walking");
            }
        }

        @Override
        public void cancel(NpcEntity n) {
            n.getNavigation().stop();
        }
    }

    // ------------------------------------------------------------------ move(direction)

    /** move(North) etc: walk N blocks in a compass direction (North = -z, East = +x). */
    public static final class MoveDir extends NpcAction {
        private final String dir;
        private final int steps;
        private Move inner;

        public MoveDir(String dir, int steps) {
            this.dir = dir == null ? "" : dir.trim().toLowerCase();
            this.steps = steps;
        }

        @Override
        protected void init(NpcEntity n) {
            int dx, dz;
            switch (dir) {
                case "north", "n" -> { dx = 0; dz = -1; }
                case "south", "s" -> { dx = 0; dz = 1; }
                case "east", "e" -> { dx = 1; dz = 0; }
                case "west", "w" -> { dx = -1; dz = 0; }
                default -> { fail("unknown direction '" + dir + "' - use North, East, South or West"); return; }
            }
            if (steps < 1 || steps > 64) { fail("steps must be between 1 and 64"); return; }
            int tx = n.getBlockX() + dx * steps, tz = n.getBlockZ() + dz * steps, by = n.getBlockY();
            int ty = by;
            var lvl = n.level();
            for (int d : new int[]{0, 1, -1, 2, -2, 3, -3}) {
                BlockPos p = new BlockPos(tx, by + d, tz);
                if (lvl.getBlockState(p).getCollisionShape(lvl, p).isEmpty()
                        && lvl.getBlockState(p.above()).getCollisionShape(lvl, p.above()).isEmpty()
                        && !lvl.getBlockState(p.below()).getCollisionShape(lvl, p.below()).isEmpty()) {
                    ty = by + d;
                    break;
                }
            }
            inner = new Move(tx, ty, tz);
            inner.init(n);
            sync();
        }

        private void sync() {
            if (inner.error != null) fail(inner.error);
            else if (inner.result != null) succeed(inner.result);
        }

        @Override
        protected void run(NpcEntity n) {
            if (inner == null) return;
            inner.run(n);
            sync();
        }

        @Override
        public void cancel(NpcEntity n) {
            if (inner != null) inner.cancel(n);
        }
    }
    // ------------------------------------------------------------------ mine

    public static final class Mine extends NpcAction {
        private final BlockPos pos;
        private int progress, total;

        public Mine(BlockPos pos) {
            this.pos = pos;
        }

        @Override
        protected void init(NpcEntity n) {
            if (!ChunkLock.isUnlocked(pos)) {
                fail("that area is locked");
                return;
            }
            if (!n.canReach(pos)) {
                fail("out of reach (6 blocks max) - move_to() closer first");
                return;
            }
            BlockState state = n.level().getBlockState(pos);
            if (state.isAir()) {
                succeed(new JsonObject());
                return;
            }
            float hardness = state.getDestroySpeed(n.level(), pos);
            if (hardness < 0) {
                fail("cannot break " + blockId(state));
                return;
            }
            total = Math.max(3, Math.min(150, (int) (hardness * 10) + 3));
        }

        @Override
        protected void run(NpcEntity n) {
            ServerLevel w = (ServerLevel) n.level();
            progress++;
            n.getLookControl().setLookAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            if (progress % 6 == 1) n.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
            w.destroyBlockProgress(n.getId(), pos, Math.min(9, progress * 10 / total));
            if (progress < total) return;

            w.destroyBlockProgress(n.getId(), pos, -1);
            BlockState state = w.getBlockState(pos);
            if (state.isAir()) {
                succeed(new JsonObject());
                return;
            }
            BlockEntity be = w.getBlockEntity(pos);
            List<ItemStack> drops = Block.getDrops(state, w, pos, be, n, new ItemStack(Items.DIAMOND_PICKAXE));
            w.destroyBlock(pos, false, n);

            Map<String, Integer> got = new TreeMap<>();
            for (ItemStack drop : drops) {
                got.merge(BuiltInRegistries.ITEM.getKey(drop.getItem()).toString(), drop.getCount(), Integer::sum);
                int inserted = insert(n.inventory, drop);
                if (inserted < drop.getCount()) n.spawnAtLocation(w, drop.copyWithCount(drop.getCount() - inserted));
            }
            JsonObject o = new JsonObject();
            got.forEach(o::addProperty);
            succeed(o);
        }

        @Override
        public void cancel(NpcEntity n) {
            n.level().destroyBlockProgress(n.getId(), pos, -1);
        }
    }

    // ------------------------------------------------------------------ place

    public static final class Place extends NpcAction {
        private final BlockPos pos;
        private final Item item;
        private int ticks;

        public Place(BlockPos pos, Item item) {
            this.pos = pos;
            this.item = item;
        }

        @Override
        protected void init(NpcEntity n) {
            if (!ChunkLock.isUnlocked(pos)) {
                fail("that area is locked");
                return;
            }
            if (!n.canReach(pos)) {
                fail("out of reach (6 blocks max)");
                return;
            }
            Block block = Block.byItem(item);
            if (block == Blocks.AIR) {
                fail(BuiltInRegistries.ITEM.getKey(item) + " is not a block");
                return;
            }
            if (n.inventory.countItem(item) < 1) {
                fail("no " + BuiltInRegistries.ITEM.getKey(item) + " in inventory");
                return;
            }
            if (!n.level().getBlockState(pos).canBeReplaced()) {
                fail("target position is not empty");
                return;
            }
            if (!n.level().isUnobstructed(block.defaultBlockState(), pos, CollisionContext.of(n))) {
                fail("cannot place there (something is in the way)");
            }
        }

        @Override
        protected void run(NpcEntity n) {
            n.getLookControl().setLookAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            if (++ticks < 5) return;
            n.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
            n.inventory.removeItemType(item, 1);
            n.level().setBlock(pos, Block.byItem(item).defaultBlockState(), 3);
            succeed(JsonNull.INSTANCE);
        }
    }

    // ------------------------------------------------------------------ chest transfer

    public static final class Transfer extends NpcAction {
        private final boolean deposit;
        private final BlockPos pos;
        private final Item filter; // may be null = everything
        private final int max;
        private int ticks;

        public Transfer(boolean deposit, BlockPos pos, Item filter, int max) {
            this.deposit = deposit;
            this.pos = pos;
            this.filter = filter;
            this.max = max <= 0 ? Integer.MAX_VALUE : max;
        }

        @Override
        protected void init(NpcEntity n) {
            if (!ChunkLock.isUnlocked(pos)) fail("that area is locked");
            else if (!n.canReach(pos)) fail("container out of reach (6 blocks max)");
            else if (HopperBlockEntity.getContainerAt(n.level(), pos) == null) fail("no container at that position");
        }

        @Override
        protected void run(NpcEntity n) {
            n.getLookControl().setLookAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            if (++ticks < 8) return;
            Container other = HopperBlockEntity.getContainerAt(n.level(), pos);
            if (other == null) {
                fail("container disappeared");
                return;
            }
            int moved = deposit ? move(n.inventory, other, filter, max) : move(other, n.inventory, filter, max);
            JsonObject o = new JsonObject();
            o.addProperty("moved", moved);
            succeed(o);
        }
    }

    // ------------------------------------------------------------------ wait

    public static final class Wait extends NpcAction {
        private int left;

        public Wait(int ticks) {
            this.left = Math.max(0, ticks);
        }

        @Override
        protected void run(NpcEntity n) {
            if (--left <= 0) succeed(JsonNull.INSTANCE);
        }
    }

    // ------------------------------------------------------------------ inventory helpers

    static int move(Container from, Container to, Item filter, int max) {
        int moved = 0;
        for (int i = 0; i < from.getContainerSize() && moved < max; i++) {
            ItemStack s = from.getItem(i);
            if (s.isEmpty() || (filter != null && !s.is(filter))) continue;
            int want = Math.min(s.getCount(), max - moved);
            int inserted = insert(to, s.copyWithCount(want));
            if (inserted > 0) {
                s.shrink(inserted);
                moved += inserted;
            }
        }
        from.setChanged();
        to.setChanged();
        return moved;
    }

    /** Insert as much of the stack as fits. Returns the number of items inserted. */
    static int insert(Container inv, ItemStack stack) {
        int remaining = stack.getCount();
        for (int j = 0; j < inv.getContainerSize() && remaining > 0; j++) {
            ItemStack t = inv.getItem(j);
            if (!t.isEmpty() && ItemStack.isSameItemSameComponents(t, stack) && inv.canPlaceItem(j, stack)) {
                int space = Math.min(t.getMaxStackSize(), inv.getMaxStackSize()) - t.getCount();
                int m = Math.min(space, remaining);
                if (m > 0) {
                    t.grow(m);
                    remaining -= m;
                }
            }
        }
        for (int j = 0; j < inv.getContainerSize() && remaining > 0; j++) {
            if (inv.getItem(j).isEmpty() && inv.canPlaceItem(j, stack)) {
                int m = Math.min(remaining, Math.min(stack.getMaxStackSize(), inv.getMaxStackSize()));
                inv.setItem(j, stack.copyWithCount(m));
                remaining -= m;
            }
        }
        return stack.getCount() - remaining;
    }
}
