package oaks;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarInputStream;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Keeps the scenes' code replaceable while the server runs: /cutscene reload takes update.jar from the plugin's
 * folder, a build of this same plugin, if its version is newer than the installed one. Only this class and Act
 * need a restart to change. Other plugins start scenes here, with play().
 */
public final class Cinematics extends JavaPlugin {
    private Act act;
    /** Which update.jar the code in use was looked up in: 0 = there was none. */
    private long from;
    /** Why the last update.jar is not in use; null = nothing to say. */
    private String refused;

    @Override public void onEnable() {
        if (!"25566".equals(System.getenv("FO_PUERTO_JAVA")) || getServer().getPort() != 25566) {
            getLogger().warning("Testing server only. Cutscenes disabled.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        // Worlds made by other plugins load after this one.
        getServer().getScheduler().runTask(this, this::start);
    }

    @Override public void onDisable() {
        if (act != null) act.close();
        act = null;
    }

    private void start() {
        refused = null;
        Act next = null;
        File update = new File(getDataFolder(), "update.jar");
        long stamp = update.exists() ? update.lastModified() * 31 + update.length() : 0;
        if (act != null && stamp == from) {
            act.load();
            return;
        }
        if (update.exists()) {
            try {
                Update code = new Update(update);
                if (newer(code.version(), getPluginMeta().getVersion())) {
                    next = (Act) code.loadClass("oaks.Show").getConstructor(JavaPlugin.class).newInstance(this);
                    getLogger().info("Scene code " + code.version() + " from update.jar.");
                }
            } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError e) {
                refused = "update.jar does not load; the code in use stays. The log says why.";
                getLogger().log(java.util.logging.Level.WARNING, refused, e);
                if (act != null) {
                    // Their scenes are read again all the same.
                    act.load();
                    return;
                }
            }
        }
        if (next == null) next = new Show(this);
        // Whatever can fail comes first: until the new code has read its scenes, the old one goes on.
        try {
            next.load();
        } catch (RuntimeException | LinkageError e) {
            if (act == null && next instanceof Show) throw e;
            refused = "The new code does not start; the code in use stays. The log says why.";
            getLogger().log(java.util.logging.Level.WARNING, refused, e);
            if (act != null) {
                act.load();
                return;
            }
            // While the server starts there is none in use: the one this plugin came with.
            next = new Show(this);
            next.load();
        }
        if (act != null) try {
            act.close();
        } catch (RuntimeException | LinkageError e) {
            getLogger().log(java.util.logging.Level.WARNING, "The old code did not end cleanly.", e);
        }
        from = stamp;
        act = next;
        act.open();
    }

    /** For other plugins: shows a scene to a player. False if there is none of that name, it is not ready, they are in one, or have seen a scene that is shown only once. */
    public boolean play(Player p, String scene) {
        return play(p, scene, null);
    }

    /** The same, and then "after", on the main thread, once they have control again; also if they skipped it. Not if they left. */
    public boolean play(Player p, String scene, Runnable after) {
        return act != null && act.play(p, scene, after);
    }

    public boolean playing(Player p) {
        return act != null && act.playing(p);
    }

    static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int d = Integer.compare(i < x.length ? Integer.parseInt(x[i]) : 0, i < y.length ? Integer.parseInt(y[i]) : 0);
            if (d != 0) return d > 0;
        }
        return false;
    }

    @Override public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (act == null) {
            sender.sendMessage("Cutscenes are still loading.");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload") && sender.hasPermission("friendlyoaks.cutscene.admin")) {
            start();
            if (refused != null) sender.sendMessage(refused);
        }
        return act.command(sender, args);
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        return act == null ? List.of() : act.complete(sender, args);
    }

    /** The classes and files of update.jar, read at once so that the file can be replaced at any time. */
    private static final class Update extends ClassLoader {
        private final Map<String, byte[]> files = new HashMap<>();

        Update(File jar) throws IOException {
            super(Cinematics.class.getClassLoader());
            try (var in = new JarInputStream(new FileInputStream(jar))) {
                for (var e = in.getNextJarEntry(); e != null; e = in.getNextJarEntry()) {
                    if (!e.isDirectory()) files.put(e.getName(), in.readAllBytes());
                }
            }
            if (!files.containsKey("plugin.yml")) throw new IOException("no plugin.yml in " + jar.getName());
        }

        String version() {
            return YamlConfiguration.loadConfiguration(new InputStreamReader(new ByteArrayInputStream(files.get("plugin.yml")), StandardCharsets.UTF_8))
                .getString("version", "0");
        }

        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            byte[] code = files.get(name.replace('.', '/') + ".class");
            // Cinematics and Act are what both sides share.
            if (code == null || name.equals("oaks.Act") || name.startsWith("oaks.Cinematics")) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> c = findLoadedClass(name);
                return c != null ? c : defineClass(name, code, 0, code.length);
            }
        }

        @Override public java.net.URL getResource(String name) {
            return files.containsKey(name) ? null : super.getResource(name);
        }

        @Override public InputStream getResourceAsStream(String name) {
            byte[] file = files.get(name);
            return file != null ? new ByteArrayInputStream(file) : super.getResourceAsStream(name);
        }
    }
}
