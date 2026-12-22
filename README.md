# Minecraft.py - Minecraft as a programming game

You are the **server admin**. You never control a character: you look at the world from an isometric camera and
**program NPC workers** (miners, lumberjacks, ...) with a Python-like language, in the spirit of *The Farmer Was Replaced*.

* Minecraft **26.4.1**, Fabric Loader >= 0.20.1, Fabric API 0.170.0+26.4.1, Java 25
* **No Python needed.** Scripts are written in Minecraft.py's own Python-*like* language, implemented in Java inside the mod
  (`dev.minecraftpy.lang`). It looks and feels like Python (indentation, `def`, `for`, `try/except`, f-strings, lists, dicts...)
  but is not Python.

## Developer game mode

On the *Create New World* screen, **Game Mode** has a fourth option: **Developer**. A Developer world:

* starts straight in the admin view (no key press),
* shows the coding UI at once: worker roster (left), code editor + console + API docs (right), the world in between,
* has **only one unlocked chunk** (the one you spawn in). Only unlocked chunks are sent to your client - so only they are
  rendered - and workers can only move, mine, place and look inside them. (`minecraft_py_chunks.json` in the world folder stores
  the unlocked set; `ChunkLock.unlock(cx, cz)` is the hook the future **unlock tree** will call.)

Outside Developer worlds the mod still works: press **K** to toggle the admin view.

## The interface

* **World** - `WASD` or click-and-drag pan (Shift = fast), `Q/E` rotate 90 degrees, mouse wheel zoom,
  click a worker to select it. The dotted outline is your unlocked territory.
* **Roster (left)** - one card per worker: status (IDLE / RUNNING / WALKING / MINING / ERROR), health, inventory.
  `+ SPAWN WORKER` (or `N`) creates one at the centre marker.
* **Editor (right)** - syntax colouring, line numbers, mouse + keyboard selection, undo/redo, auto-indent, auto-closing
  brackets and quotes, **autocomplete with signatures** (`npc.` shows the whole API), parameter hints while typing a call,
  live syntax errors, and the **currently executing line highlighted** while a script runs.

  | Key | Action |
  |---|---|
  | `Ctrl+Enter` / `F5` | save + run |
  | `Shift+F5` | stop |
  | `Ctrl+S` | save |
  | `Ctrl+Space` | autocomplete |
  | `Ctrl+/` | comment / uncomment |
  | `Ctrl+D` | duplicate line |
  | `Alt+Up/Down` | move line |
  | `Tab` / `Shift+Tab` | indent / dedent |
  | `Ctrl+Z` / `Ctrl+Y` | undo / redo |
  | `F1` | API reference (click an entry to insert it) |
  | `Esc` | leave the editor, then open the pause menu |

* **Console (bottom right)** - `print()` output, `say()` messages and errors. Click an error line to jump to the code.

## The language

```python
x, y, z = npc.pos()
for i in range(1, 25):
    try:
        npc.mine(x + i, y, z)
        goto(x + i, y, z)
    except NpcError as e:
        print("stuck:", e)
        break
print(f"done, carrying {npc.inventory()}")
```

Supported: `int float str bool None`, lists, tuples, dicts, slicing, `+ - * / // % **`, comparisons (chained), `and or not`,
`in`, `is`, `if/elif/else`, `while`, `for` (with tuple unpacking), `break/continue/pass`, `def` (defaults, keyword args,
closures, `global`), `lambda`, list comprehensions and generator arguments, `try/except [Type] [as e]/finally`, `raise`,
f-strings (`{x:.2f}`), `%` formatting, `str.format`, `import math` / `import random`, and the usual builtins
(`print len range str int float abs min max sum round sorted list tuple dict enumerate zip ...`) plus list/dict/str methods.
Not supported (yet): classes, sets, `*args/**kwargs`, `with`, `yield`, `del`, `nonlocal`.

Scripts never freeze the game: they run in slices of 600 steps per tick, so even `while True:` is safe (the step budget is
the knob a future upgrade can raise). Every NPC action runs on the server thread; `NpcError` is raised when one fails.

### NPC API (also shown in the in-game docs, `F1`)

| Call | Returns |
|---|---|
| `goto(x, y, z)` | final `(x, y, z)` |
| `npc.pos()` / `npc.surface_y(x, z)` | `(x, y, z)` / `int` |
| `npc.mine(x, y, z)` | `{item: count}` |
| `npc.place(x, y, z, item)` | `None` |
| `npc.deposit(x, y, z, item=None, count=None)` / `npc.withdraw(x, y, z, item, count=None)` | items moved |
| `npc.find(block, radius=16, limit=32)` | `[(x, y, z), ...]` nearest first (`"*_ore"` patterns work) |
| `npc.block_at(x, y, z)` / `npc.inventory()` / `npc.count(item)` / `npc.health()` | `str` / `dict` / `int` / `float` |
| `npc.say(msg)` / `npc.wait(seconds=1)` | `None` |

The API calls are also available without the `npc.` prefix, and position arguments can be passed as one tuple
(`goto(pos)`). Scripts are plain files in `config/minecraft_py/scripts/*.py`, so any external editor works too.

## Building

```powershell
.\gradlew.bat build        # jar in build/libs
.\gradlew.bat runClient    # dev client
```

Developer aids (JVM properties): `-Dminecraft_py.audit=true` forces every mixin to be applied and logs `MINECRAFT_PY-AUDIT-OK`;
`-Dminecraft_py.selftest=true` creates a Developer world, spawns a worker, runs a test script, saves screenshots and quits.

## Layout

* `dev.minecraftpy.lang` - lexer, parser, AST, interpreter (no Minecraft dependency)
* `dev.minecraftpy.script` - `ApiSpec` (single source of truth for the API), `ScriptSession` (runs a script on its own thread
  with strict hand-off to the server thread), NPC actions
* `dev.minecraftpy.ChunkLock` + `mixin/PlayerChunkSenderMixin` - chunk locking
* `dev.minecraftpy.client` / `client.ui` - admin screen, code editor
