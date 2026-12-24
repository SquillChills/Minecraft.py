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
        // in a Minecraft.py world everybody on the server co-operates; -Dminecraft_py.requireOp=true limits it to operators
        if (dev.minecraftpy.Progress.active() && !Boolean.getBoolean("minecraft_py.requireOp")) return true;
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
                case "progress" -> send(p, dev.minecraftpy.Progress.message());
                case "unlock" -> {
                    String err = dev.minecraftpy.Progress.unlock(o.get("id").getAsString());
                    if (err != null) log(p, -1, err);
                    dev.minecraftpy.Progress.broadcast();
                }
                case "claim_chunk" -> {
                    String err = dev.minecraftpy.Progress.claimChunk(o.get("cx").getAsInt(), o.get("cz").getAsInt());
                    if (err != null) log(p, -1, err);
                    for (ServerPlayer ap : adminPlayers()) send(ap, ChunkLock.message());
                    dev.minecraftpy.Progress.broadcast();
                }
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
                    if (ScriptStore.isWorkerScript(name) && !ScriptStore.exists(name)) { ScriptStore.write(name, ScriptStore.read(name)); sendScriptsAll(); }
                    m.addProperty("src", dev.minecraftpy.script.ScriptSync.text(name));
                    m.addProperty("rev", dev.minecraftpy.script.ScriptSync.rev(name));
                    send(p, m);
                }
                case "edit" -> {
                    String name = o.get("name").getAsString();
                    boolean isNew = !ScriptStore.exists(name);
                    dev.minecraftpy.script.ScriptSync.edit(p, name, o.get("base").getAsInt(), o.get("src").getAsString());
                    if (isNew && ScriptStore.exists(name)) sendScriptsAll();
                }
                case "save" -> { // whole-file write (used when creating a script): last writer wins
                    String name = o.get("name").getAsString();
                    if (!ScriptStore.validName(name)) return;
                    boolean isNew = !ScriptStore.exists(name);
                    dev.minecraftpy.script.ScriptSync.edit(p, name, dev.minecraftpy.script.ScriptSync.rev(name), o.get("src").getAsString());
                    if (isNew) sendScriptsAll();
                }
                case "delete_script" -> {
                    String name = o.get("name").getAsString();
                    if (!ScriptStore.validName(name)) return;
                    ScriptStore.delete(name);
                    dev.minecraftpy.script.ScriptSync.delete(name);
                    sendScriptsAll();
                }
                case "run" -> {
                    NpcEntity n = find(o.get("id").getAsInt());
                    String name = o.get("name").getAsString();
                    if (n == null) return;
                    if (!ScriptStore.exists(name)) {
                        log(p, n.getId(), "No script named '" + name + "' (expected in this world's minecraft_py/scripts folder)");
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
                case "get_inv" -> {
                    NpcEntity n = find(o.get("id").getAsInt());
                    if (n != null) send(p, n.inventoryJson());
                }
                case "rename_worker" -> {
                    NpcEntity n = find(o.get("id").getAsInt());
                    if (n != null) renameWorker(p, n, o.get("name").getAsString().strip());
                }
                case "rename_script" -> {
                    String from = o.get("name").getAsString(), to = o.get("to").getAsString().strip();
                    if (ScriptStore.isWorkerScript(from)) {
                        // a worker script and its worker share one name: renaming either renames both
                        NpcEntity owner = null;
                        for (NpcEntity n : NpcEntity.REGISTRY) if ((ScriptStore.WORKER_DIR + n.getNpcName().toLowerCase()).equals(from)) owner = n;
                        if (owner == null) log(p, -1, "No worker owns '" + from + "'.");
                        else renameWorker(p, owner, to);
                    } else if (from.startsWith(ScriptStore.EXAMPLES_DIR)) {
                        log(p, -1, "Example scripts cannot be renamed.");
                    } else if (!ScriptStore.validName(to) || to.contains("/")) {
                        log(p, -1, "Invalid script name '" + to + "' (letters, digits, _ and - only).");
                    } else if (ScriptStore.exists(to)) {
                        log(p, -1, "A script named '" + to + "' already exists.");
                    } else if (ScriptStore.exists(from)) {
                        ScriptStore.rename(from, to);
                        dev.minecraftpy.script.ScriptSync.rename(from, to);
                        broadcastRename(from, to);
                    }
                }
                case "remove" -> {
                    NpcEntity n = find(o.get("id").getAsInt());
                    if (n != null) {
                        ScriptSession.stopFor(n, "NPC removed");
                        n.discard();
                        ScriptStore.deleteWorkerScript(n.getNpcName());
                        dev.minecraftpy.script.ScriptSync.delete(ScriptStore.WORKER_DIR + n.getNpcName().toLowerCase());
                        sendScriptsAll();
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

    /** Renames a worker together with its own script file so the two always match. */
    private static void renameWorker(ServerPlayer p, NpcEntity n, String to) throws IOException {
        String old = n.getNpcName();
        if (!ScriptStore.validName(to) || to.contains("/")) {
            log(p, n.getId(), "Invalid worker name '" + to + "' (letters, digits, _ and - only).");
            return;
        }
        if (to.equals(old)) return;
        for (NpcEntity o : NpcEntity.REGISTRY) {
            if (o != n && o.getNpcName().equalsIgnoreCase(to)) {
                log(p, n.getId(), "There is already a worker named '" + to + "'.");
                return;
            }
        }
        String from = ScriptStore.WORKER_DIR + old.toLowerCase(), dest = ScriptStore.WORKER_DIR + to.toLowerCase();
        if (!from.equals(dest)) {
            if (ScriptStore.exists(dest)) {
                log(p, n.getId(), "A worker script named '" + to.toLowerCase() + "' already exists.");
                return;
            }
            if (ScriptStore.exists(from)) { ScriptStore.rename(from, dest); dev.minecraftpy.script.ScriptSync.rename(from, dest); }
            for (NpcEntity o : NpcEntity.REGISTRY) if (o.getScriptName().equals(from)) o.setScriptName(dest);
        }
        n.setNpcName(to);
        if (!from.equals(dest)) broadcastRename(from, dest);
        else for (ServerPlayer ap : adminPlayers()) sendScripts(ap);
    }

    private static void broadcastRename(String from, String to) {
        JsonObject m = new JsonObject();
        m.addProperty("t", "renamed");
        m.addProperty("from", from);
        m.addProperty("to", to);
        for (ServerPlayer ap : adminPlayers()) {
            send(ap, m);
            sendScripts(ap);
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
            send(p, dev.minecraftpy.Progress.message());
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
        if (NpcEntity.REGISTRY.size() >= dev.minecraftpy.Progress.workerLimit()) {
            log(p, -1, "Worker limit reached (" + dev.minecraftpy.Progress.workerLimit() + "). Unlock more workers in the Unlock Tree.");
            return;
        }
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
    private static final boolean SELFTEST = Boolean.getBoolean("minecraft_py.selftest");

    public static void log(NpcEntity npc, String line) {
        if (server == null) return;
        if (SELFTEST) dev.minecraftpy.MinecraftPyMod.LOG.info("SCRIPT[{}] {}", npc.getNpcName(), line);
        JsonObject m = new JsonObject();
        m.addProperty("t", "log");
        m.addProperty("id", npc.getId());
        m.addProperty("line", line);
        for (ServerPlayer p : adminPlayers()) send(p, m);
    }

    public static void broadcastAdmins(JsonObject o) {
        for (ServerPlayer ap : adminPlayers()) send(ap, o);
    }

    public static void sendScriptsAll() {
        for (ServerPlayer ap : adminPlayers()) sendScripts(ap);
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
        if (s.getTickCount() % 5 != 0) return;
        JsonObject m = new JsonObject();
        m.addProperty("t", "npcs");
        JsonArray arr = new JsonArray();
        for (NpcEntity n : NpcEntity.REGISTRY) arr.add(n.toJson());
        m.add("list", arr);
        for (ServerPlayer p : adminPlayers()) send(p, m);
    }
}
