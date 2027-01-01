package oaks;

import com.destroystokyo.paper.event.player.PlayerStopSpectatingEntityEvent;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import io.papermc.paper.event.player.AsyncPlayerSpawnLocationEvent;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
/**
 * Shows scenes: black, the line, the picture, the last black and the place where the player stands then, and what is kept
 * away meanwhile. What the camera does is up to the scene's Take. Cinematics loads this class, also from a newer jar
 * while the server runs.
 */
public final class Show implements Act {
    static final String PERM = "friendlyoaks.cutscene.admin";

    /** Chunks around the last place that must be there before the black goes. */
    private static final int NEAR = 5;
    private static final org.bukkit.block.data.BlockData BARRIER = Material.BARRIER.createBlockData();
    private static final List<SoundCategory> QUIET = List.of(SoundCategory.NEUTRAL, SoundCategory.HOSTILE, SoundCategory.PLAYERS);

    final Map<UUID, Session> sessions = new HashMap<>();
    /** Whose next login starts with a scene. */
    final Map<UUID, String> armed = new ConcurrentHashMap<>();
    private final Map<UUID, String> sent = new ConcurrentHashMap<>();
    /** Of those who are joining, from before any plugin writes to them until their scene begins. */
    private final Map<UUID, Veil> veils = new HashMap<>();
    private final NamespacedKey stageKey, modeKey, freezeKey, sceneKey, safeKey, seenKey;
    final JavaPlugin plugin;
    final Library library;
    private final Commands commands;
    /** Where scenes can start at a login, by id. Read while players connect, outside the main thread. */
    private volatile Doors doors = new Doors(Map.of(), "");
    /** What plays for whom: by the time it must stop, the scene may have another song. */
    private final Map<UUID, String> songs = new HashMap<>();
    /** Whom another plugin kept from the end of their scene: tried again until it works, they leave, or it is given up. */
    private final Map<UUID, Return> returns = new HashMap<>();
    /** Whose place to return to is in a world that is not loaded. */
    private final java.util.Set<UUID> unplaced = new java.util.HashSet<>();
    /** The stage noted for those the next code takes over in the middle of that. */
    private static final String RETURN = "RETURN";
    private boolean loaded;

    /** Null session = begun by the code before this one, which has told whoever waited for it. */
    private record Return(Session of, Location to, BukkitTask task) {}

    /** One value, so that a login never sees half of a change. */
    private record Doors(Map<String, Location> at, String first) {}

    private BukkitTask loop;
    private boolean hudFailed;

    public Show(JavaPlugin plugin) {
        this.plugin = plugin;
        stageKey = new NamespacedKey(plugin, "stage");
        modeKey = new NamespacedKey(plugin, "mode");
        freezeKey = new NamespacedKey(plugin, "freeze");
        sceneKey = new NamespacedKey(plugin, "scene");
        safeKey = new NamespacedKey(plugin, "back");
        seenKey = new NamespacedKey(plugin, "seen");
        library = new Library(plugin);
        commands = new Commands(this);
    }

    @Override public void open() {
        // A Cinematics from before 1.0.2 does not do it.
        if (!loaded) load();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            var data = p.getPersistentDataContainer();
            if (!RETURN.equals(data.get(stageKey, PersistentDataType.STRING))) continue;
            data.set(stageKey, PersistentDataType.STRING, Session.Stage.HOME.name());
            Location to = place(data.get(safeKey, PersistentDataType.STRING));
            if (to != null) again(p, null, to, 10);
        }
    }

    @Override public void close() {
        for (UUID id : List.copyOf(sessions.keySet())) {
            Player p = plugin.getServer().getPlayer(id);
            if (p == null) continue;
            if (plugin.isEnabled()) end(p);
            // The server stops, and their quit comes after this: noted, so that the next login goes on from here.
            else interrupt(p);
        }
        // Nothing of this code may move them from here on: the next one goes on with it.
        returns.forEach((id, r) -> {
            r.task.cancel();
            Player p = plugin.getServer().getPlayer(id);
            if (p != null && plugin.isEnabled()) p.getPersistentDataContainer().set(stageKey, PersistentDataType.STRING, RETURN);
            if (r.of != null) over(r.of);
        });
        returns.clear();
        if (loop != null) loop.cancel();
        HandlerList.unregisterAll(this);
    }

    @Override public void load() {
        library.load();
        doors();
        loaded = true;
    }

    /** Scenes that can begin at a login, with the place. */
    void doors() {
        Map<String, Location> next = new HashMap<>();
        for (String id : library.ids()) {
            Scene scene = library.get(id);
            if (scene.walk() && scene.check().isEmpty()) next.put(id, scene.point("start"));
        }
        String first = library.first();
        doors = new Doors(Map.copyOf(next), first);
        if (!first.isEmpty() && !next.containsKey(first)) plugin.getLogger().warning("New players see no scene: " + first + " is not ready. /cutscene check " + first);
    }

    @EventHandler public void world(org.bukkit.event.world.WorldLoadEvent e) {
        doors();
    }

    @Override public boolean command(CommandSender sender, String[] args) {
        return commands.run(sender, args);
    }

    @Override public List<String> complete(CommandSender sender, String[] args) {
        return commands.complete(sender, args);
    }

    private static int ticks(Session s, String key, double def) {
        return Math.max(1, (int) Math.round(s.scene.getDouble(key, def) * 20));
    }

    /** Ticks a stage may last at most. */
    private static int limit(Session s) {
        return switch (s.stage) {
            case WAIT -> ticks(s, "wake.pack-wait-seconds", 90) + 600;
            case WAKE -> ticks(s, "wake.dark-seconds", 4) + 200;
            case RIDE -> (int) ((s.take.close() + s.take.back() + s.fade()) * 20) + 600;
            case HOME -> ticks(s, "end.wait-seconds", 10) + ticks(s, "end.black-seconds", 4) + ticks(s, "end.open-seconds", 2) + 400;
            case DUSK -> 12000;
        };
    }

    // ---- Starting ------------------------------------------------------------------------------

    @Override public boolean playing(Player p) {
        return of(p) != null;
    }

    @Override public boolean play(Player p, String id, Runnable after) {
        Scene scene = library.get(id);
        if (scene == null || scene.set.getBoolean("once", false) && seen(p, id) || !scene.check().isEmpty()) return false;
        return start(p, scene, 0, after) == null;
    }

    /** Null if it starts; otherwise why not. */
    String start(Player p, Scene scene, double from, Runnable after) {
        if (of(p) != null) {
            // The sun still on its way from the scene before: that one is over.
            if (of(p).stage != Session.Stage.DUSK) return "a scene is running for " + p.getName();
            end(p);
        }
        if (p.isDead() || !p.isOnline()) return p.getName() + " is not alive";
        // First back from the scene before, or this one would take the wrong place for theirs.
        Return due = returns.get(p.getUniqueId());
        if (due != null) {
            if (!p.teleport(due.to)) return "another plugin still keeps " + p.getName() + " from the end of the scene before";
            settled(p, due.of);
        }
        Location end = scene.point("end"), was = p.getLocation();
        Session s;
        if (scene.walk()) {
            Location at = scene.point("start");
            p.leaveVehicle();
            if (!standing(at) || !p.teleport(at)) return "\"start\" is not on clear, solid ground, or another plugin keeps them from it";
            s = begin(p, scene, end, end != null ? end : scene.point("lookout"));
        } else {
            // Back where they were, unless the scene has a place of its own to end.
            s = begin(p, scene, end != null ? end : was, end != null ? end : was);
        }
        s.from = from;
        s.after = after;
        return null;
    }

    boolean seen(Player p, String id) {
        return List.of(p.getPersistentDataContainer().getOrDefault(seenKey, PersistentDataType.STRING, "").split(" ")).contains(id);
    }

    private void saw(Player p, Session s) {
        if (s.from > 0 || seen(p, s.source.id)) return;
        var data = p.getPersistentDataContainer();
        data.set(seenKey, PersistentDataType.STRING, (data.getOrDefault(seenKey, PersistentDataType.STRING, "") + " " + s.source.id).trim());
    }

    void forget(Player p) {
        p.getPersistentDataContainer().remove(seenKey);
    }

    private void over(Session s) {
        Runnable after = s.after;
        s.after = null;
        if (after == null || !plugin.isEnabled()) return;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            try {
                after.run();
            } catch (RuntimeException e) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "What was to follow " + s.source.id + " failed", e);
            }
        });
    }

    /** Room for a player and something to stand on; paths, slabs and carpets count. */
    static boolean standing(Location l) {
        World w = l.getWorld();
        if (!w.getWorldBorder().isInside(l) || l.getBlock().isLiquid()) return false;
        var box = org.bukkit.util.BoundingBox.of(l.clone().add(-0.29, 0.01, -0.29), l.clone().add(0.29, 1.79, 0.29));
        return !w.hasCollisionsIn(box) && w.hasCollisionsIn(box.clone().shift(0, -0.3, 0));
    }

    // ---- Joining -------------------------------------------------------------------------------

    /** After Core (HIGH): they appear at the scene's start directly, without seeing the spawn first. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void spawn(AsyncPlayerSpawnLocationEvent e) {
        UUID id = e.getConnection().getProfile().getId();
        if (id == null) return;
        sent.remove(id);
        Doors now = doors;
        String scene = armed.getOrDefault(id, e.isNewPlayer() ? now.first : "");
        Location start = now.at.get(scene);
        if (start == null) return;
        e.setSpawnLocation(start.clone());
        sent.put(id, scene);
    }

    /** Before the plugins that greet them: nothing of it is seen until the scene ends. */
    @EventHandler(priority = EventPriority.LOWEST) public void arrive(PlayerJoinEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        Scene scene = library.get(sent.get(id));
        if (scene != null && scene.set.getBoolean("hide-chat", true)) veils.put(id, new Veil(e.getPlayer()));
    }

    /** Whoever joined without a scene after all gets their messages. */
    @EventHandler(priority = EventPriority.MONITOR) public void arrived(PlayerJoinEvent e) {
        Veil veil = veils.remove(e.getPlayer().getUniqueId());
        if (veil != null) veil.lift();
    }

    @EventHandler public void pack(org.bukkit.event.player.PlayerResourcePackStatusEvent e) {
        Session s = of(e.getPlayer());
        if (s == null) return;
        switch (e.getStatus()) {
            case DECLINED, FAILED_DOWNLOAD, FAILED_RELOAD, INVALID_URL, DISCARDED -> s.plain = true;
            case SUCCESSFULLY_LOADED -> s.plain = false;
            default -> { }
        }
    }

    @EventHandler public void join(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        String wanted = sent.remove(id);
        armed.remove(id);
        sessions.remove(id);
        older(p);
        var data = p.getPersistentDataContainer();
        // Left halfway, or the server stopped: give back what was theirs.
        String stage = data.get(stageKey, PersistentDataType.STRING), scene = data.get(sceneKey, PersistentDataType.STRING), back = data.get(safeKey, PersistentDataType.STRING);
        restore(p);
        if (wanted != null || p.isDead()) {
            unmark(p);
            if (wanted != null) opening(p, library.get(wanted));
            return;
        }
        if (stage == null) return;
        Scene same = library.get(scene);
        // Before the picture of an arrival began, it starts over. Past that there is nothing left to show.
        if (same != null && same.walk() && !stage.equals("RIDE") && !stage.equals("HOME") && !stage.equals(RETURN) && doors.at.containsKey(scene) && p.teleport(same.point("start"))) {
            unmark(p);
            opening(p, same);
            return;
        }
        // Without its world the place stays noted for another login.
        Location to = place(back);
        if (to == null) {
            unplaced.add(id);
            return;
        }
        if (p.teleport(to)) unmark(p);
        else again(p, null, to, 10);
    }

    private void opening(Player p, Scene scene) {
        if (scene == null || !scene.check().isEmpty()) return;
        Location end = scene.point("end");
        begin(p, scene, end, end != null ? end : scene.point("lookout"));
    }

    /** From OaksArrival, whose players may have left in the middle of it. */
    private void older(Player p) {
        var data = p.getPersistentDataContainer();
        for (String name : List.of("stage", "mode")) {
            NamespacedKey old = new NamespacedKey("oaksarrival", name);
            String value = data.get(old, PersistentDataType.STRING);
            if (value == null) continue;
            data.remove(old);
            data.set(name.equals("stage") ? stageKey : modeKey, PersistentDataType.STRING, value);
            Scene arrival = library.get("arrival");
            if (arrival == null) continue;
            data.set(sceneKey, PersistentDataType.STRING, "arrival");
            Location to = arrival.point("end") != null ? arrival.point("end") : arrival.point("lookout");
            if (to != null) data.set(safeKey, PersistentDataType.STRING, Scene.line(to));
        }
    }

    private static Location place(String line) {
        if (line == null) return null;
        String[] f = line.split(" ");
        World w = f.length == 6 ? Bukkit.getWorld(f[0]) : null;
        return w == null ? null : new Location(w, Double.parseDouble(f[1]), Double.parseDouble(f[2]), Double.parseDouble(f[3]), Float.parseFloat(f[4]), Float.parseFloat(f[5]));
    }

    @EventHandler public void quit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        songs.remove(p.getUniqueId());
        if (of(p) != null) interrupt(p);
        unplaced.remove(p.getUniqueId());
        // What is noted with them stays, for the next login.
        Return due = returns.remove(p.getUniqueId());
        if (due != null) due.task.cancel();
    }

    /** They leave in the middle of it. */
    private void interrupt(Player p) {
        Session s = of(p);
        Session.Stage stage = s.stage;
        // Whatever was to follow needs them here.
        s.after = null;
        end(p);
        if (stage != Session.Stage.DUSK) mark(p, s);
    }

    /** Survival back after a crash in the middle of the lookout shot. */
    private void restore(Player p) {
        String mode = p.getPersistentDataContainer().get(modeKey, PersistentDataType.STRING);
        if (mode == null) return;
        GameMode was = GameMode.valueOf(mode);
        // The server refuses this to anyone who is not a spectator.
        if (p.getGameMode() == GameMode.SPECTATOR) p.setSpectatorTarget(null);
        if (p.getGameMode() != was) p.setGameMode(was);
        if (p.getGameMode() == was) p.getPersistentDataContainer().remove(modeKey);
        else plugin.getLogger().warning("Another plugin keeps " + p.getName() + " in " + p.getGameMode() + "; the next login tries again to give back " + was);
    }

    // ---- The scene -----------------------------------------------------------------------------

    /** Black at once; the rest follows by the tick. The scene has been checked. */
    private Session begin(Player p, Scene scene, Location home, Location safe) {
        Session s = new Session(scene, home, safe);
        s.take = scene.walk() ? new Walk(this, p, s) : new Shots(this, p, s);
        sessions.put(p.getUniqueId(), s);
        unplaced.remove(p.getUniqueId());
        // Before the rest: should that fail, the next tick ends the scene and cleans up.
        if (loop == null) loop = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1, 1);
        s.veil = veils.remove(p.getUniqueId());
        if (s.veil == null && s.scene.getBoolean("hide-chat", true)) s.veil = new Veil(p);
        // Bars on screen already: gone at once, and back as they are by then when the veil lets them through.
        if (s.veil != null && s.scene.getBoolean("hide-hud", true)) {
            // A copy: hiding one changes the list itself.
            List<BossBar> bars = new ArrayList<>();
            p.activeBossBars().forEach(bars::add);
            for (BossBar bar : bars) {
                p.hideBossBar(bar);
                p.showBossBar(bar);
            }
        } else if (s.veil != null) s.veil.hud();
        mark(p, s);
        // The song of an earlier run plays on after its scene: it must not be under this one.
        quiet(p);
        Screen.dark(p, s);
        freeze(p, true);
        daylight(p, s);
        empty(p, s);
        s.camera = camera(p, s.take.first());
        s.take.dress();
        return s;
    }

    private ItemDisplay camera(Player p, Location at) {
        ItemDisplay camera = at.getWorld().spawn(at, ItemDisplay.class, c -> {
            c.setPersistent(false);
            c.setVisibleByDefault(false);
            c.setTeleportDuration(Route.GLIDE);
        });
        precise(camera);
        p.showEntity(plugin, camera);
        return camera;
    }

    /** Sends turns in full: otherwise the game rounds them to steps of 1.4 degrees, which looks like stutter. */
    void precise(Entity camera) {
        try {
            Object handle = camera.getClass().getMethod("getHandle").invoke(camera);
            handle.getClass().getMethod("setRequiresPrecisePosition", boolean.class).invoke(handle, true);
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("The camera turns in coarse steps: " + e);
        }
    }

    /** Songs of every scene, with their category: without one, only sounds of the master category stop. */
    void quiet(Player p) {
        String playing = songs.remove(p.getUniqueId());
        if (playing != null) p.stopSound(playing, SoundCategory.RECORDS);
        for (String id : library.ids()) {
            String song = library.get(id).set.getString("song.sound", "");
            if (!song.isEmpty()) p.stopSound(song, SoundCategory.RECORDS);
        }
    }

    /** Kept with the player, so that they get everything back even after a crash. */
    private void mark(Player p, Session s) {
        var data = p.getPersistentDataContainer();
        data.set(stageKey, PersistentDataType.STRING, s.stage.name());
        data.set(sceneKey, PersistentDataType.STRING, s.source.id);
        data.set(safeKey, PersistentDataType.STRING, Scene.line(s.safe));
    }

    private void unmark(Player p) {
        for (NamespacedKey key : List.of(stageKey, sceneKey, safeKey)) p.getPersistentDataContainer().remove(key);
    }

    /** Marks what belongs to a scene, so that it is not hidden in it. */
    void ours(Entity e) {
        e.getPersistentDataContainer().set(stageKey, PersistentDataType.BYTE, (byte) 1);
    }

    private void tick() {
        for (UUID id : List.copyOf(sessions.keySet())) {
            Player p = plugin.getServer().getPlayer(id);
            Session s = sessions.get(id);
            if (p == null || s == null) {
                sessions.remove(id);
                continue;
            }
            try {
                step(p, s);
            } catch (RuntimeException e) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Scene " + s.source.id + " stopped for " + p.getName(), e);
                end(p);
            }
        }
        if (sessions.isEmpty() && loop != null) {
            loop.cancel();
            loop = null;
        }
    }

    private void step(Player p, Session s) {
        int t = ++s.tick;
        if (s.dark) Screen.dark(p, s);
        if (s.stage != Session.Stage.DUSK) {
            // Escape, the chat or a menu: shut as soon as it opens. Not before, when the question about the pack is open.
            if (s.stage != Session.Stage.WAIT && t % 2 == 0 && s.scene.getBoolean("shut-menus", true)) shut(p);
            hideHud(p, s, t);
            // The game's own music must not start over the song.
            if (t % 20 == 0) p.stopSound(SoundCategory.MUSIC);
            // Nor the voices and steps of those they cannot see.
            if (!s.hidden.isEmpty()) for (var kind : QUIET) p.stopSound(kind);
            // Riders picked up on the way: name tags, for one.
            if (t % 10 == 0) for (Entity e : List.copyOf(s.hidden)) for (Entity rider : e.getPassengers()) hide(p, s, rider);
        }
        // Nobody stays in here, whatever goes wrong.
        if (t > limit(s)) throw new IllegalStateException("the scene took too long in " + s.stage);
        switch (s.stage) {
            case WAIT -> {
                // The pack's prompt and loading screen cover everything; start once they are gone.
                boolean late = t >= ticks(s, "wake.pack-wait-seconds", 90);
                boolean loaded = Veil.loaded(p), there = loaded && sees(p, s);
                // Their world and the land of the walk, but not for ever: a short view distance may never have it all.
                boolean dressed = late || s.plain || p.hasResourcePack() || !plugin.getServer().getPluginManager().isPluginEnabled("FriendlyOaksCore");
                // The hotbar lies over the black, so it goes first.
                if (dressed && s.mode == null && (there || loaded && s.take.jumps())) attach(p, s);
                if (t >= 20 && (there || t >= 300) && dressed) {
                    s.go(Session.Stage.WAKE);
                }
            }
            case WAKE -> {
                int open = ticks(s, "wake.dark-seconds", 4) + 20;
                if (t == 1 && s.mode == null) {
                    attach(p, s);
                }
                if (t == 20 && s.from == 0 && !s.scene.getString("wake.line", "").isEmpty()) {
                    Screen.title(p, s, "", "wake.line", 0.8, s.scene.getDouble("wake.dark-seconds", 4) - 1.8, 0.8);
                }
                if (t == 20 && s.from == 0) sounds(p, s, "wake.sounds");
                if (t >= (s.from > 0 ? 20 : open)) ride(p, s);
            }
            case RIDE -> shot(p, s);
            case HOME -> arrive(p, s, t);
            case DUSK -> {
                // Everything is theirs again; only the sun still moves to the server's hour.
                // And the messages that waited.
                if (t == 20 && s.veil != null) {
                    s.veil.lift();
                    s.veil = null;
                }
                s.clock = s.clock < 0 ? -1 : Route.clock(s.clock, p.getWorld().getTime(), t, s.scene.getDouble("clock-speed", 120) / 20);
                if (s.clock < 0) {
                    if (t > 20) end(p);
                }
                else p.setPlayerTime((long) s.clock, false);
            }
        }
    }

    private static void shut(Player p) {
        if (p.getOpenInventory().getType() != org.bukkit.event.inventory.InventoryType.CRAFTING
            && p.getOpenInventory().getType() != org.bukkit.event.inventory.InventoryType.CREATIVE) p.closeInventory();
        else Veil.shut(p);
    }

    private static boolean sees(Player p, Session s) {
        for (Location l : s.take.near()) {
            if (!s.take.jumps()) {
                if (!p.isChunkSent(Chunk.getChunkKey(l))) return false;
                continue;
            }
            if (p.getWorld() != l.getWorld()) return false;
            boolean[] all = {true};
            around(p, l, (x, z) -> all[0] &= p.isChunkSent(Chunk.getChunkKey(x, z)));
            if (!all[0]) return false;
        }
        return true;
    }

    /**
     * In third person (F5) the game moves the camera back until it meets a block, so they get one around it that only
     * their client has: a barrier, which is not drawn. It goes along with the camera, always where there is air.
     */
    private void shell(Player p, Session s, Location to) {
        if (!s.scene.getBoolean("lock-view", true)) return;
        World w = to.getWorld();
        Vector now = s.seen, next = to.toVector();
        for (double k : new double[]{0, 0.5, 1}) {
            Vector v = now.clone().multiply(1 - k).add(next.clone().multiply(k));
            Location l = new Location(w, v.getBlockX(), v.getBlockY(), v.getBlockZ());
            if (!s.shell.containsKey(l)) {
                if (!l.getBlock().isEmpty()) continue;
                p.sendBlockChange(l, BARRIER);
            }
            s.shell.put(l, s.tick);
        }
        // The client is a little behind.
        s.shell.entrySet().removeIf(e -> {
            if (s.tick - e.getValue() < 12) return false;
            p.sendBlockChange(e.getKey(), e.getKey().getBlock().getBlockData());
            return true;
        });
    }

    private static void unshell(Player p, Session s) {
        for (Location l : s.shell.keySet()) p.sendBlockChange(l, l.getBlock().getBlockData());
        s.shell.clear();
    }

    /**
     * Their own body, theirs to see from the black screen on but far below the ground: by the time it is needed the
     * client has their skin. Shown only then, it would be Alex for a moment.
     */
    Mannequin body(Player p, Location pose, Location at) {
        Mannequin body = at.getWorld().spawn(at, Mannequin.class, m -> {
            m.setPersistent(false);
            ours(m);
            m.setVisibleByDefault(false);
            m.setProfile(ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
            m.setDescription(null);
            m.setImmovable(true);
            m.setInvulnerable(true);
            m.setGravity(false);
            m.setSilent(true);
            m.setBodyYaw(pose.getYaw());
            for (EquipmentSlot slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                m.getEquipment().setItem(slot, p.getInventory().getItem(slot));
            }
        });
        precise(body);
        p.showEntity(plugin, body);
        return body;
    }

    /** From here on they look through the camera: no hand, hearts or hotbar. */
    private void attach(Player p, Session s) {
        p.leaveVehicle();
        p.closeInventory();
        s.mode = p.getGameMode();
        // Still a spectator because another plugin refused to give their own mode back: that one is theirs, not this.
        var data = p.getPersistentDataContainer();
        if (s.mode != GameMode.SPECTATOR || !data.has(modeKey, PersistentDataType.STRING)) data.set(modeKey, PersistentDataType.STRING, s.mode.name());
        p.setGameMode(GameMode.SPECTATOR);
        if (p.getGameMode() != GameMode.SPECTATOR) throw new IllegalStateException("another plugin kept them in " + p.getGameMode());
        // A scene somewhere else: in the dark, so that its land comes.
        if (s.take.jumps()) {
            s.moving = true;
            boolean there = p.teleport(s.camera.getLocation());
            s.moving = false;
            if (!there) throw new IllegalStateException("another plugin kept them from the scene");
        }
        target(p, s);
    }

    /** Eyes open and the song starts: everything after this is timed from here. */
    private void ride(Player p, Session s) {
        s.take.open();
        // The sound takes a moment to come out of their speakers.
        s.time = s.from - s.scene.getDouble("song.delay", 0.1);
        s.start = System.nanoTime() - (long) (s.time * 1e9);
        String song = s.scene.getString("song.sound", "");
        if (s.from == 0 && !song.isEmpty()) {
            p.playSound(p, song, SoundCategory.RECORDS, (float) s.scene.getDouble("song.volume", 0.45), 1);
            songs.put(p.getUniqueId(), song);
        }
        s.go(Session.Stage.RIDE);
        mark(p, s);
    }

    private void shot(Player p, Session s) {
        double now = s.time = Route.steady(s.time, (System.nanoTime() - s.start) / 1e9), close = s.take.close(), back = s.take.back(), fade = s.fade();
        if (s.dark) Screen.blink(p, s, now - s.from);
        s.take.cues(now);
        if (s.home != null) {
            // The picture stays until it is black. The land of the last place is loaded meanwhile.
            if (!s.fetched && now >= close - 8) {
                s.fetched = true;
                around(p, s.home, (x, z) -> s.home.getWorld().getChunkAtAsync(x, z));
            }
            if (s.skip || now >= close + fade + 0.15) {
                leave(p, s);
                return;
            }
        } else if (s.skip || now > close + back + 0.25) {
            if (s.veil != null) s.veil.free();
            if (s.skip) p.clearTitle();
            finish(p, s);
            return;
        }
        // The client glides to each position over a few ticks: aim that much ahead, so what they see is on time.
        double aim = now + (Route.GLIDE - 1) / 20.0;
        Location to = s.take.camera(aim);
        Location next = s.take.next(aim);
        if (next != null && s.spare == null) s.spare = camera(p, next);
        if (s.take.cuts(aim)) cut(p, s, to);
        if (!s.camera.equals(p.getSpectatorTarget())) target(p, s);
        s.camera.teleport(to);
        s.seen = s.seen == null ? to.toVector() : s.seen.add(to.toVector().subtract(s.seen).multiply(1.0 / Route.GLIDE));
        shell(p, s, to);
        s.take.cast(now, aim, to);
        double black = s.take.dark(now);
        if (s.home != null && now >= close) Screen.veiled(p, s, (now - close) / fade);
        else if (black > 0) {
            if (!s.dark) Screen.veiled(p, s, black);
        } else if (s.home == null) Screen.bars(p, s, now, close, back);
        else Screen.bars(p, s, now, Double.MAX_VALUE, 1);
    }

    /** Over to the camera that waits in place: the one in use would be seen flying there. Far away the client jumps by itself. */
    private void cut(Player p, Session s, Location to) {
        ItemDisplay was = s.camera;
        boolean near = s.spare != null && was.getWorld() == to.getWorld() && was.getLocation().distanceSquared(to) < 64 * 64;
        if (near) s.camera = s.spare;
        else if (s.spare != null) s.spare.remove();
        s.spare = null;
        s.seen = to.toVector();
        if (!near) return;
        target(p, s);
        was.remove();
    }

    private void target(Player p, Session s) {
        s.moving = true;
        p.setSpectatorTarget(s.camera);
        s.moving = false;
    }

    private interface Spot {
        void at(int x, int z);
    }

    /** The chunks they see first at a place. */
    private static void around(Player p, Location l, Spot each) {
        // Never more than their own render distance asks for: the rest would not come.
        int cx = l.getBlockX() >> 4, cz = l.getBlockZ() >> 4, r = Math.clamp(p.getSendViewDistance() - 1, 1, NEAR);
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) each.at(cx + x, cz + z);
    }

    /** All black: from the lookout to the place where they will stand. */
    private void leave(Player p, Session s) {
        if (s.veil != null) s.veil.during("black");
        // An empty one of the scene: the veil lets nothing else clear it.
        if (s.skip) Screen.show(p, s, Screen.NOTHING, Screen.NOTHING, 0, 0, 0);
        s.dark = false;
        Screen.veiled(p, s, 1);
        unshell(p, s);
        s.take.clear();
        if (s.body != null) s.body.remove();
        s.moving = true;
        p.setSpectatorTarget(null);
        boolean there = p.teleport(s.home);
        s.moving = false;
        s.camera.remove();
        if (!there) throw new IllegalStateException("another plugin kept them from the end of the scene");
        // Again after the jump: whatever it made the server or a plugin send about their clothes came after the first one.
        Screen.veiled(p, s, 1);
        s.camera = camera(p, gaze(s, 0));
        // The hour changes where nobody can see the sun move, and people and animals are back before the eyes open.
        if (s.scene.getBoolean("end.real-hour", true)) {
            s.clock = -1;
            p.resetPlayerTime();
            p.resetPlayerWeather();
        }
        fill(p, s);
        saw(p, s);
        s.go(Session.Stage.HOME);
        mark(p, s);
    }

    /** Their eyes at the last place; the look rises to the marked one. */
    private Location gaze(Session s, double k) {
        Location l = s.home.clone().add(0, s.eyes, 0);
        l.setPitch((float) Math.clamp(l.getPitch() + s.scene.getDouble("end.look-rise", 8) * (1 - Route.ease(k)), -90, 90));
        return l;
    }

    /** Black until the land is there, then the view opens, the bands go and it is theirs. */
    private void arrive(Player p, Session s, int t) {
        if (t == 1 && !s.skip && !s.scene.getString(s.take.line(), "").isEmpty()) Screen.title(p, s, "", s.take.line(), 0.8, s.scene.getDouble("end.line-seconds", 2), 1);
        // A few ticks for their client to learn of the new camera.
        if (t >= 5 && (t == 5 || !s.camera.equals(p.getSpectatorTarget()))) target(p, s);
        if (s.opened < 0) {
            Screen.veiled(p, s, 1);
            if (s.landed < 0) {
                boolean[] all = {true};
                around(p, s.home, (x, z) -> all[0] &= p.isChunkSent(Chunk.getChunkKey(x, z)));
                if (all[0]) s.landed = t;
            }
            // Their computer needs a moment to draw what has arrived.
            boolean drawn = s.landed >= 0 && t - s.landed >= 30 || t >= ticks(s, "end.wait-seconds", 10);
            if (!drawn || t < (s.skip ? 20 : ticks(s, "end.black-seconds", 4))) return;
            s.opened = t;
            if (s.veil != null) s.veil.during("opening");
        }
        double open = Math.max(0.1, s.scene.getDouble("end.open-seconds", 2)), slide = 1.2, since = (t - s.opened) / 20.0;
        s.camera.teleport(gaze(s, (since + Route.GLIDE / 20.0) / (open + slide)));
        if (since < open) Screen.veiled(p, s, 1 - since / open);
        else Screen.bars(p, s, since, open, slide);
        if (since < open + slide + 0.25) return;
        if (s.veil != null) s.veil.free();
        finish(p, s);
    }

    private void finish(Player p, Session s) {
        if (s.veil != null) s.veil.told(what -> plugin.getLogger().info(s.source.id + " kept its black and bands on " + p.getName() + ", against " + what));
        release(p, s);
        if (s.bar > 0) Screen.light(p, s);
        s.moving = true;
        back(p, s, s.home != null ? s.home : s.safe);
        s.moving = false;
        freeze(p, false);
        showHud(p, s);
        fill(p, s);
        if (!s.lost) unmark(p);
        saw(p, s);
        s.go(Session.Stage.DUSK);
        if (!s.lost) over(s);
    }

    /** Out of the camera and back to their own game mode. */
    private void release(Player p, Session s) {
        s.moving = true;
        restore(p);
        s.moving = false;
        unshell(p, s);
        if (s.camera != null) s.camera.remove();
        if (s.spare != null) s.spare.remove();
        if (s.body != null) s.body.remove();
        s.take.clear();
    }

    /** Ends at any point and leaves nothing behind. */
    void end(Player p) {
        Session s = sessions.remove(p.getUniqueId());
        if (s == null) return;
        // From the moment the camera has them they may be anywhere.
        boolean shooting = s.mode != null && s.stage != Session.Stage.DUSK && (s.take.jumps() || s.stage == Session.Stage.RIDE || s.stage == Session.Stage.HOME);
        if (s.veil != null) s.veil.free();
        // One by one: whatever fails, they get the rest back.
        for (Runnable piece : List.<Runnable>of(
            () -> release(p, s),
            () -> { if (shooting && !p.isDead()) back(p, s, s.safe); },
            () -> { if (s.dark || s.bar > 0) Screen.light(p, s); },
            () -> {
                if (s.stage == Session.Stage.DUSK) return;
                p.clearTitle();
                quiet(p);
            },
            () -> freeze(p, false),
            () -> showHud(p, s),
            () -> fill(p, s),
            p::resetPlayerTime,
            p::resetPlayerWeather,
            () -> { if (s.veil != null) s.veil.lift(); },
            () -> { if (!s.lost) unmark(p); })) {
            try {
                piece.run();
            } catch (RuntimeException e) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Something of " + s.source.id + " stays with " + p.getName(), e);
            }
        }
        if (s.stage != Session.Stage.DUSK && !s.lost) over(s);
    }

    /** Where they belong after the scene. If another plugin refuses, again every half second; in the end the next login does it. */
    private void back(Player p, Session s, Location to) {
        s.lost = !p.teleport(to);
        if (s.lost) again(p, s, to, 10);
    }

    private void again(Player p, Session s, Location to, int tries) {
        UUID id = p.getUniqueId();
        if (tries == 0 || !plugin.isEnabled()) {
            // The place itself stays known: no other scene may take the wrong one for theirs.
            plugin.getLogger().warning("Another plugin keeps " + p.getName() + " from the end of their scene; the next login tries again");
            if (s != null) over(s);
            return;
        }
        returns.put(id, new Return(s, to, plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            // Whoever died wakes up somewhere else anyway.
            if (p.isDead() || p.teleport(to)) settled(p, s);
            else again(p, s, to, tries - 1);
        }, 10)));
    }

    /** Somewhere else by now: nobody has to bring them back from the scene any more. */
    private void moved(Player p) {
        Return due = returns.get(p.getUniqueId());
        if (due != null) settled(p, due.of);
        else if (unplaced.remove(p.getUniqueId())) unmark(p);
    }

    private void settled(Player p, Session s) {
        Return due = returns.remove(p.getUniqueId());
        if (due != null) due.task.cancel();
        unmark(p);
        if (s == null) return;
        s.lost = false;
        over(s);
    }

    // ---- Pieces --------------------------------------------------------------------------------

    private void freeze(Player p, boolean on) {
        for (Attribute type : List.of(Attribute.MOVEMENT_SPEED, Attribute.JUMP_STRENGTH)) {
            var v = p.getAttribute(type);
            if (v == null) continue;
            v.removeModifier(freezeKey);
            if (on) v.addTransientModifier(new AttributeModifier(freezeKey, -1, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        }
    }

    private void daylight(Player p, Session s) {
        if (!s.scene.getBoolean("daylight", true)) return;
        s.clock = Route.sceneHour(p.getWorld().getTime());
        if (s.clock >= 0) p.setPlayerTime((long) s.clock, false);
        p.setPlayerWeather(WeatherType.CLEAR);
    }

    // ---- An empty world ------------------------------------------------------------------------

    /** People, animals, monsters and dropped things. Displays and frames stay: they are part of the town. */
    private static boolean lively(Entity e) {
        return e instanceof LivingEntity && !(e instanceof ArmorStand) || e instanceof Item || e instanceof ExperienceOrb;
    }

    /** Only for this player; everyone else keeps seeing them, and they go on with their lives. */
    private void hide(Player p, Session s, Entity e) {
        // Those that only some may see, such as the body in someone else's scene: showing them again would reveal them.
        if (e.equals(p) || !e.isVisibleByDefault() || !s.hidden.add(e)) return;
        p.hideEntity(plugin, e);
        for (Entity rider : e.getPassengers()) hide(p, s, rider);
    }

    private void empty(Player p, Session s) {
        if (!s.scene.getBoolean("hide-creatures", true)) return;
        for (Entity e : s.take.first().getWorld().getEntities()) if (lively(e)) hide(p, s, e);
    }

    private void fill(Player p, Session s) {
        // Also those whose chunk unloaded meanwhile: the server remembers the veil by their id.
        for (Entity e : s.hidden) p.showEntity(plugin, e);
        s.hidden.clear();
    }

    /** Whatever is born, loads or joins during the scene. */
    @EventHandler public void appears(com.destroystokyo.paper.event.entity.EntityAddToWorldEvent e) {
        if (sessions.isEmpty() || !lively(e.getEntity())) return;
        for (var entry : sessions.entrySet()) {
            Session s = entry.getValue();
            Player p = plugin.getServer().getPlayer(entry.getKey());
            // Their own body is being added right now and is not in the session yet.
            if (p == null || s.stage == Session.Stage.DUSK || s.stage == Session.Stage.HOME || !s.scene.getBoolean("hide-creatures", true) || e.getEntity().getPersistentDataContainer().has(stageKey)) continue;
            hide(p, s, e.getEntity());
        }
    }

    /** Core's HUD, the line above the hotbar and every boss bar. */
    private void hideHud(Player p, Session s, int t) {
        if (!s.scene.getBoolean("hide-hud", true)) return;
        p.sendActionBar(Component.empty());
        // Xaero's minimap, for those who have it. Their client tells which mods listen, at times a moment after joining.
        if (!s.map && p.getListeningPluginChannels().stream().anyMatch(c -> c.startsWith("xaero"))) {
            s.map = true;
            p.sendMessage(Component.text(Veil.MAP_OFF));
        }
        if (t % 10 != 1) return;
        locator(p, true);
        // The veil keeps every bar away by itself.
        if (s.veil != null) return;
        hud(p, true);
        for (var bar : p.activeBossBars()) {
            if (!s.bars.contains(bar)) s.bars.add(bar);
        }
        s.bars.forEach(p::hideBossBar);
    }

    private void showHud(Player p, Session s) {
        if (!s.scene.getBoolean("hide-hud", true)) return;
        if (s.veil == null) hud(p, false);
        s.bars.forEach(p::showBossBar);
        s.bars.clear();
        locator(p, false);
        if (s.map) p.sendMessage(Component.text(Veil.MAP_ON));
        s.map = false;
        if (s.veil != null) s.veil.hud();
    }

    /** The game's own bar that points at other players, which spectators see as well. */
    private void locator(Player p, boolean hide) {
        var range = p.getAttribute(Attribute.WAYPOINT_RECEIVE_RANGE);
        if (range == null || hide == (range.getModifier(freezeKey) != null)) return;
        if (hide) range.addTransientModifier(new AttributeModifier(freezeKey, -1, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        else range.removeModifier(freezeKey);
    }

    /** Core's own pause: it lasts 2 s at most, so the HUD returns by itself, and never touches their /hud choice. */
    private void hud(Player p, boolean hide) {
        var core = plugin.getServer().getPluginManager().getPlugin("FriendlyOaksCore");
        if (hudFailed || core == null || !core.isEnabled()) return;
        try {
            Object hud = core.getClass().getMethod("hud").invoke(core);
            if (hud == null) return;
            Method m = hide ? hud.getClass().getMethod("pause", Player.class, Duration.class) : hud.getClass().getMethod("resume", Player.class);
            if (hide) m.invoke(hud, p, Duration.ofSeconds(2));
            else m.invoke(hud, p);
        } catch (ReflectiveOperationException | RuntimeException e) {
            hudFailed = true;
            plugin.getLogger().warning("Core's HUD stays visible during scenes: " + e);
        }
    }

    /** "sound volume pitch ticks-after-the-previous", as in Core's onboarding.yml. */
    private void sounds(Player p, Session s, String key) {
        long at = 0;
        for (String raw : s.scene.getStringList(key)) {
            String[] f = raw.trim().split("\\s+");
            if (f.length < 3) continue;
            at += f.length > 3 ? Long.parseLong(f[3]) : 0;
            SoundCategory category = f[0].contains("music") ? SoundCategory.MUSIC : SoundCategory.AMBIENT;
            float volume = Float.parseFloat(f[1]), pitch = Float.parseFloat(f[2]);
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (of(p) == s) p.playSound(p, f[0], category, volume, pitch);
            }, at);
        }
    }

    // ---- Guards --------------------------------------------------------------------------------

    Session of(Player p) {
        return sessions.get(p.getUniqueId());
    }

    @EventHandler public void death(PlayerDeathEvent e) {
        Player p = e.getEntity();
        if (of(p) != null) end(p);
        moved(p);
    }

    /** A travel of their own ends the scene; inside the shot nothing may move them but the camera: whoever tries is told no. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent e) {
        Session s = of(e.getPlayer());
        if (s == null || s.moving) return;
        if (s.mode != null && s.stage != Session.Stage.DUSK) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void travelled(PlayerTeleportEvent e) {
        if (e.getFrom().getWorld() == e.getTo().getWorld() && e.getFrom().distanceSquared(e.getTo()) < 16) return;
        moved(e.getPlayer());
        Session s = of(e.getPlayer());
        if (s == null || s.moving || s.mode != null) return;
        plugin.getServer().getScheduler().runTask(plugin, () -> end(e.getPlayer()));
    }

    /** Sneaking leaves a spectated entity: here, twice in a row, it skips to the end of the shot. Once may be a slip. */
    @EventHandler public void skip(PlayerStopSpectatingEntityEvent e) {
        Session s = of(e.getPlayer());
        if (s == null || s.moving || s.mode == null || s.stage == Session.Stage.DUSK) return;
        e.setCancelled(true);
        int now = plugin.getServer().getCurrentTick();
        if (s.stage == Session.Stage.RIDE && s.tick > 30 && now - s.pressed > 1 && now - s.pressed <= 30) s.skip = true;
        s.pressed = now;
    }

    @EventHandler(ignoreCancelled = true) public void command(PlayerCommandPreprocessEvent e) {
        Session s = of(e.getPlayer());
        if (s != null && s.mode != null && s.stage != Session.Stage.DUSK && !e.getPlayer().hasPermission(PERM)) e.setCancelled(true);
    }

    /** Nothing hurts them while the scene lasts. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void hurt(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || of(p) == null || of(p).stage == Session.Stage.DUSK) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.VOID && e.getCause() != EntityDamageEvent.DamageCause.KILL) e.setCancelled(true);
    }
}
