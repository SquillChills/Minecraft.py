package dev.minecraftpy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The Unlock Tree of Progression worlds. Columns ("tier") go left to right from the first things a new player buys to the
 * late-game automation; each node lists what it unlocks: script commands (apis), a higher worker limit, or chunk permits.
 * Credits to pay for them come from advancements (see {@link Progress}).
 */
public final class UnlockTree {
    private UnlockTree() {}

    /** @param workers the worker limit this node raises the player to (0 = none); @param chunks chunk permits it grants */
    public record Node(String id, String name, String desc, int cost, String icon, int tier, int row,
                       List<String> requires, List<String> apis, int workers, int chunks) {}

    /** Commands every new world starts with: enough to chop a tree and look around. */
    public static final Set<String> START_APIS = Set.of("say", "pos", "goto", "move", "mine", "pickup", "inventory", "count",
            "blocks", "block_at", "surface_y", "wait", "jump", "distance");

    public static final List<Node> NODES = new ArrayList<>();
    private static final Map<String, Node> BY_ID = new LinkedHashMap<>();
    private static final Map<String, Node> BY_API = new LinkedHashMap<>();

    private static void node(String id, String name, String desc, int cost, String icon, int tier, int row, String[] requires,
                             String[] apis, int workers, int chunks) {
        Node n = new Node(id, name, desc, cost, icon, tier, row, List.of(requires), List.of(apis), workers, chunks);
        NODES.add(n);
        BY_ID.put(id, n);
        for (String a : apis) BY_API.put(a, n);
    }

    private static String[] r(String... s) { return s; }

    static {
        // tier 0: the first thing you buy
        node("craft", "Crafting", "Workers can craft: planks, tools, tables, furnaces - everything with a recipe.", 1, "minecraft:crafting_table", 0, 1, r(), r("craft", "cost"), 0, 0);
        // tier 1
        node("place", "Building", "Place blocks, and pillar straight up by stacking blocks under the worker.", 2, "minecraft:bricks", 1, 0, r("craft"), r("place", "pillar"), 0, 0);
        node("land1", "Land Claim I", "One permit to unlock a neighbouring chunk. Every chunk has its own biome.", 2, "minecraft:grass_block", 1, 1, r("craft"), r(), 0, 1);
        node("workers2", "Second Worker", "Raises the worker limit to 2. Two workers can mine and farm at the same time.", 3, "minecraft:armor_stand", 1, 2, r("craft"), r(), 2, 0);
        // tier 2
        node("equip", "Tool Belt", "Hold a specific item (equip) and crouch (sneak). Needed for hoes, swords and fishing-style tools.", 2, "minecraft:iron_pickaxe", 2, 0, r("place"), r("equip", "sneak"), 0, 0);
        node("senses", "Surveying", "Read the world: biome, weather, time of day and light level.", 2, "minecraft:compass", 2, 1, r("craft"), r("biome", "weather", "time", "light"), 0, 0);
        node("hunger", "Rations", "Workers get hungry. Check hunger and eat food to keep sprinting.", 3, "minecraft:bread", 2, 2, r("craft"), r("hunger", "eat"), 0, 0);
        node("skin", "Costume", "Give a worker a player skin.", 1, "minecraft:player_head", 2, 3, r("craft"), r("skin"), 0, 0);
        // tier 3
        node("storage", "Storage", "Put items into chests and take them out, or drop them on the ground.", 3, "minecraft:chest", 3, 0, r("place"), r("deposit", "withdraw", "drop"), 0, 0);
        node("smelting", "Smelting", "Fuel a furnace and smelt ores, food and sand.", 4, "minecraft:furnace", 3, 1, r("place"), r("fuel", "smelt"), 0, 0);
        node("combat", "Combat", "Attack entities, look them up, and read their health.", 4, "minecraft:iron_sword", 3, 2, r("equip"), r("attack", "health", "entities"), 0, 0);
        node("farming", "Farming", "Till soil, plant seeds and harvest ripe crops.", 4, "minecraft:iron_hoe", 3, 3, r("place", "equip"), r("till", "plant", "harvest"), 0, 0);
        node("land2", "Land Claim II", "Two more chunk permits.", 5, "minecraft:dirt", 3, 4, r("land1"), r(), 0, 2);
        // tier 4
        node("interact", "Redstone Hands", "Use items and interact with blocks: levers, buttons, doors, buckets.", 3, "minecraft:lever", 4, 0, r("place"), r("use", "interact"), 0, 0);
        node("fishing", "Angling", "Cast a fishing rod into water and reel in fish, treasure and junk.", 3, "minecraft:fishing_rod", 4, 1, r("farming"), r("fish"), 0, 0);
        node("workers3", "Third Worker", "Raises the worker limit to 3.", 6, "minecraft:armor_stand", 4, 2, r("workers2"), r(), 3, 0);
        node("comms", "Teamwork", "Workers can list each other and send messages.", 5, "minecraft:writable_book", 4, 3, r("workers2"), r("workers", "send", "receive"), 0, 0);
        node("land3", "Land Claim III", "Three more chunk permits.", 8, "minecraft:podzol", 4, 4, r("land2"), r(), 0, 3);
        // tier 5
        node("control", "Supervisor", "Start and stop other workers' scripts.", 6, "minecraft:command_block", 5, 3, r("comms"), r("run", "stop"), 0, 0);
        node("share", "Shared Memory", "A dictionary called share that every worker can read and write, saved with the world.", 5, "minecraft:ender_chest", 5, 4, r("comms"), r("share"), 0, 0);
        node("workers4", "Fourth Worker", "Raises the worker limit to 4.", 8, "minecraft:armor_stand", 5, 2, r("workers3"), r(), 4, 0);
        node("land4", "Land Claim IV", "Four more chunk permits.", 10, "minecraft:mycelium", 5, 1, r("land3"), r(), 0, 4);
        // tier 6
        node("workers5", "Workforce", "Raises the worker limit to 5.", 12, "minecraft:armor_stand", 6, 2, r("workers4"), r(), 5, 0);
        node("land5", "Land Claim V", "Six more chunk permits.", 14, "minecraft:moss_block", 6, 1, r("land4"), r(), 0, 6);
    }

    public static Node get(String id) { return BY_ID.get(id); }

    /** The node that unlocks an API (or "share"), or null if the API is always available. */
    public static Node forApi(String api) { return START_APIS.contains(api) ? null : BY_API.get(api); }

    public static int maxTier() {
        int m = 0;
        for (Node n : NODES) m = Math.max(m, n.tier());
        return m;
    }

    public static int maxRow() {
        int m = 0;
        for (Node n : NODES) m = Math.max(m, n.row());
        return m;
    }
}
