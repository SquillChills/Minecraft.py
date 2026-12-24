package dev.minecraftpy;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecraftpy.net.AdminHandler;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementType;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Per-world progression: the credit balance, what has been bought in the {@link UnlockTree}, and which advancements have
 * already paid out. Credits come from advancements - vanilla ones and the Minecraft.py ones in this mod's data pack - so
 * workers progress the player by doing what the advancements ask (see {@link Triggers}). In Sandbox worlds everything is
 * unlocked and free; in non-Minecraft.py worlds nothing is restricted.
 */
public final class Progress {
    /** Credits a new Progression world starts with: enough for the first purchase. */
    public static final int START_CREDITS = 2;

    private static MinecraftServer server;
    private static DevWorld.Mode mode = DevWorld.Mode.NONE;
    private static int credits;
    private static int chunksClaimed;
    private static final Set<String> UNLOCKED = new LinkedHashSet<>();
    private static final Set<String> CLAIMED = new LinkedHashSet<>();
    private static boolean dirty;

    /** Vanilla advancements a worker can actually earn, shown next to the Minecraft.py ones as suggested goals. */
    private static final List<String> VANILLA_GOALS = List.of("story/mine_stone", "story/upgrade_tools", "story/smelt_iron", "story/obtain_armor",
            "story/iron_tools", "story/mine_diamond", "story/shiny_gear", "story/form_obsidian", "story/lava_bucket", "husbandry/plant_seed",
            "adventure/kill_a_mob", "adventure/kill_all_mobs");

    private Progress() {}

    // ------------------------------------------------------------------ lifecycle

    private static Path file(MinecraftServer s) {
        return s.getWorldPath(LevelResource.ROOT).resolve("minecraft_py").resolve("progress.json");
    }

    public static void load(MinecraftServer s) {
        server = s;
        mode = DevWorld.mode(s);
        credits = START_CREDITS;
        chunksClaimed = 0;
        UNLOCKED.clear();
        CLAIMED.clear();
        dirty = false;
        if (mode != DevWorld.Mode.PROGRESSION) return;
        try {
            if (Files.exists(file(s))) {
                JsonObject o = JsonParser.parseString(Files.readString(file(s))).getAsJsonObject();
                credits = o.get("credits").getAsInt();
                chunksClaimed = o.has("chunksClaimed") ? o.get("chunksClaimed").getAsInt() : 0;
                for (var e : o.getAsJsonArray("unlocked")) if (UnlockTree.get(e.getAsString()) != null) UNLOCKED.add(e.getAsString());
                for (var e : o.getAsJsonArray("claimed")) CLAIMED.add(e.getAsString());
            }
        } catch (Exception e) {
            MinecraftPyMod.LOG.warn("Could not read progress.json; starting fresh", e);
        }
    }

    public static void unload() {
        if (server != null && dirty) save();
        server = null;
        mode = DevWorld.Mode.NONE;
    }

    private static void save() {
        if (server == null || mode != DevWorld.Mode.PROGRESSION) return;
        JsonObject o = new JsonObject();
        o.addProperty("credits", credits);
        o.addProperty("chunksClaimed", chunksClaimed);
        JsonArray u = new JsonArray(), c = new JsonArray();
        UNLOCKED.forEach(u::add);
        CLAIMED.forEach(c::add);
        o.add("unlocked", u);
        o.add("claimed", c);
        try {
            Files.createDirectories(file(server).getParent());
            Files.writeString(file(server), o.toString());
            dirty = false;
        } catch (IOException e) {
            MinecraftPyMod.LOG.error("Could not save progress.json", e);
        }
    }

    // ------------------------------------------------------------------ queries

    public static boolean active() { return mode != DevWorld.Mode.NONE; }

    public static boolean sandbox() { return mode == DevWorld.Mode.SANDBOX; }

    /** True when restrictions apply at all (Progression worlds only). */
    public static boolean restricted() { return mode == DevWorld.Mode.PROGRESSION; }

    public static boolean has(String nodeId) { return !restricted() || UNLOCKED.contains(nodeId); }

    /** Null if the API may be used, otherwise the NpcError message to raise. */
    public static String lockReason(String api) {
        if (!restricted()) return null;
        UnlockTree.Node n = UnlockTree.forApi(api);
        if (n == null || UNLOCKED.contains(n.id())) return null;
        return "'" + api + "' is locked - unlock \"" + n.name() + "\" in the Unlock Tree (" + n.cost()
                + (n.cost() == 1 ? " credit" : " credits") + "; workers earn credits by completing advancements)";
    }

    public static int workerLimit() {
        if (!restricted()) return Integer.MAX_VALUE;
        int lim = 1;
        for (String id : UNLOCKED) lim = Math.max(lim, UnlockTree.get(id).workers());
        return lim;
    }

    public static int permits() {
        int p = 0;
        for (String id : UNLOCKED) p += UnlockTree.get(id).chunks();
        return Math.max(0, p - chunksClaimed);
    }

    public static int credits() { return credits; }

    // ------------------------------------------------------------------ actions

    /** Returns an error message, or null on success. */
    public static String unlock(String id) {
        if (!restricted()) return "Everything is already unlocked in this world.";
        UnlockTree.Node n = UnlockTree.get(id);
        if (n == null) return "Unknown unlock.";
        if (UNLOCKED.contains(id)) return "Already unlocked.";
        for (String req : n.requires()) if (!UNLOCKED.contains(req)) return "Unlock \"" + UnlockTree.get(req).name() + "\" first.";
        if (credits < n.cost()) return "Not enough credits: " + n.name() + " costs " + n.cost() + ", you have " + credits + ".";
        credits -= n.cost();
        UNLOCKED.add(id);
        save();
        return null;
    }

    /** Claims the chunk at (cx, cz) with a permit (free in Sandbox worlds). Returns an error message, or null on success. */
    public static String claimChunk(int cx, int cz) {
        if (!ChunkLock.active()) return "Chunks are not locked in this world.";
        if (ChunkLock.isUnlocked(cx, cz)) return "That chunk is already unlocked.";
        boolean adjacent = ChunkLock.isUnlocked(cx + 1, cz) || ChunkLock.isUnlocked(cx - 1, cz) || ChunkLock.isUnlocked(cx, cz + 1) || ChunkLock.isUnlocked(cx, cz - 1);
        if (!adjacent) return "You can only claim a chunk next to land you already own.";
        if (restricted()) {
            if (permits() < 1) return "No chunk permits left - buy a \"Land Claim\" in the Unlock Tree.";
            chunksClaimed++;
            save();
        }
        ChunkLock.unlock(cx, cz);
        return null;
    }

    // ------------------------------------------------------------------ advancements -> credits

    private static List<ServerPlayer> owners() {
        List<ServerPlayer> out = new ArrayList<>();
        if (server != null) for (ServerPlayer p : server.getPlayerList().getPlayers()) if (AdminHandler.canAdmin(server, p)) out.add(p);
        return out;
    }

    private static int rewardOf(AdvancementType t) {
        return t == AdvancementType.CHALLENGE ? 5 : t == AdvancementType.GOAL ? 3 : 1;
    }

    private static boolean counts(AdvancementHolder h) {
        return h.value().display().isPresent() && h.value().parent().isPresent();
    }

    private static boolean isDone(ServerPlayer p, AdvancementHolder h) {
        return p.getAdvancements().getOrStartProgress(h).isDone();
    }

    /** Called every second: pays out advancements that were completed since the last check. */
    public static void tick(MinecraftServer s) {
        if (server == null || !restricted() || s.getTickCount() % 20 != 0) return;
        List<ServerPlayer> owners = owners();
        if (owners.isEmpty()) return;
        boolean changed = false;
        for (AdvancementHolder h : s.getAdvancements().getAllAdvancements()) {
            if (!counts(h) || CLAIMED.contains(h.id().toString())) continue;
            for (ServerPlayer p : owners) {
                if (!isDone(p, h)) continue;
                int amount = rewardOf(h.value().display().get().type());
                CLAIMED.add(h.id().toString());
                credits += amount;
                changed = true;
                JsonObject m = new JsonObject();
                m.addProperty("t", "earned");
                m.addProperty("amount", amount);
                m.addProperty("title", h.value().display().get().title().getString());
                for (ServerPlayer o : owners) AdminHandler.send(o, m);
                break;
            }
        }
        if (changed) {
            save();
            broadcast();
        }
    }

    // ------------------------------------------------------------------ sync with the client

    public static void broadcast() {
        JsonObject m = message();
        for (ServerPlayer p : owners()) AdminHandler.send(p, m);
    }

    public static JsonObject message() {
        JsonObject m = new JsonObject();
        m.addProperty("t", "progress");
        m.addProperty("mode", mode.name().toLowerCase());
        m.addProperty("credits", credits);
        m.addProperty("workerLimit", restricted() ? workerLimit() : -1);
        m.addProperty("permits", restricted() ? permits() : -1);
        JsonArray u = new JsonArray();
        UNLOCKED.forEach(u::add);
        m.add("unlocked", u);
        JsonArray claimable = new JsonArray();
        if (ChunkLock.active()) {
            Set<Long> seen = new java.util.HashSet<>();
            for (long l : ChunkLock.unlockedChunks()) {
                int x = ChunkPos.getX(l), z = ChunkPos.getZ(l);
                int[][] d = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                for (int[] dd : d) {
                    int cx = x + dd[0], cz = z + dd[1];
                    if (ChunkLock.isUnlocked(cx, cz) || !seen.add(ChunkPos.pack(cx, cz))) continue;
                    JsonArray c = new JsonArray();
                    c.add(cx);
                    c.add(cz);
                    c.add(BiomePicker.nameFor(cx, cz));
                    claimable.add(c);
                }
            }
        }
        m.add("claimable", claimable);
        m.add("goals", goals());
        return m;
    }

    private static JsonArray goals() {
        JsonArray arr = new JsonArray();
        if (server == null) return arr;
        List<ServerPlayer> owners = owners();
        List<AdvancementHolder> list = new ArrayList<>();
        for (AdvancementHolder h : server.getAdvancements().getAllAdvancements()) {
            if (!counts(h)) continue;
            if (h.id().getNamespace().equals(MinecraftPyMod.MODID)) list.add(h);
        }
        list.sort(java.util.Comparator.comparing(h -> h.id().toString()));
        for (String v : VANILLA_GOALS) {
            AdvancementHolder h = server.getAdvancements().get(Identifier.withDefaultNamespace(v));
            if (h != null && counts(h)) list.add(h);
        }
        for (AdvancementHolder h : list) {
            var d = h.value().display().get();
            boolean done = CLAIMED.contains(h.id().toString());
            for (ServerPlayer p : owners) if (!done && isDone(p, h)) done = true;
            JsonObject g = new JsonObject();
            g.addProperty("id", h.id().toString());
            g.addProperty("title", d.title().getString());
            g.addProperty("desc", d.description().getString());
            g.addProperty("type", d.type().getSerializedName());
            g.addProperty("icon", net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(d.icon().item().value()).toString());
            g.addProperty("reward", rewardOf(d.type()));
            g.addProperty("done", done);
            arr.add(g);
        }
        return arr;
    }
}
