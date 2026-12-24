package dev.minecraftpy.script;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import dev.minecraftpy.ChunkLock;
import dev.minecraftpy.entity.NpcEntity;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Farming, block interaction and furnace work for workers (till, plant, harvest, use, interact, smelt, fuel). */
final class Farm {
    private Farm() {}

    interface Op { JsonElement run(NpcEntity n, ServerLevel w); }

    /** Does its work in init(), then takes a few ticks so scripts are paced like other actions. */
    static final class Do extends NpcAction {
        private final Op op;
        private int left;
        private JsonElement res = JsonNull.INSTANCE;

        Do(int ticks, Op op) { this.op = op; this.left = ticks; }

        @Override
        protected void init(NpcEntity n) {
            try {
                res = op.run(n, (ServerLevel) n.level());
                n.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
            } catch (NpcApi.ApiException e) {
                fail(e.getMessage());
            }
        }

        @Override
        protected void run(NpcEntity n) {
            if (--left <= 0) succeed(res);
        }
    }

    /** Casts a rod at water, waits for a bite, then puts the vanilla fishing loot into the inventory. */
    static final class Fish extends NpcAction {
        private final BlockPos pos;
        private int left;

        Fish(BlockPos pos) { this.pos = pos; }

        @Override
        protected void init(NpcEntity n) {
            try {
                reach(n, pos);
                ServerLevel w = (ServerLevel) n.level();
                if (!n.getMainHandItem().is(Items.FISHING_ROD)) throw new NpcApi.ApiException("equip a fishing rod first - equip(\"fishing_rod\")");
                if (!w.getFluidState(pos).is(FluidTags.WATER)) throw new NpcApi.ApiException("that is not water");
                if (!w.getBlockState(pos.above()).isAir()) throw new NpcApi.ApiException("the water must be open to the sky above - something is covering it");
                left = 100 + n.getRandom().nextInt(200);
                n.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
                w.playSound(null, pos, SoundEvents.FISHING_BOBBER_THROW, SoundSource.NEUTRAL, 0.5f, 1f);
            } catch (NpcApi.ApiException e) {
                fail(e.getMessage());
            }
        }

        @Override
        protected void run(NpcEntity n) {
            if (--left > 0) return;
            ServerLevel w = (ServerLevel) n.level();
            LootParams lp = new LootParams.Builder(w)
                    .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(pos))
                    .withParameter(LootContextParams.TOOL, n.getMainHandItem())
                    .withParameter(LootContextParams.THIS_ENTITY, n)
                    .withLuck(0f)
                    .create(LootContextParamSets.FISHING);
            LootTable table = w.getServer().reloadableRegistries().getLootTable(BuiltInLootTables.FISHING);
            Map<String, Integer> got = new TreeMap<>();
            for (ItemStack d : table.getRandomItems(lp)) {
                got.merge(BuiltInRegistries.ITEM.getKey(d.getItem()).toString(), d.getCount(), Integer::sum);
                ItemStack rest = n.inventory.addItem(d.copy());
                if (!rest.isEmpty()) Block.popResource(w, n.blockPosition(), rest);
            }
            n.inventory.setChanged();
            n.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
            w.playSound(null, pos, SoundEvents.FISHING_BOBBER_SPLASH, SoundSource.NEUTRAL, 0.5f, 1f);
            JsonObject o = new JsonObject();
            got.forEach(o::addProperty);
            succeed(o);
        }
    }

    static void reach(NpcEntity n, BlockPos pos) {
        if (!ChunkLock.isUnlocked(pos)) throw new NpcApi.ApiException("that area is locked");
        if (!n.canReach(pos)) throw new NpcApi.ApiException("out of reach (6 blocks max) - goto() closer first");
    }

    static String id(Block b) { return BuiltInRegistries.BLOCK.getKey(b).toString(); }

    // ------------------------------------------------------------------ crops

    static JsonElement till(NpcEntity n, ServerLevel w, BlockPos pos) {
        reach(n, pos);
        if (!n.getMainHandItem().is(ItemTags.HOES)) throw new NpcApi.ApiException("equip a hoe first - equip(\"*_hoe\")");
        Block b = w.getBlockState(pos).getBlock();
        BlockState to;
        if (b == Blocks.DIRT || b == Blocks.GRASS_BLOCK || b == Blocks.DIRT_PATH) to = Blocks.FARMLAND.defaultBlockState();
        else if (b == Blocks.COARSE_DIRT || b == Blocks.ROOTED_DIRT) to = Blocks.DIRT.defaultBlockState();
        else throw new NpcApi.ApiException("cannot till " + id(b));
        if (!w.getBlockState(pos.above()).isAir()) throw new NpcApi.ApiException("something is on top of that block");
        w.setBlock(pos, to, 3);
        w.playSound(null, pos, SoundEvents.HOE_TILL, SoundSource.BLOCKS, 1f, 1f);
        return JsonNull.INSTANCE;
    }

    static JsonElement plant(NpcEntity n, ServerLevel w, BlockPos soil, String query) {
        BlockPos above = soil.above();
        reach(n, above);
        for (Item cand : NpcApi.items(query)) {
            for (int i = 0; i < n.inventory.getContainerSize(); i++) {
                ItemStack st = n.inventory.getItem(i);
                if (st.isEmpty() || !st.is(cand) || !(cand instanceof BlockItem bi)) continue;
                BlockState state = bi.getBlock().defaultBlockState();
                if (!state.is(BlockTags.CROPS) && !state.is(BlockTags.SAPLINGS)) continue;
                if (!w.getBlockState(above).isAir()) throw new NpcApi.ApiException("the space above that block is not empty");
                if (!state.canSurvive(w, above))
                    throw new NpcApi.ApiException("cannot plant " + BuiltInRegistries.ITEM.getKey(cand) + " on " + id(w.getBlockState(soil).getBlock())
                            + (state.is(BlockTags.CROPS) ? " - till() it into farmland first" : ""));
                w.setBlock(above, state, 3);
                Triggers.placed(n, above, new ItemStack(cand));
                st.shrink(1);
                n.inventory.setChanged();
                w.playSound(null, above, SoundEvents.CROP_PLANTED, SoundSource.BLOCKS, 1f, 1f);
                return JsonNull.INSTANCE;
            }
        }
        throw new NpcApi.ApiException("you carry nothing plantable matching " + query);
    }

    static JsonElement harvest(NpcEntity n, ServerLevel w, BlockPos pos) {
        reach(n, pos);
        BlockState st = w.getBlockState(pos);
        if (st.is(Blocks.FARMLAND)) { pos = pos.above(); st = w.getBlockState(pos); }
        boolean ripe;
        if (st.getBlock() instanceof CropBlock cb) {
            if (!cb.isMaxAge(st)) throw new NpcApi.ApiException("not fully grown yet");
            ripe = true;
        } else ripe = st.is(Blocks.MELON) || st.is(Blocks.PUMPKIN);
        if (!ripe) throw new NpcApi.ApiException("nothing ready to harvest at that position");
        List<ItemStack> drops = Block.getDrops(st, w, pos, w.getBlockEntity(pos), n, n.getMainHandItem());
        w.destroyBlock(pos, false, n);
        Map<String, Integer> got = new TreeMap<>();
        for (ItemStack d : drops) {
            got.merge(BuiltInRegistries.ITEM.getKey(d.getItem()).toString(), d.getCount(), Integer::sum);
            Block.popResource(w, pos, d); // stays in the world until pickup()
        }
        JsonObject o = new JsonObject();
        got.forEach(o::addProperty);
        return o;
    }

    // ------------------------------------------------------------------ use / interact

    private static BlockHitResult hit(BlockPos pos) {
        return new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
    }

    /** Use the held item on a block (bone meal, flint and steel, buckets, placing blocks...). */
    static JsonElement use(NpcEntity n, ServerLevel w, BlockPos pos) {
        reach(n, pos);
        ItemStack held = n.getMainHandItem();
        if (held.isEmpty()) throw new NpcApi.ApiException("nothing in your hand - equip() an item first");
        FakePlayer fp = FakePlayer.get(w);
        fp.setPos(n.getX(), n.getY(), n.getZ());
        ItemStack stack = held.copyWithCount(1);
        fp.setItemInHand(InteractionHand.MAIN_HAND, stack);
        InteractionResult r;
        try {
            r = stack.useOn(new UseOnContext(w, fp, InteractionHand.MAIN_HAND, stack, hit(pos)));
        } catch (RuntimeException e) {
            throw new NpcApi.ApiException("cannot use that item there");
        } finally {
            fp.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        if (!r.consumesAction()) throw new NpcApi.ApiException("nothing happened");
        if (stack.isEmpty()) { // the item was used up (bone meal, a placed block...)
            for (int i = 0; i < n.inventory.getContainerSize(); i++) {
                ItemStack inv = n.inventory.getItem(i);
                if (!inv.isEmpty() && inv.is(held.getItem())) { inv.shrink(1); break; }
            }
            n.inventory.setChanged();
            if (n.inventoryCounts().getOrDefault(BuiltInRegistries.ITEM.getKey(held.getItem()).toString(), 0) == 0)
                n.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        }
        return JsonNull.INSTANCE;
    }

    /** Right-click a block with an empty hand: doors, trapdoors, fence gates, buttons, levers, ... */
    static JsonElement interact(NpcEntity n, ServerLevel w, BlockPos pos) {
        reach(n, pos);
        FakePlayer fp = FakePlayer.get(w);
        fp.setPos(n.getX(), n.getY(), n.getZ());
        InteractionResult r;
        try {
            r = w.getBlockState(pos).useWithoutItem(w, fp, hit(pos));
            fp.closeContainer();
        } catch (RuntimeException e) {
            throw new NpcApi.ApiException("cannot interact with that block");
        }
        if (!r.consumesAction()) throw new NpcApi.ApiException("nothing happens");
        return JsonNull.INSTANCE;
    }

    // ------------------------------------------------------------------ furnaces

    static AbstractFurnaceBlockEntity findFurnace(NpcEntity n, ServerLevel w) {
        BlockPos o = n.blockPosition();
        AbstractFurnaceBlockEntity best = null;
        double bd = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(o.offset(-6, -6, -6), o.offset(6, 6, 6))) {
            if (!ChunkLock.isUnlocked(p) || !n.canReach(p)) continue;
            BlockEntity be = w.getBlockEntity(p);
            if (be instanceof AbstractFurnaceBlockEntity f) {
                double d = n.distanceToSqr(Vec3.atCenterOf(p));
                if (d < bd) { bd = d; best = f; }
            }
        }
        if (best == null) throw new NpcApi.ApiException("no furnace within reach (6 blocks) - goto() closer first");
        return best;
    }

    /** Move up to {@code max} items matching {@code cands} from the inventory into a furnace slot. Returns how many moved. */
    private static int load(NpcEntity n, AbstractFurnaceBlockEntity f, int slot, List<Item> cands, int max) {
        int moved = 0;
        for (Item cand : cands) {
            for (int i = 0; i < n.inventory.getContainerSize() && moved < max; i++) {
                ItemStack st = n.inventory.getItem(i);
                if (st.isEmpty() || !st.is(cand) || !f.canPlaceItem(slot, st)) continue;
                ItemStack cur = f.getItem(slot);
                if (!cur.isEmpty() && !ItemStack.isSameItemSameComponents(cur, st)) continue;
                int space = st.getMaxStackSize() - cur.getCount();
                int m = Math.min(Math.min(space, st.getCount()), max - moved);
                if (m <= 0) continue;
                if (cur.isEmpty()) f.setItem(slot, st.copyWithCount(m)); else cur.grow(m);
                st.shrink(m);
                moved += m;
            }
            if (moved > 0) break; // one kind of item per call
        }
        n.inventory.setChanged();
        f.setChanged();
        return moved;
    }

    static JsonElement fuel(NpcEntity n, ServerLevel w, String query, int count) {
        AbstractFurnaceBlockEntity f = findFurnace(n, w);
        List<Item> cands = query == null ? fuelItems(n, f) : NpcApi.items(query);
        int moved = load(n, f, 1, cands, count);
        if (moved == 0) throw new NpcApi.ApiException(query == null ? "you carry no fuel" : "you carry no usable fuel matching " + query);
        return new com.google.gson.JsonPrimitive(moved);
    }

    private static List<Item> fuelItems(NpcEntity n, AbstractFurnaceBlockEntity f) {
        List<Item> out = new java.util.ArrayList<>();
        for (int i = 0; i < n.inventory.getContainerSize(); i++) {
            ItemStack st = n.inventory.getItem(i);
            if (!st.isEmpty() && f.canPlaceItem(1, st) && !out.contains(st.getItem())) out.add(st.getItem());
        }
        return out;
    }

    /** Loads items into a nearby furnace and waits until they are all smelted; the results go into the inventory. */
    static final class Smelt extends NpcAction {
        private final String query;
        private final int count;
        private AbstractFurnaceBlockEntity furnace;
        private final Map<String, Integer> made = new TreeMap<>();
        private int idle;
        private int lastIn = -1, lastOut = -1;

        Smelt(String query, int count) { this.query = query; this.count = count; }

        @Override
        protected void init(NpcEntity n) {
            try {
                furnace = findFurnace(n, (ServerLevel) n.level());
                if (furnace.getItem(1).isEmpty() && !n.level().getBlockState(furnace.getBlockPos()).getValue(net.minecraft.world.level.block.AbstractFurnaceBlock.LIT))
                    throw new NpcApi.ApiException("the furnace has no fuel - fuel() it first");
                if (load(n, furnace, 0, NpcApi.items(query), count) == 0)
                    throw new NpcApi.ApiException("you carry nothing smeltable matching " + query + " (or the furnace is busy with something else)");
            } catch (NpcApi.ApiException e) {
                fail(e.getMessage());
            }
        }

        @Override
        protected void run(NpcEntity n) {
            ItemStack out = furnace.getItem(2);
            if (!out.isEmpty()) {
                String key = BuiltInRegistries.ITEM.getKey(out.getItem()).toString();
                made.merge(key, out.getCount(), Integer::sum);
                ItemStack rest = n.inventory.addItem(out.copy());
                if (!rest.isEmpty() && n.level() instanceof ServerLevel sl) n.spawnAtLocation(sl, rest);
                furnace.setItem(2, ItemStack.EMPTY);
            }
            int in = furnace.getItem(0).getCount();
            if (in == 0 && furnace.getItem(2).isEmpty()) {
                JsonObject o = new JsonObject();
                made.forEach(o::addProperty);
                succeed(o);
                return;
            }
            if (in == lastIn && made.values().stream().mapToInt(Integer::intValue).sum() == lastOut) {
                if (++idle > 600) fail("the furnace stalled (out of fuel?)");
            } else idle = 0;
            lastIn = in;
            lastOut = made.values().stream().mapToInt(Integer::intValue).sum();
        }
    }
}
