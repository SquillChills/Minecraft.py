package dev.minecraftpy.script;

import com.google.gson.JsonObject;
import dev.minecraftpy.lang.Interpreter;
import dev.minecraftpy.lang.PyError;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The single source of truth for the script API: used by the interpreter to bind arguments, by the editor for
 * autocomplete / signature hints, and by the in-game docs panel.
 */
public final class ApiSpec {
    private ApiSpec() {}

    public record Param(String name, char type, boolean optional) {}

    public static final class Api {
        public final String name;
        public final String doc;
        public final String returns;
        public final boolean timed;
        public final String category;
        public final List<Param> params = new ArrayList<>();

        Api(String category, String name, String paramSpec, String returns, boolean timed, String doc) {
            this.category = category;
            this.name = name;
            this.returns = returns;
            this.timed = timed;
            this.doc = doc;
            if (!paramSpec.isBlank()) {
                for (String p : paramSpec.split(",")) {
                    p = p.trim();
                    boolean opt = p.endsWith("?");
                    if (opt) p = p.substring(0, p.length() - 1);
                    String[] nt = p.split(":");
                    params.add(new Param(nt[0], nt.length > 1 ? nt[1].charAt(0) : 'a', opt));
                }
            }
        }

        /** e.g. "blocks(block, radius=16, limit=32)" is shown as "blocks(block, radius?, limit?)". */
        public String signature() {
            StringBuilder sb = new StringBuilder(name).append('(');
            for (int i = 0; i < params.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(params.get(i).name());
                if (params.get(i).optional()) sb.append("=None");
            }
            return sb.append(')').toString();
        }

        /** Binds positional + keyword args to named parameters and returns them as JSON. Throws PyError(TypeError). */
        public JsonObject bind(List<Object> args, Map<String, Object> kw) {
            List<Object> a = args;
            // allow npc.goto(pos) where pos is an (x, y, z) tuple
            if (a.size() >= 1 && a.get(0) instanceof Interpreter.Tuple t && t.items().size() == 3 && params.size() >= 3
                    && params.get(0).name().equals("x") && params.get(1).name().equals("y") && params.get(2).name().equals("z")) {
                a = new ArrayList<>(t.items());
                a.addAll(args.subList(1, args.size()));
            }
            if (a.size() > params.size()) {
                throw new PyError("TypeError", name + "() takes at most " + params.size() + " argument" + (params.size() == 1 ? "" : "s")
                        + " (" + a.size() + " given)", 0);
            }
            JsonObject o = new JsonObject();
            int used = 0;
            for (int i = 0; i < params.size(); i++) {
                Param p = params.get(i);
                Object v;
                if (i < a.size()) v = a.get(i);
                else if (kw.containsKey(p.name())) { v = kw.get(p.name()); used++; }
                else if (p.optional()) continue;
                else throw new PyError("TypeError", name + "() missing required argument: '" + p.name() + "'", 0);
                if (v == null) {
                    if (p.optional()) continue;
                    throw new PyError("TypeError", name + "() argument '" + p.name() + "' cannot be None", 0);
                }
                switch (p.type()) {
                    case 'n' -> {
                        if (v instanceof Long l) o.addProperty(p.name(), l);
                        else if (v instanceof Double d && !d.isNaN() && !d.isInfinite()) o.addProperty(p.name(), d);
                        else throw new PyError("TypeError", name + "() argument '" + p.name() + "' must be a number, not " + Interpreter.typeName(v), 0);
                    }
                    case 'm' -> {
                        if (v instanceof Long l) o.addProperty(p.name(), l);
                        else if (v instanceof Double d && !d.isNaN() && !d.isInfinite()) o.addProperty(p.name(), d);
                        else if (v instanceof String s) o.addProperty(p.name(), s);
                        else throw new PyError("TypeError", name + "() argument '" + p.name() + "' must be a number or string, not " + Interpreter.typeName(v), 0);
                    }
                    case 'p' -> { // entity (dict or id) or the string "player"
                        Object idv = v instanceof Map<?, ?> mm ? mm.get("id") : v;
                        if (idv instanceof Long l) o.addProperty(p.name(), l);
                        else if (idv instanceof String ps && ps.equalsIgnoreCase("player")) o.addProperty(p.name(), "player");
                        else throw new PyError("TypeError", name + "() argument '" + p.name() + "' must be \"player\", an entity from entities() or its id", 0);
                    }
                    case 'e' -> {
                        Object idv = v instanceof Map<?, ?> mm ? mm.get("id") : v;
                        if (idv instanceof Long l) o.addProperty(p.name(), l);
                        else throw new PyError("TypeError", name + "() argument '" + p.name() + "' must be an entity from entities() or its id", 0);
                    }
                    case 's' -> {
                        if (v instanceof String s) o.addProperty(p.name(), s);
                        else throw new PyError("TypeError", name + "() argument '" + p.name() + "' must be a string, not " + Interpreter.typeName(v), 0);
                    }
                    default -> o.addProperty(p.name(), Interpreter.str(v));
                }
            }
            if (used < kw.size()) {
                for (String k : kw.keySet()) {
                    boolean known = false;
                    for (Param p : params) if (p.name().equals(k)) known = true;
                    if (!known) throw new PyError("TypeError", name + "() got an unexpected keyword argument '" + k + "'", 0);
                }
            }
            return o;
        }
    }

    public static final List<Api> ALL = new ArrayList<>();
    private static final Map<String, Api> BY_NAME = new LinkedHashMap<>();

    private static void api(String cat, String name, String params, String returns, boolean timed, String doc) {
        Api a = new Api(cat, name, params, returns, timed, doc);
        ALL.add(a);
        BY_NAME.put(name, a);
    }

    static {
        api("Movement", "goto", "x:n, y:n, z:n", "(x, y, z)", true,
                "Walk to the block at (x, y, z). Returns the position reached. Raises NpcError if there is no path or the target is locked.");
        api("Movement", "move", "direction:s, steps:n?", "(x, y, z)", true,
                "Walk steps blocks (default 1) in a direction: move(North), move(East, 3). North = -Z, East = +X, South = +Z, West = -X.");
        api("Movement", "pos", "", "(x, y, z)", false, "The NPC's current block position.");
        api("Movement", "surface_y", "x:n, z:n", "int", false, "Height of the top solid block at (x, z).");
        api("Work", "mine", "x:n, y:n, z:n", "dict", true,
                "Break the block at (x, y, z) (must be within 6 blocks). Drops go to the inventory. Returns {item: count}.");
        api("Work", "craft", "item:s, times:n?", "dict", true,
                "Craft an item from the inventory (times batches, default 1). item may contain * like blocks(): craft(\"*_wood\", 4) makes the first matching item the NPC has materials for. 2x2 recipes work anywhere; 3x3 recipes need a crafting table within 6 blocks. Returns {item: count made}."); 
        api("Work", "cost", "item:s", "dict", false,
                "The materials one craft of item costs, as {item: count} (item may contain * like craft). Any matching variant (e.g. any planks) is accepted by craft().");
        api("Work", "place", "x:n, y:n, z:n, item:s", "None", true,
                "Place a block from the inventory at (x, y, z) (within 6 blocks).");
        api("Movement", "jump", "", "None", true, "Jump once on the spot.");
        api("Movement", "pillar", "item:s, amount:n?", "(x, y, z)", true,
                "Jump and place a block under the NPC's feet, amount times (default 1), climbing straight up. Uses blocks from the inventory. Returns the new position.");
        api("Work", "deposit", "x:n, y:n, z:n, item:s?, count:n?", "int", true,
                "Put items into the chest at (x, y, z). Everything if item is omitted. Returns how many moved.");
        api("Work", "withdraw", "x:n, y:n, z:n, item:s, count:n?", "int", true,
                "Take items out of the chest at (x, y, z). Returns how many moved.");
        api("Senses", "blocks", "block:s, radius:n?, limit:n?", "list", false,
                "Nearby blocks matching an id (or a pattern like \"*_log\"), nearest first, as a list of (x, y, z). radius defaults to 16 and limit to 32.");
        api("Senses", "entities", "type:s?, radius:n?, limit:n?", "list", false,
                "Nearby entities (excluding this worker) whose id matches type (or a pattern like \"*zombie*\"; omit for all), nearest first, as a list of dicts {id, type, x, y, z, distance}. radius defaults to 16 (max 24) and limit to 32.");
        api("Work", "attack", "target:e", "float", true,
                "Attack an entity (a dict from entities(), or its id) once with the equipped item, within 3 blocks and line of sight. Returns the target's health afterwards (0 if it died). Takes about half a second.");
        api("Senses", "block_at", "x:n, y:n, z:n", "str", false, "The block id at (x, y, z), e.g. \"minecraft:stone\".");
        api("Senses", "inventory", "", "dict", false, "Everything the NPC carries as {item: count}.");
        api("Work", "skin", "name:s", "None", false,
                "Change this worker's skin to the one used by the given Minecraft player: skin(\"Notch\"). An empty name resets to the default skin. Needs internet; the default skin shows until it loads.");
        api("Work", "sneak", "enabled:a?", "bool", false,
                "Toggle crouching (sneak() flips it). sneak(True) / sneak(False) set it explicitly. Returns whether the worker is now crouching.");
        api("Senses", "biome", "x:n?, y:n?, z:n?", "str", false, "The biome id at (x, y, z), or at the worker's position when called with no arguments, e.g. \"minecraft:plains\".");
        api("Senses", "weather", "", "str", false, "The weather at the worker: \"clear\", \"rain\", \"snow\" (precipitation falling as snow here) or \"thunder\". It is \"clear\" when the worker is under cover.");
        api("Senses", "time", "", "int", false, "The time of day in ticks, 0-23999: 0 is sunrise, 6000 noon, 12000 sunset, 18000 midnight. Night (monsters spawn) is roughly 13000-23000.");
        api("Senses", "light", "x:n?, y:n?, z:n?", "int", false, "The light level (0-15) at (x, y, z), or at the worker when called with no arguments. Combines sky and block light, so it is also affected by the time of day and weather. Monsters spawn at 0 on most blocks.");
        api("Senses", "player_pos", "", "tuple", false, "The block position (x, y, z) of the player (the server admin) closest to the worker. Raises NpcError if no player is online.");
        api("Senses", "hunger", "target:p?", "int", false, "Food level from 0 (starving) to 20 (full) of this worker, or of the player with hunger(\"player\") (or a player entity from entities()). The worker's drops by 1 every minute and by 1 per 30 blocks of sprinting; eat() refills it. While above 0 the worker sprints (30% faster) for goto() / move(). Workers never take starvation damage.");
        api("Work", "eat", "item:s?", "int", false, "Eat one food item from the inventory (item may contain * like blocks(); omit to eat the first food found). Returns the new food level.");
        api("Work", "till", "x:n, y:n, z:n", "None", true, "Turn the dirt, grass or path block at (x, y, z) into farmland (coarse dirt becomes dirt). Needs a hoe equipped - equip(\"*_hoe\").");
        api("Work", "plant", "x:n, y:n, z:n, seed:s", "None", true, "Plant a seed, crop or sapling from the inventory on the block at (x, y, z) - the soil, e.g. tilled farmland. seed may contain *.");
        api("Work", "harvest", "x:n, y:n, z:n", "dict", true, "Harvest the fully grown crop on the soil block at (x, y, z) (or the crop block itself). The drops fall to the ground: pickup() collects them. Raises NpcError while it is still growing.");
        api("Work", "use", "x:n, y:n, z:n", "None", true, "Use the equipped item on the block at (x, y, z): bone meal, flint and steel, buckets, placing a block, ...");
        api("Work", "interact", "x:n, y:n, z:n", "None", true, "Right-click the block at (x, y, z) with an empty hand: open doors, trapdoors and gates, press buttons, flip levers.");
        api("Work", "drop", "item:s, count:n?", "int", false, "Drop items from the inventory onto the ground (everything of that item if count is omitted). Returns how many were dropped.");
        api("Work", "pickup", "radius:n?", "dict", false, "Pick up items lying on the ground within radius blocks (default 3, max 6). Mined blocks and kills no longer go straight into the inventory. Returns {item: count}.");
        api("Work", "fuel", "item:s?, count:n?", "int", false, "Put fuel (coal, wood, ... item may contain *; omit for any fuel you carry) into the furnace within reach. Returns how many items were loaded.");
        api("Work", "smelt", "item:s, count:n?", "dict", true, "Load count items (default 1) into the furnace within reach and wait until they are smelted; the results go into the inventory. The furnace needs fuel(). Returns {item: count made}.");
        api("Work", "equip", "item:s", "None", false,
                "Equip an item from the inventory: armor goes onto the matching armor slot, anything else is held in the main hand. item may contain * like blocks(): equip(\"*_pickaxe\").");
        api("Senses", "count", "item:s", "int", false, "How many of an item the NPC carries.");
        api("Senses", "distance", "x:m, y:n?, z:n?", "float", false,
                "Distance in blocks from the NPC to the centre of the block at (x, y, z): distance(x, y, z). Or pass a block id / * pattern to measure to the nearest matching block within 24 blocks (None if there is none): distance(\"*_log\"). mine() and place() reach up to 6.");
        api("Senses", "health", "target:p?", "float", false, "Health of this worker (no argument), of the player with health(\"player\"), or of an entity (a dict from entities(), or its id). 20.0 is full; 0 if the entity is gone or dead.");
        api("Utility", "say", "msg", "None", false, "Show a message in the console.");
        api("Utility", "wait", "seconds:n?", "None", true, "Pause the script for some seconds (default 1).");
        api("Multi-worker", "workers", "", "list", false, "The other workers as a list of dicts {name, x, y, z, status}; status is \"idle\", \"running\" or \"waiting\".");
        api("Multi-worker", "send", "worker:s, msg", "None", false, "Send a message (text; other values are converted) to another worker's inbox by name.");
        api("Multi-worker", "recv", "", "tuple", false, "Take the oldest message from this worker's inbox as (sender, text), or None if there is none.");
        api("Multi-worker", "run", "worker:s, script:s?", "None", false, "Start a script on another worker (its own script by default, or any non-worker script such as \"examples/miner\"). Restarts it if it is already running.");
        api("Multi-worker", "stop", "worker:s", "None", false, "Stop another worker's running script.");
    }

    public static boolean has(String name) { return BY_NAME.containsKey(name); }

    public static Api get(String name) { return BY_NAME.get(name); }
}
