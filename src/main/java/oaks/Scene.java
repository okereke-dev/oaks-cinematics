package oaks;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** One cutscene: a folder in scenes/ with scene.yml (times, texts, sounds) and points.yml (places marked in game). */
final class Scene {
    private static final List<String> FIELDS = List.of("x", "y", "z", "yaw", "pitch");

    final String id;
    final File folder;
    /** With everything it takes from the scene it "extends", which is why changes there reach this one. */
    final YamlConfiguration set, points;
    /** Only what its own points.yml says. */
    final YamlConfiguration own;
    final Scene parent;

    Scene(String id, File folder, YamlConfiguration set, YamlConfiguration own, Scene parent) {
        this.id = id;
        this.folder = folder;
        this.own = own;
        this.parent = parent;
        this.set = parent == null ? set : over(parent.set, set);
        this.points = parent == null ? own : over(parent.points, own);
    }

    /** One on top of the other. Bukkit's own defaults are not used: getDouble(key, number) never looks at them. */
    static YamlConfiguration over(YamlConfiguration below, YamlConfiguration above) {
        YamlConfiguration all = new YamlConfiguration();
        for (YamlConfiguration from : List.of(below, above)) {
            for (String key : from.getKeys(true)) if (!(from.get(key) instanceof ConfigurationSection)) all.set(key, from.get(key));
        }
        return all;
    }

    boolean walk() {
        return set.getString("kind", "shots").equals("walk");
    }

    /** Where a named point is written: with the scene that has it, so that both versions of a scene move together. */
    Scene owner(String key) {
        return parent != null && !own.contains(key) && parent.points.contains(key) ? parent.owner(key) : this;
    }

    private static World world(String name) {
        World w = Bukkit.getWorld(name);
        NamespacedKey id = w == null && name.contains(":") ? NamespacedKey.fromString(name) : null;
        return id != null ? Bukkit.getWorld(id) : w;
    }

    /** A fresh copy each time; null if it is not marked or its world is not loaded. */
    Location point(String key) {
        World w = points.contains(key) ? world(points.getString(key + ".world", "")) : null;
        return w == null ? null : new Location(w, points.getDouble(key + ".x"), points.getDouble(key + ".y"), points.getDouble(key + ".z"),
            (float) points.getDouble(key + ".yaw"), (float) points.getDouble(key + ".pitch"));
    }

    void mark(String key, Location l) {
        own.set(key + ".world", l.getWorld().getName());
        double[] at = {l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()};
        for (int i = 0; i < at.length; i++) own.set(key + "." + FIELDS.get(i), at[i]);
    }

    /** "world x y z yaw pitch", for the list of camera points. */
    static String line(Location l) {
        return String.format(Locale.ROOT, "%s %.3f %.3f %.3f %.2f %.2f", l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
    }

    /** Eyes of the camera at each marked point, in order. */
    List<Location> cameras() {
        List<Location> out = new ArrayList<>();
        for (String raw : points.getStringList("cameras")) {
            String[] f = raw.trim().split("\\s+");
            World w = f.length == 6 ? world(f[0]) : null;
            if (w == null) continue;
            try {
                out.add(new Location(w, Double.parseDouble(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]), Float.parseFloat(f[4]), Float.parseFloat(f[5])));
            } catch (NumberFormatException ignored) {
                // Reported by check(): fewer places than lines.
            }
        }
        return out;
    }

    /** Keeps the version before in points.yml.bak. */
    void save() throws IOException {
        File file = new File(folder, "points.yml");
        java.nio.file.Files.createDirectories(folder.toPath());
        if (file.exists()) java.nio.file.Files.copy(file.toPath(), new File(folder, "points.yml.bak").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        own.save(file);
    }

    /** Everything that would spoil the scene, in words; empty = ready. */
    List<String> check() {
        List<String> wrong = new ArrayList<>();
        String kind = set.getString("kind", "shots");
        if (!List.of("walk", "shots").contains(kind)) wrong.add("\"kind\" must be walk or shots");
        for (String key : List.of("start", "lookout", "frame", "end", "player")) {
            if (points.contains(key) && point(key) == null) wrong.add("the world of \"" + key + "\" is not loaded: " + points.getString(key + ".world"));
        }
        double ends = 0;
        if (walk()) {
            Location a = point("start"), b = point("lookout");
            if (a == null || b == null) wrong.add("mark \"start\" and \"lookout\"");
            else if (a.getWorld() != b.getWorld() || !Route.ready(a.distanceSquared(b))) wrong.add("\"start\" and \"lookout\" must be in the same world, " + Route.MIN + " to " + Route.MAX + " blocks apart");
            double from = set.getDouble("walk.from", 1.5), until = set.getDouble("walk.until", 10.5), rise = set.getDouble("song.rise", 16);
            ends = set.getDouble("lookout.close", 26);
            if (!(from < until && until < rise && rise < ends)) wrong.add("the times must go up: walk.from, walk.until, song.rise, lookout.close");
        } else {
            if (cameras().size() < points.getStringList("cameras").size()) wrong.add("some camera points have no loaded world or are not \"world x y z yaw pitch\"");
            List<Shots.Shot> shots = new ArrayList<>();
            wrong.addAll(Shots.read(this, shots));
            if (!shots.isEmpty()) ends = shots.getLast().until();
            Shots.check(this, ends, wrong);
        }
        String song = set.getString("song.sound", "");
        if (!song.isEmpty()) Sounds.check(song, "song", wrong);
        return wrong;
    }
}
