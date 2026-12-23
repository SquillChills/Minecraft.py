package dev.minecraftpy.script;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.minecraftpy.ChunkLock;
import dev.minecraftpy.entity.NpcEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Maps script requests ("op" + args) onto NPC behaviour. */
public final class NpcApi {
    private NpcApi() {}

    public static final class ApiException extends RuntimeException {
        public ApiException(String m) {
            super(m);
        }
    }

    // ---- argument helpers
    private static int i(JsonObject a, String k) {
        JsonElement e = a.get(k);
        if (e == null || e.isJsonNull()) throw new ApiException("missing argument '" + k + "'");
        return (int) Math.floor(e.getAsDouble());
    }

    private static String s(JsonObject a, String k) {
        JsonElement e = a.get(k);
        if (e == null || e.isJsonNull()) throw new ApiException("missing argument '" + k + "'");
        return e.getAsString();
    }

    private static BlockPos pos(JsonObject a) {
        return new BlockPos(i(a, "x"), i(a, "y"), i(a, "z"));
    }

    private static Item item(String id) {
        Identifier ident = Identifier.tryParse(id.contains(":") ? id : "minecraft:" + id);
        Item it = ident == null ? Items.AIR : BuiltInRegistries.ITEM.getValue(ident);
        if (it == Items.AIR) throw new ApiException("unknown item '" + id + "'");
        return it;
    }

    /** One item id, or - when the query has a "*" - every item whose id contains the rest of the query (same rule as blocks()). */
    private static NpcEntity worker(String name) {
        for (NpcEntity w : NpcEntity.REGISTRY) if (!w.isRemoved() && w.getNpcName().equalsIgnoreCase(name)) return w;
        throw new ApiException("no worker named '" + name + "'");
    }

    static List<Item> items(String query) {
        if (!query.contains("*")) return List.of(item(query));
        String needle = query.replace("*", "");
        List<Item> out = new ArrayList<>();
        for (Item it : BuiltInRegistries.ITEM) {
            if (it == Items.AIR) continue;
            if (BuiltInRegistries.ITEM.getKey(it).toString().contains(needle)) out.add(it);
        }
        if (out.isEmpty()) throw new ApiException("no item matches '" + query + "'");
        out.sort(Comparator.comparing(it -> BuiltInRegistries.ITEM.getKey(it).toString()));
        return out;
    }

    private static boolean has(JsonObject a, String k) {
        return a.has(k) && !a.get(k).isJsonNull();
    }

    /** Returns a timed action for this op, or null if the op is instant. */
    public static NpcAction action(String op, JsonObject a) {
        return switch (op) {
            case "goto" -> new Actions.Move(i(a, "x"), i(a, "y"), i(a, "z"));
            case "move" -> new Actions.MoveDir(a.get("direction").getAsString(), a.has("steps") ? a.get("steps").getAsInt() : 1);
            case "mine" -> new Actions.Mine(pos(a));
            case "place" -> new Actions.Place(pos(a), item(s(a, "item")));
            case "deposit" -> new Actions.Transfer(true, pos(a),
                    has(a, "item") ? item(s(a, "item")) : null, has(a, "count") ? i(a, "count") : 0);
            case "withdraw" -> new Actions.Transfer(false, pos(a),
                    item(s(a, "item")), has(a, "count") ? i(a, "count") : 0);
            case "jump" -> new Actions.Jump();
            case "pillar" -> new Actions.Pillar(item(s(a, "item")), has(a, "amount") ? i(a, "amount") : 1);
            case "attack" -> new Actions.Attack(i(a, "target"));
            case "till" -> { BlockPos p = pos(a); yield new Farm.Do(8, (n, w) -> Farm.till(n, w, p)); }
            case "plant" -> { BlockPos p = pos(a); String sd = s(a, "seed"); yield new Farm.Do(8, (n, w) -> Farm.plant(n, w, p, sd)); }
            case "harvest" -> { BlockPos p = pos(a); yield new Farm.Do(8, (n, w) -> Farm.harvest(n, w, p)); }
            case "use" -> { BlockPos p = pos(a); yield new Farm.Do(6, (n, w) -> Farm.use(n, w, p)); }
            case "interact" -> { BlockPos p = pos(a); yield new Farm.Do(6, (n, w) -> Farm.interact(n, w, p)); }
            case "smelt" -> new Farm.Smelt(s(a, "item"), has(a, "count") ? Math.max(1, Math.min(64, i(a, "count"))) : 1);
            case "wait" -> new Actions.Wait(i(a, "ticks"));
            case "craft" -> new Crafting.Craft(items(s(a, "item")), s(a, "item"), has(a, "times") ? i(a, "times") : 1);
            default -> null;
        };
    }

    public static JsonElement instant(NpcEntity npc, String op, JsonObject a) {
        ServerLevel world = (ServerLevel) npc.level();
        switch (op) {
            case "pos":
                return Actions.posJson(npc);
            case "health": {
                if (!has(a, "target")) return new JsonPrimitive(npc.getHealth());
                net.minecraft.world.entity.Entity e = targetEntity(npc, world, a);
                if (e instanceof net.minecraft.world.entity.LivingEntity le && !e.isRemoved() && le.isAlive()
                        && (e instanceof net.minecraft.world.entity.player.Player || ChunkLock.isUnlocked(e.getX(), e.getZ())))
                    return new JsonPrimitive((double) le.getHealth());
                return new JsonPrimitive(0.0);
            }
            case "distance": {
                // same measure as the 6-block reach limit of mine() and place(): worker position to the block's centre
                BlockPos target;
                if (a.has("x") && a.get("x").isJsonPrimitive() && a.get("x").getAsJsonPrimitive().isString()) {
                    JsonArray hit = find(npc, world, a.get("x").getAsString(), 24, 1);
                    if (hit.isEmpty()) return JsonNull.INSTANCE;
                    JsonArray t = hit.get(0).getAsJsonArray();
                    target = new BlockPos(t.get(0).getAsInt(), t.get(1).getAsInt(), t.get(2).getAsInt());
                } else {
                    target = pos(a);
                }
                return new JsonPrimitive(Math.sqrt(npc.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(target))));
            }
            case "inventory": {
                JsonObject o = new JsonObject();
                for (Map.Entry<String, Integer> e : npc.inventoryCounts().entrySet()) o.addProperty(e.getKey(), e.getValue());
                return o;
            }
            case "skin": {
                String n = s(a, "name").trim();
                if (!n.isEmpty() && !n.matches("[A-Za-z0-9_]{1,16}"))
                    throw new ApiException("invalid player name: " + n);
                npc.setSkinName(n);
                return JsonNull.INSTANCE;
            }
            case "sneak": {
                boolean on = !has(a, "enabled") ? !npc.isShiftKeyDown()
                        : !(s(a, "enabled").equalsIgnoreCase("false") || s(a, "enabled").equals("0") || s(a, "enabled").equalsIgnoreCase("none"));
                npc.setShiftKeyDown(on);
                return new JsonPrimitive(on);
            }
            case "biome": {
                BlockPos bp = has(a, "x") && has(a, "y") && has(a, "z") ? pos(a) : npc.blockPosition();
                if (!ChunkLock.isUnlocked(bp)) throw new ApiException("that area is locked");
                return new JsonPrimitive(world.getBiome(bp).unwrapKey().map(k -> k.identifier().toString()).orElse("unknown"));
            }
            case "weather": {
                BlockPos wp = npc.blockPosition();
                String w = "clear";
                if (world.isRaining() && world.canSeeSky(wp)) {
                    var p = world.getBiome(wp).value().getPrecipitationAt(wp, world.getSeaLevel());
                    if (p == net.minecraft.world.level.biome.Biome.Precipitation.SNOW) w = "snow";
                    else if (p == net.minecraft.world.level.biome.Biome.Precipitation.RAIN) w = world.isThundering() ? "thunder" : "rain";
                }
                return new JsonPrimitive(w);
            }
            case "time":
                return new JsonPrimitive(Math.floorMod(world.getDefaultClockTime(), 24000L));
            case "light": {
                BlockPos lp = has(a, "x") && has(a, "y") && has(a, "z") ? pos(a) : npc.blockPosition();
                if (!ChunkLock.isUnlocked(lp)) throw new ApiException("that area is locked");
                if (!world.hasChunk(lp.getX() >> 4, lp.getZ() >> 4)) throw new ApiException("that area is not loaded");
                return new JsonPrimitive(world.getMaxLocalRawBrightness(lp));
            }
            case "player_pos": {
                net.minecraft.world.entity.player.Player pl = world.getNearestPlayer(npc, -1.0);
                if (pl == null) throw new ApiException("no player is online");
                JsonObject po = new JsonObject();
                po.addProperty("x", pl.blockPosition().getX());
                po.addProperty("y", pl.blockPosition().getY());
                po.addProperty("z", pl.blockPosition().getZ());
                return po;
            }
            case "fuel":
                return Farm.fuel(npc, world, has(a, "item") ? s(a, "item") : null, has(a, "count") ? Math.max(1, i(a, "count")) : 64);
            case "drop": {
                String q = s(a, "item");
                int want = has(a, "count") ? Math.max(1, i(a, "count")) : Integer.MAX_VALUE;
                int dropped = 0;
                outer:
                for (Item cand : items(q)) {
                    for (int k = 0; k < npc.inventory.getContainerSize(); k++) {
                        net.minecraft.world.item.ItemStack st = npc.inventory.getItem(k);
                        if (st.isEmpty() || !st.is(cand)) continue;
                        int m = Math.min(st.getCount(), want - dropped);
                        npc.spawnAtLocation(world, st.copyWithCount(m));
                        st.shrink(m);
                        dropped += m;
                        if (dropped >= want) break outer;
                    }
                    if (dropped > 0) break; // one kind of item per call
                }
                npc.inventory.setChanged();
                if (dropped == 0) throw new ApiException("you do not carry " + q);
                return new JsonPrimitive(dropped);
            }
            case "pickup": {
                double r = has(a, "radius") ? Math.max(1, Math.min(6, a.get("radius").getAsDouble())) : 3.0;
                Map<String, Integer> got = new java.util.TreeMap<>();
                for (net.minecraft.world.entity.item.ItemEntity ie : world.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                        npc.getBoundingBox().inflate(r), e -> !e.isRemoved() && e.distanceTo(npc) <= r && ChunkLock.isUnlocked(e.getX(), e.getZ()))) {
                    net.minecraft.world.item.ItemStack st = ie.getItem();
                    int before = st.getCount();
                    int ins = Actions.insert(npc.inventory, st.copy());
                    if (ins <= 0) continue;
                    got.merge(BuiltInRegistries.ITEM.getKey(st.getItem()).toString(), ins, Integer::sum);
                    if (ins >= before) ie.discard(); else st.shrink(ins);
                }
                JsonObject po = new JsonObject();
                got.forEach(po::addProperty);
                return po;
            }
            case "workers": {
                JsonArray arr = new JsonArray();
                for (NpcEntity w : NpcEntity.REGISTRY) {
                    if (w == npc || w.isRemoved()) continue;
                    JsonObject o = new JsonObject();
                    o.addProperty("name", w.getNpcName());
                    o.addProperty("x", w.getBlockX());
                    o.addProperty("y", w.getBlockY());
                    o.addProperty("z", w.getBlockZ());
                    ScriptSession ss = ScriptSession.of(w);
                    o.addProperty("status", !ScriptSession.isRunning(w) ? "idle" : (ss != null && !ss.activity().isEmpty() ? "waiting" : "running"));
                    arr.add(o);
                }
                return arr;
            }
            case "send": {
                NpcEntity t = worker(s(a, "worker"));
                if (t.inbox.size() >= 256) throw new ApiException(t.getNpcName() + "'s inbox is full");
                t.inbox.add(new String[]{npc.getNpcName(), s(a, "msg")});
                return JsonNull.INSTANCE;
            }
            case "recv": {
                String[] m = npc.inbox.poll();
                if (m == null) return JsonNull.INSTANCE;
                JsonObject ro = new JsonObject();
                ro.addProperty("from", m[0]);
                ro.addProperty("msg", m[1]);
                return ro;
            }
            case "run": {
                NpcEntity t = worker(s(a, "worker"));
                if (t == npc) throw new ApiException("a worker cannot run its own script - use a loop instead");
                String own = ScriptStore.WORKER_DIR + t.getNpcName().toLowerCase();
                String sn = has(a, "script") ? s(a, "script") : own;
                if (!ScriptStore.validName(sn) || !ScriptStore.exists(sn)) throw new ApiException("no script named '" + sn + "'");
                if (ScriptStore.isWorkerScript(sn) && !sn.equals(own)) throw new ApiException("'" + sn + "' belongs to another worker");
                if (sn.equals(own)) t.setScriptName(sn);
                ScriptSession.start(t, sn, world.getServer());
                return JsonNull.INSTANCE;
            }
            case "stop": {
                NpcEntity t = worker(s(a, "worker"));
                ScriptSession.stopFor(t, "stopped by " + npc.getNpcName());
                return JsonNull.INSTANCE;
            }
            case "hunger": {
                if (!has(a, "target")) return new JsonPrimitive(npc.getFoodLevel());
                net.minecraft.world.entity.Entity e = targetEntity(npc, world, a);
                if (e instanceof net.minecraft.world.entity.player.Player pl) return new JsonPrimitive(pl.getFoodData().getFoodLevel());
                if (e instanceof NpcEntity w) return new JsonPrimitive(w.getFoodLevel());
                throw new ApiException("that entity has no hunger");
            }
            case "eat": {
                List<Item> cands = new ArrayList<>();
                if (has(a, "item")) cands.addAll(items(s(a, "item")));
                else for (Item it : BuiltInRegistries.ITEM) if (it.components().has(net.minecraft.core.component.DataComponents.FOOD)) cands.add(it);
                if (npc.eatItem(cands) == null) throw new ApiException(has(a, "item") ? "you do not carry any " + s(a, "item") + " to eat" : "you carry no food");
                return new JsonPrimitive(npc.getFoodLevel());
            }
            case "equip": {
                String id = npc.equipItem(items(s(a, "item")));
                if (id == null) throw new ApiException("you do not carry " + s(a, "item"));
                return JsonNull.INSTANCE;
            }
            case "count": {
                String id = s(a, "item");
                return new JsonPrimitive(npc.inventoryCounts().getOrDefault(id.contains(":") ? id : "minecraft:" + id, 0));
            }
            case "cost":
                return Crafting.getCost(npc, items(s(a, "item")), s(a, "item"));
            case "say":
                npc.setSay(s(a, "msg"));
                    dev.minecraftpy.net.AdminHandler.log(npc, "[say] " + s(a, "msg"));
                return JsonNull.INSTANCE;
            case "block_at": {
                BlockPos p = pos(a);
                if (!ChunkLock.isUnlocked(p)) throw new ApiException("that area is locked");
                if (!world.hasChunk(p.getX() >> 4, p.getZ() >> 4)) throw new ApiException("that area is not loaded");
                return new JsonPrimitive(Actions.blockId(world.getBlockState(p)));
            }
            case "surface_y": {
                int x = i(a, "x"), z = i(a, "z");
                if (!ChunkLock.isUnlocked(x >> 4, z >> 4)) throw new ApiException("that area is locked");
                if (!world.hasChunk(x >> 4, z >> 4)) throw new ApiException("that area is not loaded");
                return new JsonPrimitive(world.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z));
            }
            case "entities":
                return findEntities(npc, world, has(a, "type") ? s(a, "type") : "",
                        Math.max(1, Math.min(24, has(a, "radius") ? i(a, "radius") : 16)),
                        Math.max(1, Math.min(256, has(a, "limit") ? i(a, "limit") : 32)));
            case "blocks":
                return find(npc, world, s(a, "block"),
                        Math.max(1, Math.min(24, has(a, "radius") ? i(a, "radius") : 16)),
                        Math.max(1, Math.min(256, has(a, "limit") ? i(a, "limit") : 32)));
            default:
                throw new ApiException("unknown command '" + op + "'");
        }
    }

    /** The entity a health()/hunger() target argument names: "player" = the nearest player, otherwise an entity id. */
    private static net.minecraft.world.entity.Entity targetEntity(NpcEntity npc, ServerLevel world, JsonObject a) {
        com.google.gson.JsonPrimitive t = a.get("target").getAsJsonPrimitive();
        if (t.isString()) {
            net.minecraft.world.entity.Entity pl = world.getNearestPlayer(npc, -1.0);
            if (pl == null) throw new ApiException("no player is online");
            return pl;
        }
        return world.getEntity(t.getAsInt());
    }

    private static JsonArray findEntities(NpcEntity npc, ServerLevel world, String query, int radius, int limit) {
        boolean pattern = query.contains("*");
        String needle = pattern ? query.replace("*", "") : (query.isEmpty() || query.contains(":") ? query : "minecraft:" + query);
        List<net.minecraft.world.entity.Entity> found = new ArrayList<>();
        for (net.minecraft.world.entity.Entity e : world.getEntities(npc, npc.getBoundingBox().inflate(radius))) {
            if (e.isRemoved() || e.distanceToSqr(npc) > (double) radius * radius) continue;
            if (!ChunkLock.isUnlocked(e.getX(), e.getZ())) continue;
            String id = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
            if (!query.isEmpty() && !(pattern ? id.contains(needle) : id.equals(needle))) continue;
            found.add(e);
        }
        found.sort(Comparator.comparingDouble(e -> e.distanceToSqr(npc)));
        JsonArray out = new JsonArray();
        for (net.minecraft.world.entity.Entity e : found) {
            if (out.size() >= limit) break;
            JsonObject o = new JsonObject();
            o.addProperty("id", e.getId());
            o.addProperty("type", BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
            o.addProperty("x", e.getX());
            o.addProperty("y", e.getY());
            o.addProperty("z", e.getZ());
            o.addProperty("distance", Math.sqrt(e.distanceToSqr(npc)));
            out.add(o);
        }
        return out;
    }

    private static JsonArray find(NpcEntity npc, ServerLevel world, String query, int radius, int limit) {
        boolean pattern = query.contains("*");
        String needle = pattern ? query.replace("*", "") : (query.contains(":") ? query : "minecraft:" + query);
        BlockPos origin = npc.blockPosition();
        List<BlockPos> hits = new ArrayList<>();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int x = origin.getX() + dx, z = origin.getZ() + dz;
                if (!world.hasChunk(x >> 4, z >> 4) || !ChunkLock.isUnlocked(x >> 4, z >> 4)) continue;
                for (int dy = -radius; dy <= radius; dy++) {
                    int y = origin.getY() + dy;
                    if (y < world.getMinY() || y >= world.getMinY() + world.getHeight()) continue;
                    m.set(x, y, z);
                    BlockState st = world.getBlockState(m);
                    if (st.isAir()) continue;
                    String id = BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString();
                    if (pattern ? id.contains(needle) : id.equals(needle)) hits.add(m.immutable());
                }
            }
        }
        hits.sort(Comparator.comparingDouble(p -> p.distSqr(origin)));
        JsonArray out = new JsonArray();
        for (int k = 0; k < Math.min(limit, hits.size()); k++) {
            BlockPos p = hits.get(k);
            JsonArray t = new JsonArray();
            t.add(p.getX());
            t.add(p.getY());
            t.add(p.getZ());
            out.add(t);
        }
        return out;
    }
}
