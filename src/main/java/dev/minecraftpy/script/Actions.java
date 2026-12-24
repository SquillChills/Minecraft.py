package dev.minecraftpy.script;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import dev.minecraftpy.ChunkLock;
import dev.minecraftpy.entity.NpcEntity;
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
        private double x, y, z;
        private int ticks, timeout, retries;
        private double lastX, lastZ;
        /** move(direction): must really arrive on the target block (short hops are steered directly, not by the path finder). */
        boolean exact;

        public Move(int bx, int by, int bz) {
            x = bx + 0.5;
            y = by;
            z = bz + 0.5;
        }

        private boolean close(NpcEntity n, double r, double dy) {
            double dx = n.getX() - x, dz = n.getZ() - z;
            return dx * dx + dz * dz <= r * r && Math.abs(n.getY() - y) <= dy;
        }

        private static boolean passable(net.minecraft.world.level.Level l, BlockPos p) {
            return l.getBlockState(p).getCollisionShape(l, p).isEmpty();
        }

        private static boolean standable(net.minecraft.world.level.Level l, BlockPos p) {
            return passable(l, p) && passable(l, p.above()) && !l.getBlockState(p.below()).getCollisionShape(l, p.below()).isEmpty()
                    && l.getFluidState(p).isEmpty() && ChunkLock.isUnlocked(p);
        }

        /** Plants, leaves, vines and the like: things a worker may simply push through. */
        private static boolean soft(net.minecraft.world.level.Level l, BlockPos p) {
            BlockState s = l.getBlockState(p);
            if (s.isAir() || !s.getFluidState().isEmpty()) return false;
            float d = s.getDestroySpeed(l, p);
            return d >= 0 && (s.is(net.minecraft.tags.BlockTags.LEAVES) || d <= 0.2f);
        }

        private static void clear(NpcEntity n, BlockPos p) {
            if (ChunkLock.isUnlocked(p) && soft(n.level(), p)) n.level().destroyBlock(p, false);
        }

        /** Nearest standable spot next to / under a solid target (e.g. the foot of the tree a log belongs to). */
        private static BlockPos findStand(NpcEntity n, BlockPos t) {
            BlockPos best = null;
            double bestD = Double.MAX_VALUE;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = 1; dy >= -12; dy--) {
                BlockPos p = t.offset(dx, dy, dz);
                if (!standable(n.level(), p)) continue;
                double d = dx * dx + dz * dz + dy * dy * 0.6 + n.distanceToSqr(p.getX() + 0.5, p.getY(), p.getZ() + 0.5) * 0.001;
                if (d < bestD) { bestD = d; best = p; }
            }
            return best;
        }

        /** Breaks the soft blocks in the NPC's way: straight ahead and at the next path node. */
        private void clearAhead(NpcEntity n) {
            BlockPos me = n.blockPosition();
            double dx = x - n.getX(), dz = z - n.getZ();
            int sx = Math.abs(dx) >= Math.abs(dz) ? (int) Math.signum(dx) : 0, sz = sx == 0 ? (int) Math.signum(dz) : 0;
            for (int i = 0; i <= 2; i++) {
                BlockPos a = me.offset(sx * i, 0, sz * i);
                for (int up = 0; up <= 2; up++) clear(n, a.above(up));
            }
            var path = n.getNavigation().getPath();
            if (path != null && !path.isDone()) {
                BlockPos nx = path.getNextNodePos();
                for (int up = 0; up <= 2; up++) clear(n, nx.above(up));
            }
        }

        @Override
        protected void init(NpcEntity n) {
            if (!ChunkLock.isUnlocked(x, z)) {
                fail("that area is locked");
                return;
            }
            BlockPos t = BlockPos.containing(x, y, z);
            if (!passable(n.level(), t) || !passable(n.level(), t.above())) {
                BlockPos s = findStand(n, t);
                if (s == null) {
                    fail("nothing to stand on near (" + t.getX() + ", " + t.getY() + ", " + t.getZ() + ")");
                    return;
                }
                x = s.getX() + 0.5;
                y = s.getY();
                z = s.getZ() + 0.5;
            }
            lastX = n.getX();
            lastZ = n.getZ();
            double dx = n.getX() - x, dz = n.getZ() - z;
            timeout = 160 + (int) (Math.sqrt(dx * dx + dz * dz) * 30);
            if (close(n, 0.5, 1.6)) {
                succeed(posJson(n));
                return;
            }
            if (exact) timeout = 60 + (int) (Math.sqrt(dx * dx + dz * dz) * 30);
            if (!n.getNavigation().moveTo(x, y, z, n.travelSpeed())) {
                clearAhead(n);
                if (!n.getNavigation().moveTo(x, y, z, n.travelSpeed())) {
                    if (exact) return; // run() steers straight at the target
                    if (close(n, 1.5, 4)) succeed(posJson(n));
                    else fail("no path to (" + (int) Math.floor(x) + ", " + (int) y + ", " + (int) Math.floor(z) + ")");
                }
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
            if (nav.isDone() && exact) {
                n.getMoveControl().setWantedPosition(x, y, z, n.travelSpeed());
                if (ticks > timeout) fail("timed out while walking");
                return;
            }
            if (nav.isDone()) {
                if (close(n, 1.6, 5)) {
                    succeed(posJson(n));
                    return;
                }
                clearAhead(n);
                if (retries++ < 4 && nav.moveTo(x, y, z, n.travelSpeed())) return;
                fail("blocked: could not reach target");
                return;
            }
            if (ticks % 20 == 0) {
                double moved = Math.hypot(n.getX() - lastX, n.getZ() - lastZ);
                lastX = n.getX();
                lastZ = n.getZ();
                if (moved < 0.25) {
                    clearAhead(n);
                    nav.moveTo(x, y, z, n.travelSpeed());
                }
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
        private double startX, startZ, dirX, dirZ;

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
            startX = n.getX();
            startZ = n.getZ();
            dirX = dx;
            dirZ = dz;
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
            inner.exact = true;
            inner.init(n);
            sync(n);
        }

        private void sync(NpcEntity n) {
            if (inner.error != null) {
                fail(inner.error);
            } else if (inner.result != null) {
                // the move only counts if the worker really travelled (about) the requested distance in that direction
                double moved = (n.getX() - startX) * dirX + (n.getZ() - startZ) * dirZ;
                if (moved < Math.max(0.5, steps - 1.0)) fail("the move did not happen: moved " + String.format("%.1f", Math.max(0, moved)) + " of " + steps + " blocks " + dir);
                else succeed(inner.result);
            }
        }

        @Override
        protected void run(NpcEntity n) {
            if (inner == null) return;
            inner.run(n);
            sync(n);
        }

        @Override
        public void cancel(NpcEntity n) {
            if (inner != null) inner.cancel(n);
        }
    }
    /** Line of sight like a player's: some point of the block must be reachable by a ray from the eyes without another block in between. */
    static boolean canSee(NpcEntity n, BlockPos pos) {
        var lvl = n.level();
        net.minecraft.world.phys.Vec3 eye = n.getEyePosition();
        double[][] pts = {{.5, .5, .5}, {.5, .02, .5}, {.5, .98, .5}, {.02, .5, .5}, {.98, .5, .5}, {.5, .5, .02}, {.5, .5, .98},
                {.1, .1, .1}, {.9, .1, .1}, {.1, .9, .1}, {.9, .9, .1}, {.1, .1, .9}, {.9, .1, .9}, {.1, .9, .9}, {.9, .9, .9}};
        for (double[] p : pts) {
            net.minecraft.world.phys.Vec3 to = new net.minecraft.world.phys.Vec3(pos.getX() + p[0], pos.getY() + p[1], pos.getZ() + p[2]);
            var hit = lvl.clip(new net.minecraft.world.level.ClipContext(eye, to, net.minecraft.world.level.ClipContext.Block.OUTLINE,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, n));
            if (hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK && hit.getBlockPos().equals(pos)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ mine

    public static final class Mine extends NpcAction {
        private final BlockPos pos;
        private int progress, total;
        private ItemStack tool = ItemStack.EMPTY;

        public Mine(BlockPos pos) {
            this.pos = pos;
        }

        /** Mining the block under our feet: slide to its centre so the worker drops into the hole instead of hovering on the rim. */
        private void centerOver(NpcEntity n) {
            if (pos.getX() != n.getBlockX() || pos.getZ() != n.getBlockZ() || pos.getY() >= n.getBlockY()) return;
            double dx = pos.getX() + 0.5 - n.getX(), dz = pos.getZ() + 0.5 - n.getZ();
            if (Math.abs(dx) < 0.05 && Math.abs(dz) < 0.05) return;
            n.setPos(n.getX() + Math.max(-0.08, Math.min(0.08, dx)), n.getY(), n.getZ() + Math.max(-0.08, Math.min(0.08, dz)));
        }

        @Override
        protected void init(NpcEntity n) {
            if (!ChunkLock.isUnlocked(pos)) {
                fail("that area is locked");
                return;
            }
            if (!n.canReach(pos)) {
                fail("out of reach (6 blocks max) - goto() closer first");
                return;
            }
            BlockState state = n.level().getBlockState(pos);
            if (state.isAir()) {
                succeed(new JsonObject());
                return;
            }
            if (!canSee(n, pos)) {
                fail("cannot see that block - something is in the way (move to where you can see it)");
                return;
            }
            float hardness = state.getDestroySpeed(n.level(), pos);
            if (hardness < 0) {
                fail("cannot break " + blockId(state));
                return;
            }
            // best tool in the inventory (bare hands if none helps); it is also shown in the NPC's hand
            float best = 1f;
            for (int i = 0; i < n.inventory.getContainerSize(); i++) {
                ItemStack s = n.inventory.getItem(i);
                if (s.isEmpty()) continue;
                float sp = s.getDestroySpeed(state);
                if (sp > best || (sp == best && tool.isEmpty() && s.isCorrectToolForDrops(state))) { best = sp; tool = s; }
            }
            if (!tool.isEmpty()) n.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, tool.copyWithCount(1)); // bare hands keep whatever was equipped
            boolean ok = !state.requiresCorrectToolForDrops() || (!tool.isEmpty() && tool.isCorrectToolForDrops(state));
            double perTick = best / hardness / (ok ? 30.0 : 100.0);
            total = (int) Math.max(3, Math.min(400, Math.ceil(1.0 / Math.max(perTick, 0.0001))));
        }

        @Override
        protected void run(NpcEntity n) {
            ServerLevel w = (ServerLevel) n.level();
            progress++;
            centerOver(n);
            n.getLookControl().setLookAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            if (!n.isSwinging()) n.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
            if (progress % 4 == 0 && !canSee(n, pos)) {
                w.destroyBlockProgress(n.getId(), pos, -1);
                fail("lost sight of the block");
                return;
            }
            w.destroyBlockProgress(n.getId(), pos, Math.min(9, progress * 10 / total));
            if (progress < total) return;

            w.destroyBlockProgress(n.getId(), pos, -1);
            BlockState state = w.getBlockState(pos);
            if (state.isAir()) {
                succeed(new JsonObject());
                return;
            }
            BlockEntity be = w.getBlockEntity(pos);
            List<ItemStack> drops = Block.getDrops(state, w, pos, be, n, tool.isEmpty() ? ItemStack.EMPTY : tool);
            w.destroyBlock(pos, false, n);
            centerOver(n);

            Map<String, Integer> got = new TreeMap<>();
            for (ItemStack drop : drops) {
                got.merge(BuiltInRegistries.ITEM.getKey(drop.getItem()).toString(), drop.getCount(), Integer::sum);
                Block.popResource(w, pos, drop); // drops stay in the world until the worker pickup()s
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
            if (ticks == 0) n.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(item));
            if (++ticks < 5) return;
            n.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
            n.inventory.removeItemType(item, 1);
            n.level().setBlock(pos, Block.byItem(item).defaultBlockState(), 3);
            Triggers.placed(n, pos, new ItemStack(item));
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

    /** One melee attack with whatever is in the main hand; succeeds with the target's health a few ticks later. */
    public static final class Attack extends NpcAction {
        private final int id;
        private int ticks;
        private net.minecraft.world.entity.LivingEntity target;

        public Attack(int id) { this.id = id; }

        @Override
        protected void init(NpcEntity n) {
            net.minecraft.world.entity.Entity e = n.level().getEntity(id);
            if (!(e instanceof net.minecraft.world.entity.LivingEntity le) || e.isRemoved() || !le.isAlive() || e == n) {
                fail("no such living entity (it may be dead or gone)");
                return;
            }
            if (!ChunkLock.isUnlocked(e.getX(), e.getZ())) { fail("that area is locked"); return; }
            if (n.distanceTo(e) - e.getBbWidth() / 2 > 3.0) { fail("out of reach (3 blocks max) - goto() closer first"); return; }
            if (!n.hasLineOfSight(e)) { fail("cannot see that entity - something is in the way"); return; }
            target = le;
            n.getNavigation().stop();
            n.lookAt(le, 360f, 360f);
            n.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
            n.doHurtTarget((net.minecraft.server.level.ServerLevel) n.level(), le);
        }

        @Override
        protected void run(NpcEntity n) {
            if (++ticks >= 10) {
                if (!target.isAlive()) Triggers.killed(n, target);
                succeed(new com.google.gson.JsonPrimitive(target.isAlive() ? (double) target.getHealth() : 0.0));
            }
        }
    }

    /** A single hop on the spot: jump, then wait until the NPC is back on the ground. */
    public static final class Jump extends NpcAction {
        private boolean jumped;
        private int ticks;

        @Override
        protected void run(NpcEntity n) {
            if (!jumped) {
                if (n.onGround()) {
                    n.getNavigation().stop();
                    n.setDeltaMovement(0, 0.42, 0);
                    jumped = true;
                    ticks = 0;
                } else if (++ticks > 60) fail("not standing on solid ground");
                return;
            }
            if (++ticks > 80) { fail("could not land"); return; }
            if (ticks > 2 && n.onGround()) succeed(JsonNull.INSTANCE);
        }
    }

    /** Jump and place a block under the NPC's feet, {@code amount} times, so it climbs straight up. */
    public static final class Pillar extends NpcAction {
        private final Item item;
        private final int amount;
        private int done, ticks;
        private int phase; // 0 = start jump, 1 = rising, 2 = landing
        private BlockPos column;
        private int baseY;

        public Pillar(Item item, int amount) {
            this.item = item;
            this.amount = amount;
        }

        @Override
        protected void init(NpcEntity n) {
            if (amount < 1 || amount > 64) { fail("amount must be between 1 and 64"); return; }
            Block block = Block.byItem(item);
            if (block == Blocks.AIR) { fail(BuiltInRegistries.ITEM.getKey(item) + " is not a block"); return; }
            int have = n.inventory.countItem(item);
            if (have < amount) {
                fail("need " + amount + " " + BuiltInRegistries.ITEM.getKey(item) + " but only carrying " + have);
                return;
            }
            column = n.blockPosition();
            n.getNavigation().stop();
        }

        private void freeze(NpcEntity n) {
            var v = n.getDeltaMovement();
            n.setDeltaMovement(0, v.y, 0);
            n.getLookControl().setLookAt(column.getX() + 0.5, baseY, column.getZ() + 0.5);
        }

        @Override
        protected void run(NpcEntity n) {
            var lvl = n.level();
            if (phase == 0) {
                if (!n.onGround()) { if (++ticks > 60) fail("not standing on solid ground"); return; }
                baseY = n.getBlockY();
                BlockPos target = new BlockPos(column.getX(), baseY, column.getZ());
                if (!ChunkLock.isUnlocked(target)) { fail("that area is locked"); return; }
                if (lvl.isOutsideBuildHeight(target.above(2))) { fail("reached the build height limit"); return; }
                // room to jump: the block the head moves into must be free
                BlockPos head = target.above(2);
                if (!lvl.getBlockState(head).getCollisionShape(lvl, head).isEmpty()) { fail("no room above to jump (something is in the way)"); return; }
                n.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(item));
                n.setDeltaMovement(0, 0.42, 0);
                phase = 1;
                ticks = 0;
                return;
            }
            freeze(n);
            if (++ticks > 40) { fail("could not jump high enough to place the block"); return; }
            if (phase == 1) {
                // once the feet are above the block they stood in, drop a block into that space
                if (n.getY() < baseY + 1.0) return;
                BlockPos target = new BlockPos(column.getX(), baseY, column.getZ());
                if (!lvl.getBlockState(target).canBeReplaced()
                        || !lvl.isUnobstructed(Block.byItem(item).defaultBlockState(), target, CollisionContext.of(n))) {
                    fail("cannot place a block below (something is in the way)");
                    return;
                }
                n.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
                n.inventory.removeItemType(item, 1);
                lvl.setBlock(target, Block.byItem(item).defaultBlockState(), 3);
                done++;
                phase = 2;
                ticks = 0;
                return;
            }
            // landing on the new block
            if (n.onGround()) {
                if (done >= amount) { succeed(posJson(n)); return; }
                phase = 0;
                ticks = 0;
            }
        }
    }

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
