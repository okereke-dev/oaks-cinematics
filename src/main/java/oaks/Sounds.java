package oaks;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipFile;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;

/** Whether a sound exists, in the game or in the server's own pack. */
final class Sounds {
    /** Names in the pack Core serves; null = it could not be read, so nothing is said about its sounds. */
    private static volatile Set<String> ours;

    private Sounds() {}

    static void read(File pack) {
        try (var zip = new ZipFile(pack)) {
            var entry = zip.getEntry("assets/friendlyoaks/sounds.json");
            if (entry == null) throw new IOException("no sounds.json");
            try (var in = new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8)) {
                Set<String> names = new HashSet<>();
                for (var sound : new com.google.gson.Gson().fromJson(in, com.google.gson.JsonObject.class).entrySet()) names.add("friendlyoaks:" + sound.getKey());
                ours = names;
            }
        } catch (IOException | RuntimeException e) {
            ours = null;
        }
    }

    static void check(String name, String where, List<String> wrong) {
        NamespacedKey key = NamespacedKey.fromString(name);
        Set<String> pack = ours;
        boolean there = key != null && (key.getNamespace().equals("minecraft") ? Registry.SOUND_EVENT.get(key) != null
            : !key.getNamespace().equals("friendlyoaks") || pack == null || pack.contains(key.asString()));
        if (!there) wrong.add(where + ": there is no sound " + name);
    }
}
