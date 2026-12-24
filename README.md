<h1 align="center">Minecraft.py</h1>

<p align="center"><b>Minecraft as a programming game.</b><br>
You are the server admin. You never control a character: you watch the world from an isometric camera and
<b>write scripts that drive NPC workers</b> in a Python-like language.</p>

<p align="center">
  <img alt="Minecraft" src="https://img.shields.io/badge/Minecraft-26.4.1-62b47a">
  <img alt="Loader" src="https://img.shields.io/badge/Fabric-0.20.1%2B-dbd0b4">
  <img alt="Java" src="https://img.shields.io/badge/Java-25-orange">
  <img alt="Status" src="https://img.shields.io/badge/status-alpha-yellow">
  <img alt="License" src="https://img.shields.io/badge/license-MIT-blue">
</p>

![The admin view: workers, code editor and console around the isometric world](docs/images/admin-view.png)

Inspired by [*The Farmer Was Replaced*](https://store.steampowered.com/app/2060160/The_Farmer_Was_Replaced/) and
*Kingdom.py*: you start with a worker that can barely walk and mine, and you automate your way up through crafting,
smelting, farming, fishing, combat and an entire workforce, earning the right to use each new command by completing
Minecraft's own advancements.

> **Alpha software.** Expect rough edges, missing features and breaking changes between releases.
>
> **Multiplayer note:** in a Minecraft.py world every player on the server is an admin by default and can run scripts. Start the server with `-Dminecraft_py.requireOp=true` if you only want operators to have access.

## Contents

[Features](#features) - [Requirements](#requirements) - [Installation](#installation) - [Getting started](#getting-started) -
[The interface](#the-interface) - [The language](#the-language) - [Worker API](#worker-api) -
[Progression and Sandbox](#progression-and-sandbox-worlds) - [Multiplayer](#multiplayer) -
[Chunk locking](#developer-worlds-and-chunk-locking) - [Building](#building-from-source) - [Roadmap](#roadmap)

## Features

- **A full in-game IDE.** Syntax-highlighted editor with autocomplete and signatures, live error checking, a console and
  an API reference, all docked around the world view. `Ctrl+Scroll` zooms the editor font.
- **Its own scripting language.** Python-*like* (`def`, `for`, `try/except`, f-strings, lists, dicts, comprehensions...),
  implemented in Java inside the mod. **No Python install needed.**
- **Isometric admin camera.** Pan, rotate and zoom. Workers hidden behind terrain show as a silhouette.
- **Real workers, real rules.** They start with no tools, mine with the best tool they carry, need line of sight to break
  a block, and craft, smelt, farm, fish and fight from their own inventory.
- **Progression or Sandbox.** An Unlock Tree gates commands, worker count and land. Credits are earned when your workers
  complete vanilla advancements. Sandbox unlocks everything.
- **Live multiplayer co-editing.** Several admins edit the same scripts at once, with a shared tree, workers and land.
- **Chunk locking.** Start with one chunk (each with its own biome) and claim more as you progress.
- **Worker's-eye view.** Follow any worker in first person and watch your script run.
- **Safe by design.** Scripts run in small slices per tick, so `while True:` never freezes the game.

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
   page.
3. Drop it into the instance's `mods` folder and launch the game.

## Getting started

1. On **Create New World**, press the **Game Mode** button until it reads **Progression** or **Sandbox**.
2. You spawn straight into the admin view. Press **N** (or `+` in the Workers panel) to spawn a worker.
3. Write a script in the editor and press **Ctrl+Enter** to save and run it. Output and errors appear in the console.

Outside Minecraft.py worlds the mod still works: press **K** to toggle the admin view.

### Your first script

```python
x, y, z = pos()
say(f"Starting at {x}, {y}, {z}")

logs = blocks("*_log", radius=20, limit=1)
if logs:
    lx, ly, lz = logs[0]
    goto(lx, ly, lz)
    print("mined:", mine(lx, ly, lz))
    pickup()
```

Mining a log completes the *Timber!* advancement, which pays your first credit. Three sample scripts (`hello`,
`lumberjack`, `miner`) ship in the `examples` folder.

## The interface

| Area | What it does |
|---|---|
| **World** | `WASD` or click-and-drag to pan (Shift = fast), `Q` / `E` or right-click-drag rotate in 90 degree steps, mouse wheel or middle-click-drag to zoom, click a worker to select it. Hover a block or entity for an outline and a tooltip with its id, coordinates, distance from the selected worker and a ready-to-use `mine(x, y, z)` call (right-click pins the tooltip so you can click a line to copy it). The dotted outline marks your unlocked territory. |
| **Workers (left)** | One card per worker with its status and the line it is running. `+` spawns a worker (the header shows `n/limit`), the eye icon follows it in first person, the chest icon opens its inventory, `x` removes it (click twice to confirm). |
| **Files (left)** | Scripts in `<world>/minecraft_py/scripts`, with search. Each worker's script lives in `workers/`, samples in `examples/`, and any other file is a module you can `import` from a worker script. |
| **Editor (right)** | The selected worker's script. `Ctrl+Scroll` scales the font. When someone else edits the same script, a chip shows who. |
| **Console (bottom right)** | `print()`, `say()` and errors. Click an error to jump to its line. **Halt** toggles whether an `NpcError` stops the script. |
| **Unlock Tree** | The pill at the top of the screen, or press `U`. See [Progression](#progression-and-sandbox-worlds). |

| Docs and autocomplete | Worker inventory |
|---|---|
| ![The in-game API reference. Commands you have not unlocked yet carry a red LOCKED badge](docs/images/api-docs.png) | ![Inspecting a worker's inventory](docs/images/worker-inventory.png) |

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
| `Ctrl+Scroll` | Scale the editor font |
| `F1` | API reference (click an entry to insert it) |
| `Esc` | Leave the editor, then open the pause menu |

Autocomplete also completes item and block ids for parameters named `item` and `block`, and the line a script is
executing is highlighted. Scripts are plain files, so you can edit them in any external editor too.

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

### Senses and actions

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

On the Create World screen the Game Mode button offers two Minecraft.py modes:

- **Progression** - you start with one worker, one chunk, two credits and a handful of commands (`goto`, `move`, `mine`,
  `pickup`, `blocks`, `inventory`, `say`, ...). Everything else is bought in the **Unlock Tree**. Using a locked command
  raises an `NpcError` telling you exactly what to unlock.
- **Sandbox** - every command and worker is unlocked and claiming chunks is free.

![The Unlock Tree and its Goals tab](docs/images/unlock-goals.png)

### The Unlock Tree

Twenty-three nodes introduce one idea at a time. A node unlocks when its prerequisites are owned and you can pay.

| Tier | Nodes |
|---|---|
| 0 | Crafting |
| 1 | Building (`place`, `pillar`), Land Claim I, Second Worker |
| 2 | Tool Belt (`equip`, `sneak`), Surveying (`biome`, `weather`, `time`, `light`), Rations (`hunger`, `eat`), Costume (`skin`) |
| 3 | Storage (`deposit`, `withdraw`, `drop`), Smelting (`fuel`, `smelt`), Combat (`attack`, `health`, `entities`), Farming (`till`, `plant`, `harvest`), Land Claim II |
| 4 | Redstone Hands (`use`, `interact`), **Angling (`fish`)**, Third Worker, Teamwork (`workers`, `send`, `receive`), Land Claim III |
| 5 | Supervisor (`run`, `stop`), Shared Memory (`share`), Fourth Worker, Land Claim IV |
| 6 | Workforce (5 workers), Land Claim V |

### Credits come from advancements

Completing a vanilla advancement, or one from this mod's own *Minecraft.py* tab, pays credits: **task 1, goal 3,
challenge 5**. Your workers do the work. Whenever a worker carries a new item, kills a mob, plants a seed or eats, the
matching advancement trigger fires for you, so the normal toast appears and credits arrive. The **Goals** tab lists
everything a worker can earn; the **Land** tab is a map where you spend chunk permits.

![Claiming land in the Unlock Tree](docs/images/unlock-land.png)

Progression state is stored in `minecraft_py/progress.json` in the world folder. The mod's advancements are generated by
`tools/gen_advancements.py`.

## Multiplayer

Minecraft.py worlds are co-op: everyone on the server gets the admin view (start with `-Dminecraft_py.requireOp=true` to
limit it to operators). All admins share the same workers, credits, unlock tree and land.

Scripts are **edited live together**: edits are merged on the server (line-based three-way merge; if two people change the
same line at the same moment, the later edit wins), appear in everyone's editor without moving their cursor, and are saved
to disk, so *Run* always uses the latest text.

For a dedicated server, add `-Dminecraft_py.mode=progression` (or `sandbox`) the first time the world starts - there is no
Create World screen to pick it.

## Developer worlds and chunk locking

A Minecraft.py world has **one unlocked chunk** at first. Only unlocked chunks are sent to your client, and workers can
only move, mine, place and look inside them. Every chunk gets its own biome, and the starting chunk is always one where
trees grow, so a new world can never be softlocked without wood. More chunks are claimed from the Land tab. The unlocked
set is stored in `minecraft_py_chunks.json` in the world folder.

## Building from source

You need **JDK 25** (set `JAVA_HOME`).

```powershell
.\gradlew.bat build --console=plain    # jar in build/libs/minecraft-py-<version>.jar
.\gradlew.bat runClient                # development client
```

Developer aids (JVM properties):

| Property | Effect |
|---|---|
| `-Dminecraft_py.selftest=true` | Creates a world, spawns a worker, runs a test script, saves screenshots to `run/screenshots` and quits. Logs `SELFTEST ...` lines to `run/logs/latest.log`. |
| `-Dminecraft_py.selftest.ui=true` | UI tour: screenshots of every panel at default size and fullscreen. |
| `-Dminecraft_py.selftest.guiscale=N` | GUI scale for the UI tour (3 gives roomier screenshots). |
| `-Dminecraft_py.selftest.mode=progression` | Run the self-test in a Progression world (default is Sandbox). |
| `-Dminecraft_py.selftest.script=<path>` | Run this script instead of the built-in test. |
| `-Dminecraft_py.selftest.kit=true` | Give the worker a kit and nearby blocks so every API can be exercised. |
| `-Dminecraft_py.audit=true` | Forces every mixin to apply and logs `MINECRAFT_PY-AUDIT-OK`. |

## Project layout

```
src/main/java/dev/minecraftpy/
  lang/       lexer, parser, AST, tree-walking interpreter (no Minecraft dependency)
  script/     ApiSpec (single source of truth for the API), ScriptSession, NpcApi, actions, crafting,
              advancement triggers, live co-editing (ScriptSync, TextMerge)
  net/        client <-> server admin packets
  entity/     the NPC worker entity
  mixin/      camera, projection, rendering, world-creation and chunk-locking mixins
  client/     admin screen, code editor and Unlock Tree (client/ui), silhouettes, self-test
  UnlockTree, Progress              progression, credits and unlocks
  ChunkLock, BiomePicker, DevWorld  chunk and biome handling, world modes
tools/gen_advancements.py           generates the mod's advancement data pack
```

To add a worker API: declare it in `ApiSpec`, implement it in `NpcApi`, convert tuple/dict results in
`ScriptSession.convert` if needed, assign it to a node in `UnlockTree`, and document it here.

## Roadmap

- More worker APIs
- More language features (classes, sets, `with`, ...)
- More advancement goals and unlock tree nodes

## Contributing

Issues and pull requests are welcome. Please build and, for gameplay changes, run the self-test (see above) before sending a PR.

## License

[MIT](LICENSE). Minecraft.py is an unofficial fan project and is not affiliated with or endorsed by Mojang Studios or Microsoft. *Minecraft* is a trademark of Mojang Studios; screenshots show the unmodified game.
