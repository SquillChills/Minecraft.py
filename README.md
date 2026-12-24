# Minecraft.py

**Minecraft as a programming game.** You are the server admin: you never control a character. You watch the world from
an isometric camera and **write scripts that drive NPC workers** (lumberjacks, miners, builders, ...) in a Python-like
language, in the spirit of [*The Farmer Was Replaced*](https://store.steampowered.com/app/2060160/The_Farmer_Was_Replaced/).

![Minecraft](https://img.shields.io/badge/Minecraft-26.4.1-62b47a)
![Loader](https://img.shields.io/badge/Fabric-0.20.1%2B-dbd0b4)
![Java](https://img.shields.io/badge/Java-25-orange)
![Status](https://img.shields.io/badge/status-alpha-yellow)

> **Alpha software.** Expect rough edges, missing features and breaking changes between releases.

## Highlights

- **A full in-game IDE.** Code editor with syntax highlighting, autocomplete with signatures, live error checking, a
  console and an API reference, all docked around the world view.
- **Its own scripting language.** Python-*like* (indentation, `def`, `for`, `try/except`, f-strings, lists, dicts,
  comprehensions...), implemented in Java inside the mod. **No Python install needed** and nothing is ever shelled out.
- **Isometric admin camera.** Pan, rotate and zoom over your world. Workers that end up behind terrain show up as a
  black silhouette so you never lose track of them.
- **Real workers, real rules.** Workers start with no tools, mine with the best tool they carry, need line of sight to
  break a block, and craft from their own inventory.
- **Safe by design.** Scripts run in small slices per tick, so even `while True:` never freezes the game.
- **Chunk locking.** Developer worlds start with a single unlocked chunk, each chunk with its own biome. More territory
  is meant to be earned through an upcoming unlock tree.
- **Worker's-eye view.** Follow any worker in first person and watch your script work.

## Requirements

| | |
|---|---|
| Minecraft | **26.4.1** |
| Fabric Loader | 0.20.1 or newer |
| Fabric API | 0.170.0+26.4.1 or newer |
| Java | **25** |

[Sodium](https://modrinth.com/mod/sodium) is supported (the mod adjusts a couple of its culling options while the admin
view is open and restores them afterwards).

## Installation

1. Install Minecraft 26.4.1 with Fabric Loader and Fabric API (for example as a [Prism Launcher](https://prismlauncher.org/)
   instance).
2. Download `minecraft-py-<version>.jar` from the [Releases](https://github.com/SquillChills/Minecraft.py/releases)
   page. Use the plain jar, not the `-sources` or `-dev` jars.
3. Drop it into the instance's `mods` folder and launch the game.

## Getting started

1. On the **Create New World** screen, set **Game Mode** to **Developer**.
2. You spawn straight into the admin view. Press **N** (or the `+` button in the Workers panel) to spawn a worker.
3. Write a script in the editor and press **Ctrl+Enter** to save and run it. Output and errors appear in the console.

Outside Developer worlds the mod still works: press **K** to toggle the admin view.

### Your first script

```python
x, y, z = pos()
say(f"Starting at {x}, {y}, {z}")

logs = blocks("*_log", radius=20, limit=1)
if logs:
    lx, ly, lz = logs[0]
    goto(lx, ly, lz)
    print("mined:", mine(lx, ly, lz))
```

Three sample scripts (`hello`, `lumberjack`, `miner`) ship with the mod.

## The interface

| Area | What it does |
|---|---|
| **World** | `WASD` or click-and-drag to pan (Shift = fast), `Q` / `E` or right-click-drag rotate in 90 degree steps, mouse wheel or middle-click-drag to zoom, click a worker to select it. Hover a block or entity (right-click without dragging pins the tooltip so you can click a line to copy its value) for a white outline and a tooltip with its id, coordinates, block state, its distance from the selected worker (and whether it is within the 6-block reach) and a ready-to-use `mine(x, y, z)` call. The dotted outline marks your unlocked territory. |
| **Workers (left)** | One card per worker with its status. `+` spawns a worker, the eye icon follows it in first person, `x` removes it (click twice to confirm), `<` collapses the panel to a small tab. Drag the left sidebar's right edge to resize it. |
| **Files (left, below Workers)** | The saved scripts in `<world>/minecraft_py/scripts` (each world has its own), with a search box to filter them. Click one to open it in the selected worker's editor (current edits are saved first), `+` creates a new script, `x` (on hover, click twice to confirm) deletes one, each worker's own script lives in a `workers` folder (the only scripts that can be run, deleted only by removing the worker), the samples live in `examples`, and any other script is a reference you can `import` from a worker script (for example `import utils` or `from utils import helper`), `v` collapses the panel, and dragging the bar between Workers and Files resizes it. |
| **Editor (right)** | The script of the selected worker. `>` collapses the whole editor + console dock to a small tab. Drag its left edge to resize the width, and the divider above the console to resize the height. |
| **Console (bottom right)** | `print()` output, `say()` messages and errors. Click an error line to jump to that line of code. The `v` button left of the header collapses it so the editor fills the dock. **Halt** toggles whether an `NpcError` stops the script (off by default); when off, failed actions are logged as `[NpcError ignored]` and return `None`, so the script keeps running. |

### Editor shortcuts

| Key | Action |
|---|---|
| `Ctrl+Enter` / `F5` | Save and run |
| `Shift+F5` | Stop |
| `Ctrl+S` | Save |
| `Ctrl+Space` | Autocomplete |
| `Ctrl+/` | Comment / uncomment |
| `Ctrl+D` | Duplicate line |
| `Alt+Up` / `Alt+Down` | Move line |
| `Tab` / `Shift+Tab` | Indent / dedent |
| `Ctrl+Z` / `Ctrl+Y` | Undo / redo |
| `F1` | API reference (click an entry to insert it) |
| `Esc` | Leave the editor, then open the pause menu |

Autocomplete also completes item and block ids for parameters named `item` and `block`, and the line a script is
currently executing is highlighted in the editor. Scripts are plain files in `<world>/minecraft_py/scripts/*.py` (per world), so you
can edit them in any external editor too.

## The language

```python
def chop(x, y, z):
    try:
        goto(x, y, z)
        return mine(x, y, z)
    except NpcError as e:
        print(f"stuck at {x},{y},{z}: {e}")
        return {}

total = {}
for x, y, z in blocks("*_log", radius=16):
    for item, n in chop(x, y, z).items():
        total[item] = total.get(item, 0) + n
print("collected:", total)
```

**Supported:** `int float str bool None`, lists, tuples, dicts, slicing, `+ - * / // % **`, chained comparisons,
`and or not`, `in`, `is`, `if/elif/else`, `while`, `for` (with tuple unpacking), `break/continue/pass`, `def` (default
and keyword arguments, closures, `global`), `lambda`, list comprehensions and generator arguments,
`try/except [Type] [as e]/finally`, `raise`, f-strings (`{x:.2f}`), `%` formatting, `str.format`, `import math` /
`import random`, the usual builtins (`print len range str int float abs min max sum round sorted list tuple dict
enumerate zip ...`) and list / dict / string methods.

**Not supported (yet):** classes, sets, `*args` / `**kwargs`, `with`, `yield`, `del`, `nonlocal`.

Every worker action runs on the server thread and raises `NpcError` when it fails, so wrap risky calls in
`try/except NpcError`.

## Worker API

The same reference is available in game with **F1**. Calls are available as bare names (`goto(...)`); the older `npc.`
prefix (`npc.goto(...)`) still works. Positions can also be passed as one tuple: `goto(pos())`.

### Movement

| Call | Description |
|---|---|
| `goto(x, y, z)` | Walk to a block. Returns the position reached. Raises `NpcError` if there is no path or the target is locked. |
| `move(direction, steps=1)` | Walk in a direction: `move(North)`, `move(East, 3)`. `North` = -Z, `East` = +X, `South` = +Z, `West` = -X. |
| `pos()` | Current block position `(x, y, z)`. |
| `surface_y(x, z)` | Height of the top solid block at `(x, z)`. |
| `jump()` | Jump once on the spot. |
| `pillar(item, amount=1)` | Jump and place a block under the worker's feet, `amount` times (1-64), climbing straight up. Needs the blocks in its inventory and room above its head. Returns the new position. |

### Work

| Call | Description |
|---|---|
| `mine(x, y, z)` | Break a block within 6 blocks (needs line of sight). Uses the best tool in the inventory. Returns `{item: count}`. |
| `place(x, y, z, item)` | Place a block from the inventory within 6 blocks. |
| `craft(item, times=1)` | Craft from the inventory. `item` may contain `*` like `blocks()`: `craft("*_wood", 4)` crafts the first matching item the worker has materials for. 2x2 recipes work anywhere; 3x3 recipes need a crafting table within 6 blocks. Returns `{item: count made}`. |
| `cost(item)` | Materials one craft needs, as `{item: count}`. Accepts the same `*` wildcards as `craft`. |
| `deposit(x, y, z, item=None, count=None)` | Put items into the chest at a position (everything if `item` is omitted). Returns how many moved. |
| `withdraw(x, y, z, item, count=None)` | Take items out of a chest. Returns how many moved. |

### Senses

| Call | Description |
|---|---|
| `blocks(block, radius=16, limit=32)` | Nearby blocks matching an id or pattern (`"*_log"`, `"*_ore"`), nearest first, as `[(x, y, z), ...]`. |
| `block_at(x, y, z)` | Block id at a position, e.g. `"minecraft:stone"`. |
| `inventory()` | Everything carried, as `{item: count}`. |
| `count(item)` | How many of an item the worker carries. |
| `sneak(enabled?)` | Toggle crouching; `sneak(True)` / `sneak(False)` set it. Returns whether the worker is now crouching. |
| `biome(x?, y?, z?)` | Biome id at a position, or at the worker when called with no arguments. |
| `weather()` | `"clear"`, `"rain"`, `"snow"` or `"thunder"` at the worker (`"clear"` when under cover or in a dry biome). |
| `time()` | Time of day in ticks, 0-23999: 0 sunrise, 6000 noon, 12000 sunset, 18000 midnight. Night is roughly 13000-23000. |
| `light(x?, y?, z?)` | Light level 0-15 at a position, or at the worker when called with no arguments (sky and block light combined). |
| `hunger()` | The worker's food level, 0 (starving) to 20 (full). Drops by 1 every minute and per 30 blocks sprinted; no starvation damage. While above 0, `goto()` / `move()` sprint (30% faster). |
| `eat(item=None)` | Eat one food item from the inventory (`*` patterns work; omit to eat the first food found). Returns the new food level. |
| `equip(item)` | Equip an item from the inventory: armor goes onto its armor slot, anything else is held in the main hand. `item` may contain `*`, e.g. `equip("*_pickaxe")`. |
| `skin(name)` | Change the worker's skin to that of a Minecraft player, e.g. `skin("Notch")`. Empty name resets to default. Needs internet; slim-arm skins use the wide model. |
| `entities(type?, radius?, limit?)` | Nearby entities (not the worker itself), nearest first, as a list of dicts `{id, type, x, y, z, distance}`. `type` is an id or a `*` pattern like `"*zombie*"`; omit it for everything. `radius` defaults to 16 (max 24), `limit` to 32. |
| `attack(target)` | Hit an entity once with the equipped item (`equip(...)` a weapon first). `target` is a dict from `entities()` or its `id`; it must be within 3 blocks and in line of sight. Takes half a second and returns the target's health afterwards (`0` if it died). |
| `health(target?)` | Health of the worker (no argument) or of another entity (dict from `entities()` or its `id`). `0` if gone or dead. Players cannot be queried. |
| `till(x, y, z)` | Turn dirt, grass or a path block into farmland. Needs a hoe equipped (`equip("*_hoe")`). |
| `plant(x, y, z, seed)` | Plant a seed, crop or sapling from the inventory on the soil block at `(x, y, z)`. |
| `harvest(x, y, z)` | Harvest the fully grown crop on that soil block (or the crop itself). Raises `NpcError` while still growing. Drops fall to the ground; use `pickup()`. Returns `{item: count}`. |
| `fish(x, y, z)` | Cast a fishing rod (`equip("fishing_rod")`) at an open water block within reach, wait 5-15 s for a bite, and collect the vanilla fishing loot into the inventory. Returns `{item: count}`. Unlocked by "Angling". |
| `use(x, y, z)` | Use the equipped item on a block: bone meal, flint and steel, buckets, placing blocks... |
| `interact(x, y, z)` | Right-click a block with an empty hand: doors, trapdoors, gates, buttons, levers. |
| `drop(item, count=None)` | Drop items on the ground (everything of that item if `count` is omitted). Returns how many. |
| `pickup(radius=3)` | Pick up items on the ground within `radius` (max 6). **Mined blocks and kills no longer go straight into the inventory.** Returns `{item: count}`. |
| `fuel(item=None, count=None)` | Load fuel into the furnace within 6 blocks. Returns how many items were loaded. |
| `smelt(item, count=1)` | Load items into the furnace within reach and wait for them to smelt; results go into the inventory. Needs `fuel()` first. Returns `{item: count made}`. |
| `workers()` | The other workers as `[{name, x, y, z, status}, ...]` (`status` is `"idle"`, `"running"` or `"waiting"`). |
| `send(worker, msg)` / `receive()` | A message queue: `send("Bob", "ready")`; `receive()` returns `(sender, text)` or `None`. |
| `run(worker, script=None)` / `stop(worker)` | Start (its own script by default) or stop another worker's script. |
| `distance(x, y, z)` | Distance in blocks from the worker to the centre of a block. Also `distance("*_log")`: distance to the nearest matching block within 24 blocks (`None` if there is none). `mine` and `place` reach up to 6. |

### Utility

| Call | Description |
|---|---|
| `say(msg)` | Show a message in the console (and as a speech bubble above the worker). |
| `wait(seconds=1)` | Pause the script. |

### Shared storage

`share` is a dict visible to every script in the world and saved with it (`share.json` in the world's `minecraft_py` folder), e.g. `share["wood"] = share.get("wood", 0) + 5`. Values must be numbers, text, booleans, `None`, lists or dicts.

## Progression and Sandbox worlds

On the Create World screen, the Game Mode button offers two Minecraft.py modes:

- **Progression** - you start with one worker, one chunk and a handful of commands (`goto`, `move`, `mine`, `pickup`,
  `blocks`, `inventory`, `say`, ...). Everything else is bought in the **Unlock Tree** (button at the top of the screen, or
  press `U`): new commands (crafting, building, smelting, farming, combat, messaging...), more workers (limit 1 -> 5) and
  chunk permits to claim neighbouring land. Using a locked command raises an `NpcError` that tells you what to unlock.
- **Sandbox** - every command and worker is unlocked and claiming chunks is free.

**Credits come from advancements.** Completing a vanilla advancement or one from this mod's *Minecraft.py* tab pays credits
(task 1, goal 3, challenge 5). Your workers do the work: whenever a worker carries a new item, kills a mob, plants a seed or
eats, the matching vanilla advancement trigger fires for you, so the normal toast appears and the credits arrive. The Unlock
Tree's **Goals** tab lists everything a worker can earn (mine a log, craft a table, smelt iron, ...) and the **Land** tab
shows a map where you spend chunk permits. The tree starts with two credits and is ordered so each purchase teaches one new idea.

Progression state is stored in `minecraft_py/progress.json` in the world folder. The advancements are generated by
`tools/gen_advancements.py`.

## Multiplayer

Minecraft.py worlds are co-op: everyone on the server gets the admin view (start the server with
`-Dminecraft_py.requireOp=true` to limit it to operators). All admins share the same workers, credits, unlock tree and land.
Scripts are **edited live together**: every keystroke is merged on the server (line-based three-way merge; if two people edit
the same line at the same moment, the later edit wins), changes appear in everyone's editor without moving their cursor, and a
chip shows who edited last. Each accepted edit is saved to disk, so *Run* always uses the latest text.

For a dedicated server, add `-Dminecraft_py.mode=progression` (or `sandbox`) the first time the world starts - there is no
Create World screen to pick it.

## Developer worlds and chunk locking

A Minecraft.py world has **one unlocked chunk** at first - the one you spawn in. Only unlocked chunks are sent to your client,
and workers can only move, mine, place and look inside them. Every chunk gets its own biome, and the starting chunk is
always one where trees grow, so a new world can never be softlocked without wood. More chunks are claimed from the Unlock
Tree's Land tab.

The unlocked set is stored in `minecraft_py_chunks.json` in the world folder.

## Building from source

You need **JDK 25** (set `JAVA_HOME`).

```powershell
.\gradlew.bat build --console=plain    # jar in build/libs/minecraft-py-<version>.jar
.\gradlew.bat runClient                # development client
```

Developer aids (JVM properties):

| Property | Effect |
|---|---|
| `-Dminecraft_py.selftest=true` | Creates a Developer world, spawns a worker, runs a test script, saves screenshots to `run/screenshots` and quits. Logs `SELFTEST ...` lines to `run/logs/latest.log`. |
| `-Dminecraft_py.audit=true` | Forces every mixin to apply and logs `MINECRAFT_PY-AUDIT-OK`. |

## Project layout

```
src/main/java/dev/minecraftpy/
  lang/       lexer, parser, AST, tree-walking interpreter (no Minecraft dependency)
  script/     ApiSpec (single source of truth for the API), ScriptSession, NpcApi, actions, crafting
  net/        client <-> server admin packets
  entity/     the NPC worker entity
  mixin/      camera, projection, rendering and chunk-locking mixins
  client/     admin screen, code editor (client/ui), silhouettes, self-test
  ChunkLock, BiomePicker, DevWorld   Developer-world chunk and biome handling
```

To add a worker API: declare it in `ApiSpec`, implement it in `NpcApi`, convert tuple/dict results in
`ScriptSession.convert` if needed, and document it here.

## Roadmap

- More worker APIs
- More language features (classes, sets, `with`, ...)

## License

MIT
