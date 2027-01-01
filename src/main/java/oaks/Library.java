package oaks;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** The scenes on disk. A file that does not read never replaces the one in use. */
final class Library {
    /** In the jar: written out on the first start, and what their files do not say comes from there. */
    private static final List<String> BUILTIN = List.of("arrival", "arrival-dawn");
    static final String ID = "[a-z0-9][a-z0-9-]{0,31}";

    private final JavaPlugin plugin;
    private final File folder;
    private final Map<String, Scene> scenes = new TreeMap<>();
    /** What failed to read the last time, in words. */
    final List<String> trouble = new ArrayList<>();
    private YamlConfiguration settings = new YamlConfiguration();

    Library(JavaPlugin plugin) {
        this.plugin = plugin;
        folder = new File(plugin.getDataFolder(), "scenes");
    }

    Scene get(String id) {
        return id == null ? null : scenes.get(id);
    }

    List<String> ids() {
        return List.copyOf(scenes.keySet());
    }

    /** Id of the scene new players see; "" = none. */
    String first() {
        return settings.getString("first-join", "");
    }

    void first(String id) throws IOException {
        settings.set("first-join", id);
        settings.save(new File(plugin.getDataFolder(), "config.yml"));
    }

    void load() {
        trouble.clear();
        adopt();
        for (String id : BUILTIN) for (String name : List.of("scene.yml", "points.yml")) write("scenes/" + id + "/" + name);
        write("config.yml");
        YamlConfiguration main = read(new File(plugin.getDataFolder(), "config.yml"));
        if (main != null) settings = main;
        Map<String, Scene> next = new HashMap<>();
        File[] all = folder.listFiles(File::isDirectory);
        Set<String> names = new HashSet<>();
        if (all != null) for (File f : all) {
            if (f.getName().matches(ID)) names.add(f.getName());
            else trouble.add("scenes/" + f.getName() + ": use only a-z, 0-9 and - in the name");
        }
        for (String id : names) scene(id, next, names, new HashSet<>());
        scenes.clear();
        scenes.putAll(next);
        Sounds.read(new File(plugin.getDataFolder().getParentFile(), "FriendlyOaksCore/pack/friendlyoaks.zip"));
        for (String line : trouble) plugin.getLogger().warning(line);
    }

    private Scene scene(String id, Map<String, Scene> next, Set<String> names, Set<String> above) {
        if (next.containsKey(id)) return next.get(id);
        File at = new File(folder, id);
        YamlConfiguration set = read(new File(at, "scene.yml")), points = new File(at, "points.yml").exists() ? read(new File(at, "points.yml")) : new YamlConfiguration();
        Scene made;
        if (set == null || points == null) {
            made = scenes.get(id);
            trouble.add(id + ": " + (made == null ? "not available until its files are right" : "the version in use stays"));
            if (made == null) return null;
        } else {
            if (BUILTIN.contains(id)) set = Scene.over(builtin("scenes/" + id + "/scene.yml"), set);
            String base = set.getString("extends", "");
            above.add(id);
            Scene parent = base.isEmpty() || above.contains(base) || !names.contains(base) ? null : scene(base, next, names, above);
            if (parent == null && !base.isEmpty()) trouble.add(id + ": there is nothing to extend named " + base);
            made = new Scene(id, at, set, points, parent);
        }
        next.put(id, made);
        return made;
    }

    private YamlConfiguration read(File file) {
        YamlConfiguration yml = new YamlConfiguration();
        try {
            yml.load(file);
            return yml;
        } catch (IOException | InvalidConfigurationException e) {
            String why = e.getMessage() == null ? e.toString() : e.getMessage().lines().limit(3).reduce("", (a, b) -> a + " " + b.trim()).trim();
            trouble.add(plugin.getDataFolder().toPath().relativize(file.toPath()) + " does not read: " + why);
            return null;
        }
    }

    YamlConfiguration builtin(String name) {
        try (var in = new InputStreamReader(getClass().getResourceAsStream("/" + name), StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(in);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private void write(String name) {
        File f = new File(plugin.getDataFolder(), name);
        if (f.exists()) return;
        try (InputStream in = getClass().getResourceAsStream("/" + name)) {
            if (in == null) return;
            Files.createDirectories(f.getParentFile().toPath());
            Files.copy(in, f.toPath());
        } catch (IOException e) {
            trouble.add("could not write " + name + ": " + e.getMessage());
        }
    }

    /** A new scene of shots, or a copy of another one. Null if it cannot be written. */
    Scene make(String id, Scene from) {
        File at = new File(folder, id);
        try {
            Files.createDirectories(at.toPath());
            if (from == null) try (InputStream in = getClass().getResourceAsStream("/new-scene.yml")) {
                Files.copy(in, new File(at, "scene.yml").toPath());
            } else {
                for (String name : List.of("scene.yml", "points.yml")) {
                    File f = new File(from.folder, name);
                    if (f.exists()) Files.copy(f.toPath(), new File(at, name).toPath());
                }
                // What the file of a built-in scene leaves out comes from the jar, which knows nothing of the copy.
                if (BUILTIN.contains(from.id)) {
                    File f = new File(at, "scene.yml");
                    YamlConfiguration below = builtin("scenes/" + from.id + "/scene.yml"), set = YamlConfiguration.loadConfiguration(f);
                    if (!set.getKeys(true).containsAll(below.getKeys(true))) Scene.over(below, set).save(f);
                }
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write the scene " + id + ": " + e);
            return null;
        }
        load();
        return get(id);
    }

    boolean exists(String id) {
        return new File(folder, id).exists();
    }

    /** Once, from OaksArrival, which held only the arrival: its scene with every change made on the server. That folder stays. */
    private void adopt() {
        File old = new File(plugin.getDataFolder().getParentFile(), "OaksArrival");
        if (folder.exists() || !new File(old, "route.yml").exists()) return;
        YamlConfiguration route = read(new File(old, "route.yml"));
        if (route == null) return;
        try {
            YamlConfiguration points = new YamlConfiguration();
            Map<String, String> names = Map.of("a", "start", "b", "lookout", "camera", "frame", "end", "end");
            for (var name : names.entrySet()) for (String field : List.of("world", "x", "y", "z", "yaw", "pitch")) {
                if (route.contains(name.getKey() + "." + field)) points.set(name.getValue() + "." + field, route.get(name.getKey() + "." + field));
            }
            points.set("steps", route.getStringList("path"));
            File at = new File(folder, "arrival"), dawn = new File(folder, "arrival-dawn");
            Files.createDirectories(at.toPath());
            Files.createDirectories(dawn.toPath());
            points.save(new File(at, "points.yml"));
            copy(new File(old, "scene.yml"), new File(at, "scene.yml"), "kind: walk\n\n");
            copy(new File(old, "scene-2.yml"), new File(dawn, "scene.yml"), "extends: arrival\n\n");
            write("config.yml");
            YamlConfiguration main = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "config.yml"));
            main.set("first-join", route.getBoolean("newcomers", false) ? route.getInt("version", 1) == 2 ? "arrival-dawn" : "arrival" : "");
            main.save(new File(plugin.getDataFolder(), "config.yml"));
            plugin.getLogger().info("Took the arrival over from OaksArrival.");
        } catch (IOException e) {
            trouble.add("could not take the arrival over from OaksArrival: " + e.getMessage());
        }
    }

    private static void copy(File from, File to, String head) throws IOException {
        if (from.exists()) Files.writeString(to.toPath(), head + Files.readString(from.toPath()));
    }
}
