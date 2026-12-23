package dev.minecraftpy.script;

import com.google.gson.JsonObject;
import dev.minecraftpy.ChunkLock;
import dev.minecraftpy.entity.NpcEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Crafting for workers: 2x2 recipes anywhere, 3x3 recipes only with a crafting table within reach. */
public final class Crafting {
    private Crafting() {}

    /** One crafting recipe, flattened: what it makes and which ingredients it eats (one entry per item needed). */
    public record Recipe(String id, Item result, int count, List<Ingredient> ingredients, boolean needsBench) {}

    private static List<Recipe> cache;
    private static Object cacheOwner;

    private static synchronized List<Recipe> all(ServerLevel w) {
        var mgr = w.getServer().getRecipeManager();
        if (cache != null && cacheOwner == mgr) return cache;
        List<Recipe> out = new ArrayList<>();
        for (RecipeHolder<?> h : mgr.getRecipes()) {
            if (!(h.value() instanceof CraftingRecipe cr) || cr.isSpecial()) continue;
            Item result = null;
            int count = 1;
            for (RecipeDisplay d : cr.display()) {
                SlotDisplay sd = d.result();
                if (sd instanceof SlotDisplay.ItemStackSlotDisplay is) { result = is.stack().item().value(); count = is.stack().count(); break; }
                if (sd instanceof SlotDisplay.ItemSlotDisplay i) { result = i.item().value(); break; }
            }
            if (result == null) continue;
            List<Ingredient> ings = new ArrayList<>();
            boolean bench;
            if (cr instanceof ShapedRecipe sr) {
                for (var o : sr.getIngredients()) o.ifPresent(ings::add);
                bench = sr.getWidth() > 2 || sr.getHeight() > 2;
            } else {
                ings.addAll(cr.placementInfo().ingredients());
                bench = ings.size() > 4;
            }
            if (ings.isEmpty()) continue;
            out.add(new Recipe(h.id().identifier().toString(), result, count, ings, bench));
        }
        out.sort(Comparator.comparing(Recipe::needsBench).thenComparing(r -> r.ingredients().size()).thenComparing(Recipe::id));
        cache = out;
        cacheOwner = mgr;
        return out;
    }

    public static List<Recipe> recipesFor(ServerLevel w, Item item) {
        List<Recipe> l = new ArrayList<>();
        for (Recipe r : all(w)) if (r.result() == item) l.add(r);
        return l;
    }

    private static String id(Item i) { return BuiltInRegistries.ITEM.getKey(i).toString(); }

    /** The concrete item for an ingredient: something the NPC carries if possible, else the first match. */
    private static Item pick(Ingredient ing, Map<Item, Integer> have) {
        Item fallback = null;
        for (Map.Entry<Item, Integer> e : have.entrySet()) if (e.getValue() > 0 && ing.acceptsItem(BuiltInRegistries.ITEM.wrapAsHolder(e.getKey()))) return e.getKey();
        for (Holder<Item> h : BuiltInRegistries.ITEM.listElements().sorted(Comparator.comparing((Holder.Reference<Item> x) -> x.key().identifier().toString().startsWith("minecraft:oak_") ? 0 : 1).thenComparing(x -> x.key().identifier().toString())).toList()) {
            if (ing.acceptsItem(h)) { fallback = h.value(); break; }
        }
        return fallback;
    }

    private static Map<Item, Integer> haveMap(NpcEntity n) {
        Map<Item, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < n.inventory.getContainerSize(); i++) {
            ItemStack s = n.inventory.getItem(i);
            if (!s.isEmpty()) m.merge(s.getItem(), s.getCount(), Integer::sum);
        }
        return m;
    }

    /** What one craft of {@code r} costs this NPC, as concrete items (null entries = impossible ingredient). */
    private static Map<Item, Integer> cost(Recipe r, Map<Item, Integer> have) {
        Map<Item, Integer> work = new LinkedHashMap<>(have);
        Map<Item, Integer> need = new LinkedHashMap<>();
        for (Ingredient ing : r.ingredients()) {
            Item it = pick(ing, work);
            if (it == null) return null;
            need.merge(it, 1, Integer::sum);
            work.merge(it, -1, Integer::sum);
        }
        return need;
    }

    /** Cost of the first of {@code candidates} the worker can afford (else of the first craftable one). */
    public static JsonObject getCost(NpcEntity n, List<Item> candidates, String label) {
        Map<Item, Integer> have = haveMap(n);
        Recipe chosen = null, firstAny = null;
        outer:
        for (Item cand : candidates) {
            for (Recipe r : recipesFor((ServerLevel) n.level(), cand)) {
                if (firstAny == null) firstAny = r;
                Map<Item, Integer> c = cost(r, have);
                if (c != null && affordable(c, have)) { chosen = r; break outer; }
            }
        }
        if (chosen == null) chosen = firstAny;
        if (chosen == null) {
            throw new NpcApi.ApiException(candidates.size() == 1 ? id(candidates.get(0)) + " cannot be crafted" : "nothing matching '" + label + "' can be crafted");
        }
        Map<Item, Integer> c = cost(chosen, have);
        JsonObject o = new JsonObject();
        if (c != null) {
            Map<String, Integer> sorted = new TreeMap<>();
            c.forEach((k, v) -> sorted.put(id(k), v));
            sorted.forEach(o::addProperty);
        }
        return o;
    }

    private static boolean affordable(Map<Item, Integer> c, Map<Item, Integer> have) {
        for (var e : c.entrySet()) if (have.getOrDefault(e.getKey(), 0) < e.getValue()) return false;
        return true;
    }

    public static boolean benchInReach(NpcEntity n) {
        BlockPos c = n.blockPosition();
        for (int dx = -6; dx <= 6; dx++) for (int dy = -6; dy <= 6; dy++) for (int dz = -6; dz <= 6; dz++) {
            BlockPos p = c.offset(dx, dy, dz);
            if (n.level().getBlockState(p).is(Blocks.CRAFTING_TABLE) && n.canReach(p)) return true;
        }
        return false;
    }

    public static final class Craft extends NpcAction {
        private final List<Item> candidates;
        private final String label;
        private final int times;
        private Item item;
        private int ticks, done;
        private int produced;

        /** Crafts the first of {@code candidates} the worker can make right now (one item, or everything a "*" pattern matched). */
        public Craft(List<Item> candidates, String label, int times) {
            this.candidates = candidates;
            this.label = label;
            this.times = Math.max(1, Math.min(64, times));
        }

        private Recipe chosen;

        @Override
        protected void init(NpcEntity n) {
            Map<Item, Integer> have = haveMap(n);
            boolean bench = benchInReach(n);
            boolean anyRecipe = false, blockedByBench = false, allNeedBench = true;
            outer:
            for (Item cand : candidates) {
                List<Recipe> rs = recipesFor((ServerLevel) n.level(), cand);
                for (Recipe r : rs) {
                    anyRecipe = true;
                    if (!r.needsBench()) allNeedBench = false;
                    if (r.needsBench() && !bench) { blockedByBench = true; continue; }
                    Map<Item, Integer> c = cost(r, have);
                    if (c != null && affordable(c, have)) { item = cand; chosen = r; break outer; }
                }
            }
            if (chosen == null) {
                if (!anyRecipe) fail(candidates.size() == 1 ? id(candidates.get(0)) + " cannot be crafted" : "nothing matching '" + label + "' can be crafted");
                else if (blockedByBench && allNeedBench) fail(label + " needs a crafting table within reach (6 blocks) - craft(\"crafting_table\") and place() it next to you");
                else fail("not enough materials for " + label + " - see cost()");
            }
        }

        @Override
        protected void run(NpcEntity n) {
            if (chosen == null) return;
            ticks++;
            if (ticks % 10 != 0) {
                if (ticks % 5 == 1) n.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
                return;
            }
            Map<Item, Integer> have = haveMap(n);
            Map<Item, Integer> c = cost(chosen, have);
            if (c == null || !affordable(c, have)) {
                if (done == 0) fail("not enough materials for " + id(item));
                else finish();
                return;
            }
            for (var e : c.entrySet()) n.inventory.removeItemType(e.getKey(), e.getValue());
            ItemStack out = new ItemStack(item, chosen.count());
            int ins = Actions.insert(n.inventory, out);
            if (ins < out.getCount()) n.spawnAtLocation((ServerLevel) n.level(), out.copyWithCount(out.getCount() - ins));
            produced += chosen.count();
            if (++done >= times) finish();
        }

        private void finish() {
            JsonObject o = new JsonObject();
            o.addProperty(id(item), produced);
            succeed(o);
        }
    }
}
