package dev.minecraftpy.script;

import dev.minecraftpy.MinecraftPyMod;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Scripts live in <world folder>/minecraft_py/scripts/*.py (Minecraft.py's own Python-like language) so they can also be edited externally. */
public final class ScriptStore {
    private static final Pattern VALID = Pattern.compile("((workers|examples)/)?[A-Za-z0-9_-]{1,40}");
    private static final String[] SAMPLES = {"hello", "miner", "lumberjack"};

    public static final String WORKER_DIR = "workers/";
    public static final String EXAMPLES_DIR = "examples/";

    private ScriptStore() {}

    /** Worker scripts live in their own folder and can only be deleted together with their worker. */
    public static boolean isWorkerScript(String name) {
        return name != null && name.startsWith(WORKER_DIR);
    }

    private static Path worldRoot;

    /** Scripts belong to the world: they live in <world>/minecraft_py/. */
    public static Path root() {
        return worldRoot != null ? worldRoot : FabricLoader.getInstance().getConfigDir().resolve("minecraft_py");
    }

    public static Path dir() {
        return root().resolve("scripts");
    }

    public static boolean validName(String name) {
        return name != null && VALID.matcher(name).matches();
    }

    public static Path file(String name) {
        return dir().resolve(name + ".py");
    }

    public static void init(net.minecraft.server.MinecraftServer server) {
        worldRoot = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("minecraft_py");
        try {
            Files.createDirectories(dir());
            Files.createDirectories(dir().resolve(EXAMPLES_DIR));
            for (String s : SAMPLES) {
                // the samples used to live next to the user's scripts: drop the untouched old copies
                Path old = file(s);
                try (InputStream in = ScriptStore.class.getResourceAsStream("/minecraft_py/samples/" + s + ".py")) {
                    if (in != null && Files.exists(old) && java.util.Arrays.equals(Files.readAllBytes(old), in.readAllBytes())) Files.delete(old);
                }
                copyResource("/minecraft_py/samples/" + s + ".py", file(EXAMPLES_DIR + s), true); // read-only references: always refresh to the current syntax
            }
        } catch (IOException e) {
            MinecraftPyMod.LOG.error("Could not set up script folder", e);
        }
    }

    private static void copyResource(String res, Path target, boolean overwrite) throws IOException {
        if (!overwrite && Files.exists(target)) return;
        try (InputStream in = ScriptStore.class.getResourceAsStream(res)) {
            if (in == null) throw new IOException("missing resource " + res);
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static List<String> list() {
        List<String> names = new ArrayList<>();
        for (String prefix : new String[]{"", WORKER_DIR, EXAMPLES_DIR}) {
            try (Stream<Path> s = Files.list(dir().resolve(prefix))) {
                s.map(p -> p.getFileName().toString())
                        .filter(n -> n.endsWith(".py"))
                        .map(n -> prefix + n.substring(0, n.length() - 3))
                        .filter(ScriptStore::validName)
                        .sorted()
                        .forEach(names::add);
            } catch (IOException ignored) {
            }
        }
        return names;
    }

    /** Source of a reference script for "import name": a plain script, or one from the examples folder. Never a worker script. */
    public static String importSource(String name) {
        for (String n : new String[]{name, EXAMPLES_DIR + name}) {
            if (validName(n) && !isWorkerScript(n) && exists(n)) return read(n);
        }
        return null;
    }

    public static boolean exists(String name) {
        return validName(name) && Files.exists(file(name));
    }

    public static String read(String name) {
        if (exists(name)) {
            try {
                return Files.readString(file(name), StandardCharsets.UTF_8);
            } catch (IOException ignored) {
            }
        }
        return "# New script. Press Ctrl+Enter to run it. Press F1 to see everything a worker can do.\nx, y, z = pos()\nsay(\"Hello from \" + str((x, y, z)))\n";
    }

    public static void delete(String name) throws IOException {
        if (validName(name) && !isWorkerScript(name) && !name.startsWith(EXAMPLES_DIR)) Files.deleteIfExists(file(name));
    }

    /** Removes a worker's own script (called when the worker itself is removed). */
    public static void deleteWorkerScript(String workerName) throws IOException {
        String n = WORKER_DIR + workerName.toLowerCase();
        if (validName(n)) Files.deleteIfExists(file(n));
    }

    /** Moves a script file (both names must be valid; the caller checks the target is free). */
    public static void rename(String from, String to) throws IOException {
        if (!validName(from) || !validName(to)) throw new IOException("invalid script name");
        Files.createDirectories(file(to).getParent());
        Files.move(file(from), file(to));
    }

    public static void write(String name, String source) throws IOException {
        Files.createDirectories(file(name).getParent());
        Files.writeString(file(name), source, StandardCharsets.UTF_8);
    }
}
