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

        Doc(String name, String src) {
            this.name = name;
            this.editor = new CodeEditor(src);
        }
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
            case "renamed" -> {
                String from = o.get("from").getAsString(), to = o.get("to").getAsString();
                for (Doc d : DOCS.values()) if (d.name.equals(from)) d.name = to;
            }
            case "script" -> {
                int id = o.get("id").getAsInt();
                Doc old = DOCS.get(id);
                if (old == null || !old.editor.dirty) DOCS.put(id, new Doc(o.get("name").getAsString(), o.get("src").getAsString()));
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
            case "dev" -> AdminState.developer = true;
            default -> {
            }
        }
    }
}