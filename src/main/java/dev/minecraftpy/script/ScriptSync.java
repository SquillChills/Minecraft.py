package dev.minecraftpy.script;

import com.google.gson.JsonObject;
import dev.minecraftpy.MinecraftPyMod;
import dev.minecraftpy.net.AdminHandler;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Server side of live co-editing. Every script has a revision number; a client sends its edit together with the revision it
 * started from. If somebody else got in first, the edit is merged (see {@link TextMerge}) instead of overwriting, and the
 * result goes to every admin, who merge it into whatever they typed in the meantime. Each accepted edit is written to disk
 * straight away, so "run" always sees the latest text.
 */
public final class ScriptSync {
    private static final class Entry {
        int rev;
        String text;
        final TreeMap<Integer, String> history = new TreeMap<>();
    }

    private static final Map<String, Entry> ENTRIES = new HashMap<>();

    private ScriptSync() {}

    private static Entry entry(String name) {
        Entry e = ENTRIES.get(name);
        if (e == null) {
            e = new Entry();
            e.text = ScriptStore.read(name);
            e.history.put(0, e.text);
            ENTRIES.put(name, e);
        }
        return e;
    }

    public static void reset() { ENTRIES.clear(); }

    public static int rev(String name) { return entry(name).rev; }

    /** Current text of a script, and re-reads the file if it was changed outside the game. */
    public static String text(String name) {
        Entry e = entry(name);
        if (ScriptStore.exists(name)) {
            String disk = ScriptStore.read(name);
            if (!disk.equals(e.text)) setText(name, e, disk);
        }
        return e.text;
    }

    private static void setText(String name, Entry e, String text) {
        e.rev++;
        e.text = text;
        e.history.put(e.rev, text);
        while (e.history.size() > 40) e.history.pollFirstEntry();
    }

    public static void rename(String from, String to) {
        Entry e = ENTRIES.remove(from);
        if (e != null) ENTRIES.put(to, e);
    }

    public static void delete(String name) { ENTRIES.remove(name); }

    /** An edit from {@code p} that started from revision {@code base}. */
    public static void edit(ServerPlayer p, String name, int base, String src) {
        if (!ScriptStore.validName(name) || src.length() > 200_000) return;
        Entry e = entry(name);
        if (name.startsWith(ScriptStore.EXAMPLES_DIR)) { // read-only: tell the sender what the file really says
            AdminHandler.send(p, doc(name, e, ""));
            return;
        }
        String merged;
        if (base == e.rev) merged = src;
        else {
            String b = e.history.get(base);
            merged = b == null ? src : TextMerge.merge(b, e.text, src);
        }
        if (merged.equals(e.text)) {
            JsonObject a = new JsonObject();
            a.addProperty("t", "ack");
            a.addProperty("name", name);
            a.addProperty("rev", e.rev);
            AdminHandler.send(p, a);
            return;
        }
        setText(name, e, merged);
        try {
            ScriptStore.write(name, merged);
        } catch (IOException ex) {
            MinecraftPyMod.LOG.error("Could not save script {}", name, ex);
        }
        AdminHandler.broadcastAdmins(doc(name, e, p.getGameProfile().name()));
    }

    private static JsonObject doc(String name, Entry e, String by) {
        JsonObject m = new JsonObject();
        m.addProperty("t", "doc");
        m.addProperty("name", name);
        m.addProperty("rev", e.rev);
        m.addProperty("src", e.text);
        m.addProperty("by", by);
        return m;
    }
}
