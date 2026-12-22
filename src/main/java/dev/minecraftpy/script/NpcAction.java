package dev.minecraftpy.script;

import com.google.gson.JsonElement;
import dev.minecraftpy.entity.NpcEntity;

/**
 * A multi-tick thing an NPC does on behalf of a script (walk, mine, ...).
 * Subclasses call {@link #succeed} or {@link #fail} from init() or run() when they are finished.
 */
public abstract class NpcAction {
    public String error;
    public JsonElement result;
    private boolean started;
    private boolean done;

    protected void succeed(JsonElement r) {
        result = r;
        done = true;
    }

    protected void fail(String message) {
        error = message;
        done = true;
    }

    protected void init(NpcEntity npc) {}

    protected abstract void run(NpcEntity npc);

    public void cancel(NpcEntity npc) {}

    /** Advance one tick. Returns true when finished. */
    public final boolean step(NpcEntity npc) {
        if (!started) {
            started = true;
            init(npc);
        }
        if (!done) run(npc);
        return done;
    }
}
