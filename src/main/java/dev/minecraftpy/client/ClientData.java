package dev.minecraftpy.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecraftpy.client.ui.CodeEditor;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Client-side mirror of what the server tells the admin (NPC list, consoles, script names, unlocked chunks). */
public final class ClientData {
    public record NpcInfo(int id, String name, String script, boolean running, String inv, int line, int last, String activity,
                          String err, int errLine, float hp, String say) {}

    /** An open script: one per NPC, kept (with unsaved edits) while the world is open. */
    public static final class Doc {
        public String name;
        public final CodeEditor editor;
        /** Live co-editing: the text and revision the server last confirmed, and the edit currently waiting for its reply. */
        String synced;
        int syncedRev;
        boolean inflight;
        long sentAt, changedAt;
        String lastSeen;
        /** The collaborator who last changed this script, and when. */
        public String lastBy = "";
        public long lastByAt;

        Doc(String name, String src, int rev) {
            this.name = name;
            this.editor = new CodeEditor(src);
            this.synced = src;
            this.lastSeen = src;
            this.syncedRev = rev;
        }

        /** Sends local changes to the server once the user paused typing (or at once with {@code force}). */
        public void syncTick(boolean force) {
            String now = editor.text();
            long t = System.currentTimeMillis();
            if (!now.equals(lastSeen)) { lastSeen = now; changedAt = t; }
            editor.dirty = !now.equals(synced);
            if (!editor.dirty) return;
            if (inflight && !force && t - sentAt < 2500) return;
            if (!force && t - changedAt < 140) return;
            JsonObject o = new JsonObject();
            o.addProperty("t", "edit");
            o.addProperty("name", name);
            o.addProperty("base", syncedRev);
            o.addProperty("src", now);
            AdminState.send(o);
            inflight = true;
            sentAt = t;
            sentText = now;
        }

        String sentText = "";

        void remote(int rev, String incoming, String by) {
            if (rev < syncedRev) return;
            String ours = editor.text();
            String merged = ours.equals(synced) ? incoming : dev.minecraftpy.script.TextMerge.merge(synced, incoming, ours);
            if (!merged.equals(ours)) editor.applyRemote(merged);
            synced = incoming;
            syncedRev = rev;
            inflight = false;
            lastSeen = editor.text();
            editor.dirty = !lastSeen.equals(synced);
            if (!by.isEmpty() && !by.equals(selfName())) { lastBy = by; lastByAt = System.currentTimeMillis(); }
        }

        void acked(int rev) {
            if (!inflight) return;
            synced = sentText;
            syncedRev = rev;
            inflight = false;
            editor.dirty = !editor.text().equals(synced);
        }
    }

    static String selfName() {
        var mc = net.minecraft.client.Minecraft.getInstance();
        return mc.player == null ? "" : mc.player.getGameProfile().name();
    }

    public static volatile List<NpcInfo> npcs = new ArrayList<>();
    public static final Map<Integer, Deque<String>> LOGS = new HashMap<>();
    public static final Map<Integer, Doc> DOCS = new HashMap<>();
    /** Per worker: script line -> time it was last seen executing (drives the brief line flashes in the editor). */
    public static final Map<Integer, Map<Integer, Long>> FLASH = new HashMap<>();
    /** A worker's inventory as last sent by the server (read-only view): 36 inventory slots, then head/chest/legs/feet/main hand/off hand. */
    public record Inv(net.minecraft.world.item.ItemStack[] slots, net.minecraft.world.item.ItemStack[] equip) {}
    public static final Map<Integer, Inv> INV = new HashMap<>();

    private static net.minecraft.world.item.ItemStack stackOf(JsonElement e) {
        if (e == null || !e.isJsonArray()) return net.minecraft.world.item.ItemStack.EMPTY;
        JsonArray a = e.getAsJsonArray();
        var ident = net.minecraft.resources.Identifier.tryParse(a.get(0).getAsString());
        var item = ident == null ? net.minecraft.world.item.Items.AIR : net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(ident);
        var st = new net.minecraft.world.item.ItemStack(item, a.get(1).getAsInt());
        if (a.get(2).getAsInt() > 0) st.setDamageValue(a.get(2).getAsInt());
        return st;
    }

    public static final Set<Integer> REQUESTED = new HashSet<>();
    public static List<String> scripts = new ArrayList<>();
    public static int selected = -1;

    /** Unlocked chunks (only meaningful when {@link #lockActive}). */
    public static volatile Set<Long> chunks = new HashSet<>();
    public static volatile boolean lockActive;

    // ---------------------------------------------------------------- progression (Unlock Tree)
    public record Goal(String id, String title, String desc, String type, String icon, int reward, boolean done) {}
    public record Claim(int cx, int cz, String biome) {}
    /** A "+N credits" notice that fades out near the top of the screen. */
    public record Earned(int amount, String title, long at) {}

    public static final class Prog {
        /** "progression", "sandbox" or "none" (not a Minecraft.py world / not received yet). */
        public String mode = "none";
        public int credits, workerLimit = -1, permits = -1;
        public final Set<String> unlocked = new HashSet<>();
        public final List<Claim> claimable = new ArrayList<>();
        public final List<Goal> goals = new ArrayList<>();
    }

    public static volatile Prog prog = new Prog();
    public static final java.util.concurrent.ConcurrentLinkedDeque<Earned> EARNED = new java.util.concurrent.ConcurrentLinkedDeque<>();

    /** Progression worlds restrict commands, workers and land; Sandbox and plain worlds do not. */
    public static boolean restricted() { return "progression".equals(prog.mode); }

    public static boolean nodeUnlocked(String id) { return !restricted() || prog.unlocked.contains(id); }

    /** True if the script command is still locked behind an unlock. */
    public static boolean apiLocked(String api) {
        if (!restricted()) return false;
        var n = dev.minecraftpy.UnlockTree.forApi(api);
        return n != null && !prog.unlocked.contains(n.id());
    }

    private ClientData() {}

    public static NpcInfo selectedInfo() {
        for (NpcInfo n : npcs) if (n.id() == selected) return n;
        return null;
    }

    public static Deque<String> log(int id) {
        return LOGS.computeIfAbsent(id, k -> new ArrayDeque<>());
    }

    public static boolean isUnlocked(double x, double z) {
        return !lockActive || chunks.contains(ChunkPos.pack((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4));
    }

    /** Bounding box of unlocked chunks in blocks: {minX, minZ, maxX, maxZ}, or null if not locked / empty. */
    public static int[] bounds() {
        if (!lockActive || chunks.isEmpty()) return null;
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long l : chunks) {
            minX = Math.min(minX, ChunkPos.getX(l) * 16);
            minZ = Math.min(minZ, ChunkPos.getZ(l) * 16);
            maxX = Math.max(maxX, ChunkPos.getX(l) * 16 + 16);
            maxZ = Math.max(maxZ, ChunkPos.getZ(l) * 16 + 16);
        }
        return new int[]{minX, minZ, maxX, maxZ};
    }

    public static void reset() {
        npcs = new ArrayList<>();
        LOGS.clear();
        DOCS.clear();
        REQUESTED.clear();
        scripts = new ArrayList<>();
        selected = -1;
        chunks = new HashSet<>();
        lockActive = false;
        prog = new Prog();
        EARNED.clear();
    }

    public static void handle(String json) {
        JsonObject o;
        try {
            o = JsonParser.parseString(json).getAsJsonObject();
        } catch (Exception e) {
            return;
        }
        switch (o.get("t").getAsString()) {
            case "npcs" -> {
                List<NpcInfo> list = new ArrayList<>();
                for (JsonElement e : o.getAsJsonArray("list")) {
                    JsonObject n = e.getAsJsonObject();
                    list.add(new NpcInfo(n.get("id").getAsInt(), n.get("name").getAsString(), n.get("script").getAsString(),
                            n.get("running").getAsBoolean(), n.get("inv").getAsString(), n.get("line").getAsInt(), n.has("last") ? n.get("last").getAsInt() : 0,
                            n.get("activity").getAsString(), n.get("err").getAsString(), n.get("errLine").getAsInt(),
                            n.get("hp").getAsFloat(), n.has("say") ? n.get("say").getAsString() : ""));
                }
                long now = System.currentTimeMillis();
                for (JsonElement e : o.getAsJsonArray("list")) {
                    JsonObject n = e.getAsJsonObject();
                    if (!n.has("ran")) continue;
                    Map<Integer, Long> fl = FLASH.computeIfAbsent(n.get("id").getAsInt(), k -> new HashMap<>());
                    for (JsonElement l : n.getAsJsonArray("ran")) fl.put(l.getAsInt(), now);
                }
                npcs = list;
                if (selectedInfo() == null) selected = -1;
            }
            case "log" -> {
                Deque<String> dq = log(o.get("id").getAsInt());
                dq.addLast(o.get("line").getAsString());
                while (dq.size() > 300) dq.removeFirst();
            }
            case "scripts" -> {
                List<String> names = new ArrayList<>();
                for (JsonElement e : o.getAsJsonArray("names")) names.add(e.getAsString());
                scripts = names;
            }
            case "inv" -> {
                JsonArray sl = o.getAsJsonArray("slots"), eq = o.getAsJsonArray("equip");
                var slots = new net.minecraft.world.item.ItemStack[sl.size()];
                for (int i = 0; i < slots.length; i++) slots[i] = stackOf(sl.get(i));
                var equip = new net.minecraft.world.item.ItemStack[eq.size()];
                for (int i = 0; i < equip.length; i++) equip[i] = stackOf(eq.get(i));
                INV.put(o.get("id").getAsInt(), new Inv(slots, equip));
            }
            case "doc" -> {
                String name = o.get("name").getAsString();
                for (Doc d : DOCS.values()) if (d.name.equals(name)) d.remote(o.get("rev").getAsInt(), o.get("src").getAsString(), o.get("by").getAsString());
            }
            case "ack" -> {
                String name = o.get("name").getAsString();
                for (Doc d : DOCS.values()) if (d.name.equals(name)) d.acked(o.get("rev").getAsInt());
            }
            case "renamed" -> {
                String from = o.get("from").getAsString(), to = o.get("to").getAsString();
                for (Doc d : DOCS.values()) if (d.name.equals(from)) d.name = to;
            }
            case "script" -> {
                int id = o.get("id").getAsInt();
                Doc old = DOCS.get(id);
                if (old == null || !old.editor.dirty) DOCS.put(id, new Doc(o.get("name").getAsString(), o.get("src").getAsString(), o.has("rev") ? o.get("rev").getAsInt() : 0));
            }
            case "chunks" -> {
                Set<Long> set = new HashSet<>();
                JsonArray arr = o.getAsJsonArray("list");
                for (JsonElement e : arr) {
                    JsonArray c = e.getAsJsonArray();
                    set.add(ChunkPos.pack(c.get(0).getAsInt(), c.get(1).getAsInt()));
                }
                chunks = set;
                lockActive = true;
            }
            case "progress" -> {
                Prog p = new Prog();
                p.mode = o.get("mode").getAsString();
                p.credits = o.get("credits").getAsInt();
                p.workerLimit = o.get("workerLimit").getAsInt();
                p.permits = o.get("permits").getAsInt();
                for (JsonElement e : o.getAsJsonArray("unlocked")) p.unlocked.add(e.getAsString());
                for (JsonElement e : o.getAsJsonArray("claimable")) {
                    JsonArray c = e.getAsJsonArray();
                    p.claimable.add(new Claim(c.get(0).getAsInt(), c.get(1).getAsInt(), c.get(2).getAsString()));
                }
                for (JsonElement e : o.getAsJsonArray("goals")) {
                    JsonObject g = e.getAsJsonObject();
                    p.goals.add(new Goal(g.get("id").getAsString(), g.get("title").getAsString(), g.get("desc").getAsString(), g.get("type").getAsString(),
                            g.get("icon").getAsString(), g.get("reward").getAsInt(), g.get("done").getAsBoolean()));
                }
                prog = p;
            }
            case "earned" -> {
                EARNED.addLast(new Earned(o.get("amount").getAsInt(), o.get("title").getAsString(), System.currentTimeMillis()));
                while (EARNED.size() > 4) EARNED.pollFirst();
            }
            case "dev" -> AdminState.developer = true;
            default -> {
            }
        }
    }
}