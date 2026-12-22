# Minecraft.py — project notes for Claude

Fabric mod for **Minecraft 26.4.1** (Mojang names, **Java 25**, Fabric API 0.170.0+26.4.1). The player is a "server admin" with an isometric view and writes scripts in the mod's **own Python-like language (NOT real Python)** to drive NPC workers — in the spirit of *The Farmer Was Replaced*.

Roadmap: unlock tree for more chunks (only 1 chunk is unlocked by default), more worker APIs.

## Build / test
- Needs JDK 25 (set `JAVA_HOME`). Build: `.\gradlew.bat build --console=plain -q` (silent = success). Output: `build/libs/minecraft-py-0.1.0.jar` (use this one, not the `-sources`/`-dev` jars).
- Install for manual testing: copy that jar into the `mods` folder of a Prism "26.4.1 Fabric" instance (Sodium + Fabric API).
- UI tour: add `-Dminecraft_py.selftest.ui=true` to the self-test for screenshots of docs/inventory at default size and fullscreen.
- Self-test (dev client, scripted): `$env:JAVA_TOOL_OPTIONS='-Dminecraft_py.selftest=true'; .\gradlew.bat runClient --console=plain -q`, then read `run/logs/latest.log` (grep `SELFTEST`, `console|`) and `run/screenshots/*.png`. Logic lives in `client/SelfTest.java`. A full cycle takes ~1.5–3 min; keep verification minimal — the user dislikes slow tests.
- Do not extract the Minecraft jar. Inspect classes with `javap -private [-c] -cp <minecraft-merged-deobf-26.4.1.jar> <class>` (jar is in `~/.gradle/caches/fabric-loom/minecraftMaven/...`). Never javap the whole jar (too slow); target single classes.
- Releases: tag `vX.Y.Z-alpha`, `gh release create ... --prerelease` with the built jar. Commit/push only when the user asks.

## Architecture (`src/main/java/dev/minecraftpy/`)
- `lang/`: Lexer → Parser → AST → tree-walking `Interpreter`. `Host` interface connects to the game; bare API names resolve via `host.hasApi`. Constants `North/East/South/West` are root vars (strings).
- `script/`: `ApiSpec` (declares every API: `api(category,name,"x:n, y:n, item:s?",returns,timed,doc)`; `n/s/a` = number/string/array, trailing `?` optional), `ScriptSession` (`convert` maps results to script values), `NpcApi` (`action(op,args)` returns timed `NpcAction`s; `instant(...)` for instant ops; `ApiException`), `Actions` (Move, MoveDir, Mine, Place, Transfer, Wait), `Crafting` (recipes, `cost`, `craft`), `NpcAction` base (`init/run/succeed/fail/cancel`). To add an API: `ApiSpec` entry + `NpcApi` case (+ `ScriptSession.convert` if it returns a tuple/dict) + docs/README.
- API names: `goto(x,y,z)`, `move(direction, steps?)`, `pillar(item, amount?)`, `jump()`, `mine`, `place`, `craft(item, times?)`, `cost(item)`, `say`, `blocks`, `entities`, `distance(x,y,z)`, `inventory`, `pos` … (no `npc.` prefix; `npc` global kept for compatibility). Workers spawn with no tools; mining uses the best tool in inventory, requires line of sight (`Actions.canSee`). 2x2 crafts anywhere, 3x3 needs a crafting table within 6 blocks.
- `ChunkLock`, `BiomePicker`, `mixin/MultiNoiseBiomeSourceMixin`: Developer worlds only (marker `minecraft_py_developer`, unlocked set `minecraft_py_chunks.json`). The client empties locked chunks. Each chunk gets its own biome (seeded hash); the initial chunk is always a log-growing biome (verified/fallback trees) so the game is never softlocked.
- `net/AdminHandler`: server-side handling of admin packets (spawn workers, run scripts).
- `client/`: `AdminScreen` (floating-card IDE: workers panel, code editor, console, docs; drag-pan, resizable panels; worker first-person "follow" view via `syncHands()`), `client/ui/CodeEditor` (syntax highlight, autocomplete incl. item/block ID completion for params named `item`/`block`), `AdminState`, `SelfTest`.
- Camera: `CameraMixin`/`ProjectionMixin` give the isometric ortho camera (reverse-Z). `AdminState` sets `THIRD_PERSON_BACK` while active.

## Minecraft 26.x gotchas
- Input is SDL-based (Esc key code seen as 41); Esc also polled in `AdminScreen.tick()`.
- Rendering uses `GuiGraphicsExtractor` (`fill`, `blit(GuiPipeline.TEXTURED, ...)`, `item`, `pose()` is a Matrix3x2fStack). Depth is reverse-Z.
- HUD class is `net.minecraft.client.gui.Hud`; `GuiMixin` cancels only specific `extract*` sub-methods. **Never cancel `Hud.extractRenderState` as a whole** — the first-person hand composite depends on it. **Never cancel `Gui`** — it hosts the screen.
- Real first-person viewmodel in worker view: `GameRendererMixin` redirects `getPlayerMode` (→ SURVIVAL) and `isFirstPerson` (→ true) in `renderItemInHand` while following, and forces `AvatarRenderState.isInvisible=false`. `syncHands()` copies the worker's main-hand item to the local player and mirrors its swing (the player swings whenever the worker swings and the player isn't already).
- Recipes: `server.getRecipeManager().getRecipes()` → `RecipeHolder<?>`; results via `CraftingRecipe.display()` → `RecipeDisplay.result()`.

## Conventions
- Language is intentionally Python-*like*; never shell out to real Python.
- Source files have mixed CRLF/LF line endings — prefer single-line anchors for scripted edits.
