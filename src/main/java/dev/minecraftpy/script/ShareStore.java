package dev.minecraftpy.script;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.minecraftpy.MinecraftPyMod;
import dev.minecraftpy.lang.Interpreter;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The {@code share} dict: one persistent dictionary visible to every script in the world. Saved as share.json. */
public final class ShareStore {
    private ShareStore() {}

    /** The live dict handed to scripts as {@code share}. */
    public static final Map<Object, Object> DATA = new LinkedHashMap<>();
    private static Path file;
    private static String lastSaved = "";

    public static void load(MinecraftServer s) {
        DATA.clear();
        lastSaved = "";
        file = s.getWorldPath(LevelResource.ROOT).resolve("minecraft_py").resolve("share.json");
        try {
            if (Files.exists(file)) {
                Object v = fromJson(JsonParser.parseString(Files.readString(file)));
                if (v instanceof Map<?, ?> m) DATA.putAll(m);
                lastSaved = toJson(DATA).toString();
            }
        } catch (Exception e) {
            MinecraftPyMod.LOG.warn("Could not read share.json", e);
        }
    }

    public static void tick(MinecraftServer s) {
        if (s.getTickCount() % 100 == 0) save();
    }

    public static void save() {
        if (file == null) return;
        try {
            String json = toJson(DATA).toString();
            if (json.equals(lastSaved)) return;
            Files.createDirectories(file.getParent());
            Files.writeString(file, json);
            lastSaved = json;
        } catch (Exception e) {
            MinecraftPyMod.LOG.warn("Could not write share.json", e);
        }
    }

    public static void unload() {
        save();
        file = null;
        DATA.clear();
    }

    @SuppressWarnings("unchecked")
    static JsonElement toJson(Object v) {
        if (v == null) return JsonNull.INSTANCE;
        if (v instanceof Boolean b) return new JsonPrimitive(b);
        if (v instanceof Number n) return new JsonPrimitive(n);
        if (v instanceof String s) return new JsonPrimitive(s);
        if (v instanceof Interpreter.Tuple t) { JsonArray a = new JsonArray(); for (Object o : t.items()) a.add(toJson(o)); return a; }
        if (v instanceof List<?> l) { JsonArray a = new JsonArray(); for (Object o : l) a.add(toJson(o)); return a; }
        if (v instanceof Map<?, ?> m) {
            JsonObject o = new JsonObject();
            for (Map.Entry<?, ?> e : m.entrySet()) o.add(String.valueOf(e.getKey()), toJson(e.getValue()));
            return o;
        }
        return new JsonPrimitive(String.valueOf(v));
    }

    static Object fromJson(JsonElement e) {
        if (e == null || e.isJsonNull()) return null;
        if (e.isJsonPrimitive()) {
            JsonPrimitive p = e.getAsJsonPrimitive();
            if (p.isBoolean()) return p.getAsBoolean();
            if (p.isNumber()) { double d = p.getAsDouble(); return d == Math.rint(d) && !p.getAsString().contains(".") ? (Object) p.getAsLong() : (Object) d; }
            return p.getAsString();
        }
        if (e.isJsonArray()) { List<Object> l = new ArrayList<>(); for (JsonElement x : e.getAsJsonArray()) l.add(fromJson(x)); return l; }
        Map<Object, Object> m = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> en : e.getAsJsonObject().entrySet()) m.put(en.getKey(), fromJson(en.getValue()));
        return m;
    }
}
