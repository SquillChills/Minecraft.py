package dev.minecraftpy.script;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.minecraftpy.MinecraftPyMod;
import dev.minecraftpy.entity.NpcEntity;
import dev.minecraftpy.lang.Ast;
import dev.minecraftpy.lang.Interpreter;
import dev.minecraftpy.lang.Interpreter.Tuple;
import dev.minecraftpy.lang.Parser;
import dev.minecraftpy.lang.PyError;
import dev.minecraftpy.net.AdminHandler;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * One running script controlling one NPC. The script is interpreted by {@link Interpreter} on its own thread, but the
 * thread and the server thread hand control back and forth strictly (never running at the same time), so scripts can
 * look like ordinary blocking code while every game interaction still happens on the server thread.
 */
public final class ScriptSession implements Interpreter.Host {
    /** When false, a failed NPC action is printed to the console and returns None instead of raising NpcError (debug option, default off). */
    public static volatile boolean stopOnError = false;

    private static final Map<UUID, ScriptSession> SESSIONS = new ConcurrentHashMap<>();
    /** Instant API calls (pos(), blocks(), ...) a script may make per server tick before it is paused until the next tick. */
    private static final int INSTANT_CALLS_PER_TICK = 16;
    /** Statements a script may execute per tick (a future upgrade can raise this). */
    public static final int OPS_PER_TICK = 600;

    private enum Event { NONE, YIELD, REQUEST, DONE }
    private enum State { READY, WAITING, DONE }

    private final NpcEntity npc;
    private final String scriptName;
    private final List<Ast.Stmt> program;
    private final Semaphore toScript = new Semaphore(0);
    private final Semaphore toServer = new Semaphore(0);
    private final Queue<String> out = new ConcurrentLinkedQueue<>();
    private Thread thread;

    // written by the script thread while the server waits, read by the server afterwards (semaphores order them)
    private volatile Event event = Event.NONE;
    private volatile boolean stopFlag;
    private volatile int line;
    private String reqOp;
    private JsonObject reqArgs;
    private Object respValue;
    private String respError;
    private PyError scriptError;
    private Throwable internalError;

    private State state = State.READY;
    private volatile String activity = "";

    private ScriptSession(NpcEntity npc, String scriptName, List<Ast.Stmt> program) {
        this.npc = npc;
        this.scriptName = scriptName;
        this.program = program;
    }

    // ============================================================ static API (server thread)

    public static ScriptSession of(NpcEntity npc) { return SESSIONS.get(npc.getUUID()); }

    public static boolean isRunning(NpcEntity npc) {
        ScriptSession s = SESSIONS.get(npc.getUUID());
        return s != null && s.state != State.DONE;
    }

    public static void stopFor(NpcEntity npc, String reason) {
        ScriptSession s = SESSIONS.get(npc.getUUID());
        if (s != null) s.stop(reason);
    }

    public static void stopAll() {
        for (ScriptSession s : new ArrayList<>(SESSIONS.values())) s.killQuietly();
        SESSIONS.clear();
    }

    public static void tickFor(NpcEntity npc) {
        ScriptSession s = SESSIONS.get(npc.getUUID());
        if (s != null) s.tick();
    }

    /** Start (or restart) the named script on an NPC. Syntax errors are reported immediately, nothing is started. */
    public static void start(NpcEntity npc, String scriptName, MinecraftServer server) {
        stopFor(npc, "restarting");
        npc.clearError();
        npc.resetLines();
        List<Ast.Stmt> program;
        try {
            program = Parser.parse(ScriptStore.read(scriptName));
        } catch (PyError e) {
            npc.setError(e.line, e.type + ": " + e.getMessage());
            AdminHandler.log(npc, "! " + scriptName + ".py " + e);
            return;
        }
        ScriptSession s = new ScriptSession(npc, scriptName, program);
        SESSIONS.put(npc.getUUID(), s);
        AdminHandler.log(npc, "> running " + scriptName + ".py");
        s.thread = new Thread(null, s::threadMain, "minecraft_py-script-" + npc.getNpcName(), 16L * 1024 * 1024);
        s.thread.setDaemon(true);
        s.thread.start();
    }

    // ============================================================ info for the UI

    public int currentLine() { return line; }

    public String activity() { return state == State.WAITING ? activity : ""; }

    // ============================================================ server thread: driving the script

    private void tick() {
        int budget = INSTANT_CALLS_PER_TICK;
        while (state == State.READY && budget-- > 0) {
            if (!resume()) return;
            drain();
            switch (event) {
                case YIELD -> { return; }
                case DONE -> { finish(); return; }
                case REQUEST -> handleRequest();
                default -> { return; }
            }
        }
    }

    /** Lets the script thread run until its next event. Returns false if the script got stuck and was killed. */
    private boolean resume() {
        event = Event.NONE;
        toScript.release();
        try {
            if (!toServer.tryAcquire(3, TimeUnit.SECONDS)) {
                stopFlag = true;
                toScript.release();
                scriptError = new PyError("RuntimeError", "script stopped: a single step took too long", line);
                finish();
                return false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return true;
    }

    private void handleRequest() {
        try {
            NpcAction a = NpcApi.action(reqOp, reqArgs);
            if (a != null) {
                if (!npc.runAction(a, this::actionDone)) {
                    respondError("NPC is already busy");
                    return;
                }
                activity = reqOp;
                state = State.WAITING;
            } else {
                respondOk(convert(reqOp, NpcApi.instant(npc, reqOp, reqArgs)));
            }
        } catch (NpcApi.ApiException e) {
            respondError(e.getMessage());
        } catch (RuntimeException e) {
            respondError("internal error: " + e);
            MinecraftPyMod.LOG.error("script request failed", e);
        }
    }

    private void actionDone(NpcAction a) {
        if (state != State.WAITING) return;
        if (a.error != null) respondError(a.error);
        else respondOk(convert(reqOp, a.result));
        activity = "";
        state = State.READY;
    }

    private void respondOk(Object v) { respValue = v; respError = null; }

    private void respondError(String e) { respValue = null; respError = e; }

    private void drain() {
        int n = 0;
        String l;
        while ((l = out.poll()) != null) {
            if (n++ < 60) AdminHandler.log(npc, l);
        }
        if (n > 60) AdminHandler.log(npc, "... (" + (n - 60) + " more lines hidden)");
    }

    private void finish() {
        if (state == State.DONE) return;
        state = State.DONE;
        SESSIONS.remove(npc.getUUID(), this);
        drain();
        npc.cancelAction();
        if (scriptError != null) {
            npc.setError(scriptError.line, scriptError.type + ": " + scriptError.getMessage());
            AdminHandler.log(npc, "! " + scriptError);
        } else if (internalError != null) {
            npc.setError(line, "internal error: " + internalError);
            AdminHandler.log(npc, "! internal error: " + internalError);
            MinecraftPyMod.LOG.error("script crashed", internalError);
        } else {
            AdminHandler.log(npc, "> " + scriptName + ".py finished");
        }
    }

    public void stop(String reason) {
        if (state == State.DONE) return;
        state = State.DONE;
        stopFlag = true;
        SESSIONS.remove(npc.getUUID(), this);
        toScript.release();
        npc.cancelAction();
        drain();
        AdminHandler.log(npc, "> stopped (" + reason + ")");
    }

    private void killQuietly() {
        state = State.DONE;
        stopFlag = true;
        toScript.release();
    }

    // ============================================================ script thread

    private void threadMain() {
        try {
            toScript.acquireUninterruptibly();
            if (stopFlag) return;
            Interpreter in = new Interpreter(this);
            in.opsPerTick = OPS_PER_TICK;
            in.run(program);
        } catch (Interpreter.Stopped ignored) {
            // stopped by the admin
        } catch (PyError e) {
            scriptError = e;
        } catch (StackOverflowError e) {
            scriptError = new PyError("RecursionError", "maximum recursion depth exceeded", line);
        } catch (Throwable t) {
            internalError = t;
        } finally {
            event = Event.DONE;
            toServer.release();
        }
    }

    @Override
    public boolean hasApi(String name) { return ApiSpec.has(name); }

    @Override
    public String loadModule(String name) { return ScriptStore.importSource(name); }

    @Override
    public Map<String, Object> globals() {
        return dev.minecraftpy.Progress.has("share") ? Map.of("share", ShareStore.DATA) : Map.of();
    }

    @Override
    public Object callApi(String name, List<Object> args, Map<String, Object> kw, int callLine) {
        // (see stopOnError: when off, failed actions are reported in the console and return None instead of raising)
        ApiSpec.Api api = ApiSpec.get(name);
        String lock = dev.minecraftpy.Progress.lockReason(name);
        if (lock != null) throw new PyError("NpcError", lock, callLine); // always raised (even with Halt off): a locked command must not silently do nothing
        JsonObject json = api.bind(args, kw);
        String op = name;
        if (name.equals("wait")) {
            double secs = json.has("seconds") ? json.get("seconds").getAsDouble() : 1.0;
            json = new JsonObject();
            json.addProperty("ticks", (int) Math.max(0, Math.min(20 * 3600, Math.round(secs * 20))));
        }
        reqOp = op;
        reqArgs = json;
        event = Event.REQUEST;
        toServer.release();
        toScript.acquireUninterruptibly();
        if (stopFlag) throw new Interpreter.Stopped();
        if (respError != null) {
            if (stopOnError) throw new PyError("NpcError", respError, callLine);
            out.add("[NpcError ignored] " + respError + " (line " + callLine + ")");
            return null;
        }
        return respValue;
    }

    @Override
    public void print(String s) { out.add(s); }

    @Override
    public void yieldTick() {
        event = Event.YIELD;
        toServer.release();
        toScript.acquireUninterruptibly();
        if (stopFlag) throw new Interpreter.Stopped();
    }

    @Override
    public void line(int l) { line = l; npc.markLine(l); }

    // ============================================================ JSON -> script values

    private static Object convert(String op, JsonElement e) {
        if (e == null || e.isJsonNull()) return null;
        switch (op) {
            case "pos", "goto", "move", "pillar" -> {
                JsonObject o = e.getAsJsonObject();
                return tuple(o.get("x").getAsLong(), o.get("y").getAsLong(), o.get("z").getAsLong());
            }
            case "mine", "inventory", "craft", "cost" -> {
                Map<Object, Object> m = new LinkedHashMap<>();
                for (var en : e.getAsJsonObject().entrySet()) m.put(en.getKey(), en.getValue().getAsLong());
                return m;
            }
            case "deposit", "withdraw" -> {
                return e.getAsJsonObject().get("moved").getAsLong();
            }
            case "entities" -> {
                List<Object> l = new ArrayList<>();
                for (JsonElement p : (JsonArray) e) {
                    JsonObject o = p.getAsJsonObject();
                    Map<Object, Object> m = new LinkedHashMap<>();
                    m.put("id", o.get("id").getAsLong());
                    m.put("type", o.get("type").getAsString());
                    for (String k : new String[]{"x", "y", "z", "distance"}) m.put(k, o.get(k).getAsDouble());
                    l.add(m);
                }
                return l;
            }
            case "blocks" -> {
                List<Object> l = new ArrayList<>();
                for (JsonElement p : (JsonArray) e) {
                    JsonArray t = p.getAsJsonArray();
                    l.add(tuple(t.get(0).getAsLong(), t.get(1).getAsLong(), t.get(2).getAsLong()));
                }
                return l;
            }
            case "harvest", "pickup", "smelt", "fish" -> {
                Map<Object, Object> m = new LinkedHashMap<>();
                for (var en : e.getAsJsonObject().entrySet()) m.put(en.getKey(), en.getValue().getAsLong());
                return m;
            }
            case "drop", "fuel" -> {
                return e.getAsLong();
            }
            case "workers" -> {
                List<Object> l = new ArrayList<>();
                for (JsonElement p : (JsonArray) e) {
                    JsonObject o = p.getAsJsonObject();
                    Map<Object, Object> m = new LinkedHashMap<>();
                    m.put("name", o.get("name").getAsString());
                    for (String k : new String[]{"x", "y", "z"}) m.put(k, o.get(k).getAsLong());
                    m.put("status", o.get("status").getAsString());
                    l.add(m);
                }
                return l;
            }
            case "receive" -> {
                JsonObject o = e.getAsJsonObject();
                return tuple(o.get("from").getAsString(), o.get("msg").getAsString());
            }
            case "sneak" -> {
                return e.getAsBoolean();
            }
            case "hunger", "eat", "time", "light" -> {
                return e.getAsLong();
            }
            case "health", "distance", "attack" -> {
                return e.getAsDouble();
            }
            case "block_at", "biome", "weather" -> {
                return e.getAsString();
            }
            case "surface_y", "count" -> {
                return e.getAsLong();
            }
            default -> {
                return null;
            }
        }
    }

    private static Tuple tuple(Object... v) {
        return new Tuple(new ArrayList<>(List.of(v)));
    }
}
