package dev.minecraftpy.net;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecraftpy.ChunkLock;
import dev.minecraftpy.entity.ModEntities;
import dev.minecraftpy.entity.NpcEntity;
import dev.minecraftpy.script.ScriptSession;
import dev.minecraftpy.script.ScriptStore;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Server side of the admin view: handles commands from the admin's client and pushes NPC state back. */
public final class AdminHandler {
    private static final Gson GSON = new Gson();
    private static final String[] NAMES = {"Ada", "Linus", "Grace", "Guido", "Alan", "Margaret", "Dennis", "Ken", "Barbara", "Tim"};
    private static final Set<UUID> ADMINS = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, GameType> PREVIOUS_MODE = new HashMap<>();
    private static int nameCounter = 0;

    public static MinecraftServer server;

    private AdminHandler() {}

    /** Singleplayer owner or an operator (permission level 2+). Scripts drive NPCs and touch the world, so keep this strict. */
    public static boolean canAdmin(MinecraftServer s, ServerPlayer p) {
        return s.isSingleplayer() || p.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    // ------------------------------------------------------------ incoming

    public static void handle(MinecraftServer s, ServerPlayer p, String json) {
        JsonObject o;
        try {
            o = JsonParser.parseString(json).getAsJsonObject();
        } catch (Exception e) {
            return;
        }
        if (!canAdmin(s, p)) {
            JsonObject m = new JsonObject();
            m.addProperty("t", "log");
            m.addProperty("id", -1);
            m.addProperty("line", "You need to be an operator to use the admin view.");
            send(p, m);
            return;
        }
        try {
            switch (o.get("t").getAsString()) {
                case "mode" -> setMode(p, o.get("on").getAsBoolean());
                case "opt" -> ScriptSession.stopOnError = o.has("stopOnError") && o.get("stopOnError").getAsBoolean();
                case "move" -> {
                    if (ADMINS.contains(p.getUUID())) {
                        Vec3 to = ChunkLock.clamp(new Vec3(o.get("x").getAsDouble(), o.get("y").getAsDouble(),
                                o.get("z").getAsDouble()), -8);
                        p.connection.teleport(to.x, to.y, to.z, p.getYRot(), p.getXRot());
                    }
                }
                case "spawn" -> spawn(p, o.get("x").getAsDouble(), o.get("y").getAsDouble(), o.get("z").getAsDouble());
                case "get_script" -> {
                    String name = o.get("name").getAsString();
                    if (!ScriptStore.validName(name)) {
                        log(p, -1, "Invalid script name '" + name + "' (letters, digits, _ and - only).");
                        return;
                    }
                    JsonObject m = new JsonObject();
                    m.addProperty("t", "script");
                    m.addProperty("id", o.get("id").getAsInt());
                    m.addProperty("name", name);
                    if (ScriptStore.isWorkerScript(name) && !ScriptStore.exists(name)) { ScriptStore.write(name, ScriptStore.read(name)); sendScripts(p); }
                    m.addProperty("src", ScriptStore.read(name));
                    send(p, m);
                }
                case "save" -> {
                    String name = o.get("name").getAsString();
                    if (!ScriptStore.validName(name)) return;
                    ScriptStore.write(name, o.get("src").getAsString());
                    sendScripts(p);
                }
                case "delete_script" -> {
                    String name = o.get("name").getAsString();
                    if (!ScriptStore.validName(name)) return;
                    ScriptStore.delete(name);
                    sendScripts(p);
                }
                case "run" -> {
                    NpcEntity n = find(o.get("id").getAsInt());
                    String name = o.get("name").getAsString();
                    if (n == null) return;
                    if (!ScriptStore.exists(name)) {
                        log(p, n.getId(), "No script named '" + name + "' (expected config/minecraft_py/scripts/" + name + ".py)");
                        return;
                    }
                    if (!ScriptStore.isWorkerScript(name)) {
                        log(p, n.getId(), "Only worker scripts can be run. '" + name + ".py' is a reference script: import it from a worker script.");
                        return;
                    }
                    n.setScriptName(name);
                    ScriptSession.start(n, name, s);
                }
                case "stop" -> {
                    NpcEntity n = find(o.get("id").getAsInt());
                    if (n != null) ScriptSession.stopFor(n, "stopped by admin");
                }
                case "remove" -> {
                    NpcEntity n = find(o.get("id").getAsInt());
                    if (n != null) {
                        ScriptSession.stopFor(n, "NPC removed");
                        n.discard();
                        ScriptStore.deleteWorkerScript(n.getNpcName());
                        sendScripts(p);
                    }
                }
                default -> {
                }
            }
        } catch (IOException e) {
            log(p, -1, "Could not save script: " + e.getMessage());
        } catch (RuntimeException e) {
            log(p, -1, "Bad admin command: " + e);
        }
    }

    private static NpcEntity find(int id) {
        for (NpcEntity n : NpcEntity.REGISTRY) if (n.getId() == id) return n;
        return null;
    }

    private static void setMode(ServerPlayer p, boolean on) {
        UUID id = p.getUUID();
        if (on) {
            ADMINS.add(id);
            PREVIOUS_MODE.putIfAbsent(id, p.gameMode());
            p.setGameMode(GameType.SPECTATOR);
            sendScripts(p);
            if (ChunkLock.active()) send(p, ChunkLock.message());
        } else {
            ADMINS.remove(id);
            GameType prev = PREVIOUS_MODE.remove(id);
            if (prev != null) p.setGameMode(prev);
        }
    }

    public static void onDisconnect(ServerPlayer p) {
        ADMINS.remove(p.getUUID());
        GameType prev = PREVIOUS_MODE.remove(p.getUUID());
        if (prev != null) p.setGameMode(prev);
    }

    private static void spawn(ServerPlayer p, double x, double y, double z) {
        ServerLevel w = (ServerLevel) p.level();
        if (!ChunkLock.isUnlocked(x, z)) {
            log(p, -1, "That chunk is locked. NPCs can only be placed in unlocked chunks.");
            return;
        }
        NpcEntity n = ModEntities.NPC.create(w, EntitySpawnReason.COMMAND);
        if (n == null) return;
        String name = uniqueName();
        n.snapTo(x, y, z, 0, 0);
        n.setNpcName(name);
        n.setPersistenceRequired();
        int guard = 0;
        while (!w.noCollision(n) && guard++ < 24) n.setPos(x, n.getY() + 1, z);
        w.addFreshEntity(n);
        try { ScriptStore.write(n.getScriptName(), ScriptStore.read(n.getScriptName())); } catch (IOException ignored) { }
        for (ServerPlayer ap : adminPlayers()) sendScripts(ap);
        log(p, n.getId(), "Spawned " + name + ". Press 'Edit script' to program it.");
    }

    private static String uniqueName() {
        while (true) {
            int c = nameCounter++;
            String name = NAMES[c % NAMES.length] + (c >= NAMES.length ? String.valueOf(c / NAMES.length + 1) : "");
            boolean taken = false;
            for (NpcEntity n : NpcEntity.REGISTRY) if (n.getNpcName().equals(name)) taken = true;
            if (!taken) return name;
        }
    }

    // ------------------------------------------------------------ outgoing

    public static JsonObject devMessage() {
        JsonObject m = new JsonObject();
        m.addProperty("t", "dev");
        return m;
    }

    public static void send(ServerPlayer p, JsonObject o) {
        ServerPlayNetworking.send(p, new S2CPayload(GSON.toJson(o)));
    }

    private static void log(ServerPlayer p, int npcId, String line) {
        JsonObject m = new JsonObject();
        m.addProperty("t", "log");
        m.addProperty("id", npcId);
        m.addProperty("line", line);
        send(p, m);
    }

    /** Console line for an NPC, shown to all admins. */
    public static void log(NpcEntity npc, String line) {
        if (server == null) return;
        JsonObject m = new JsonObject();
        m.addProperty("t", "log");
        m.addProperty("id", npc.getId());
        m.addProperty("line", line);
        for (ServerPlayer p : adminPlayers()) send(p, m);
    }

    private static void sendScripts(ServerPlayer p) {
        JsonObject m = new JsonObject();
        m.addProperty("t", "scripts");
        JsonArray arr = new JsonArray();
        ScriptStore.list().forEach(arr::add);
        m.add("names", arr);
        send(p, m);
    }

    private static java.util.List<ServerPlayer> adminPlayers() {
        java.util.List<ServerPlayer> out = new java.util.ArrayList<>();
        if (server == null) return out;
        for (UUID id : ADMINS) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null) out.add(p);
        }
        return out;
    }

    public static void tick(MinecraftServer s) {
        if (ADMINS.isEmpty()) return;
        if (s.getTickCount() % 40 == 0 && ChunkLock.active()) {
            JsonObject c = ChunkLock.message();
            for (ServerPlayer p : adminPlayers()) send(p, c);
        }
        if (s.getTickCount() % 10 != 0) return;
        JsonObject m = new JsonObject();
        m.addProperty("t", "npcs");
        JsonArray arr = new JsonArray();
        for (NpcEntity n : NpcEntity.REGISTRY) arr.add(n.toJson());
        m.add("list", arr);
        for (ServerPlayer p : adminPlayers()) send(p, m);
    }
}
