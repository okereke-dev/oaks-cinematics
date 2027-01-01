package oaks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Mannequin;
import org.bukkit.util.Vector;

/** One player's showing of a scene. */
final class Session {
    /** Black until all is loaded; the line before; the picture; black and the last place; the sun catches up. */
    enum Stage { WAIT, WAKE, RIDE, HOME, DUSK }

    final Scene source;
    /** Its settings, as they were when it began. */
    final YamlConfiguration scene;
    /** Where they stand when it is over, after the black; null = where the camera returns to their eyes. */
    final Location home;
    /** Where they are put back if it is cut short. */
    final Location safe;
    Take take;
    /** Second of the scene it starts at, for trying it out: then it is silent. */
    double from;
    Runnable after;
    final List<BossBar> bars = new ArrayList<>();
    /** People and creatures this player does not see until the scene ends. */
    final Set<Entity> hidden = new HashSet<>();
    Stage stage = Stage.WAIT;
    int tick;
    /** Size of the film bands on their screen; 0 = none. */
    int bar;
    boolean dark, moving, skip, fetched;
    /** Another plugin kept them from the way back; what is saved with the player stays until they are there. */
    boolean lost;
    /** Keeps the chat and the titles of others away until the end. */
    Veil veil;
    /** Their minimap is off until the scene ends. */
    boolean map;
    /** They said no to the pack, or it failed: nothing more to wait for. */
    boolean plain;
    /** When they last pressed the key that skips. */
    int pressed = -1000;
    /** Since when the land around the last place is there, and since when it is seen. */
    int landed = -1, opened = -1;
    /** Blocks only they see as a barrier, around the camera, with the tick each was last needed. */
    final Map<Location, Integer> shell = new HashMap<>();

    /** The hour they see; -1 = the server's own. */
    double clock = -1;

    /** When the song started, in System.nanoTime. The scene follows the song, not the server's ticks. */
    long start;
    /** Seconds of the song at this tick, without the small irregularities of the server's ticks. */
    double time;
    final double eyes = 1.62;
    /** Where the client's camera is by now. */
    Vector seen;
    GameMode mode;
    ItemDisplay camera;
    /** For the next shot, in place a moment before the cut: their client has to know of it by then. */
    ItemDisplay spare;
    Mannequin body;

    Session(Scene source, Location home, Location safe) {
        this.source = source;
        this.scene = source.set;
        this.home = home;
        this.safe = safe;
    }

    /** Seconds the last black takes to fall. */
    double fade() {
        return Math.max(0.1, scene.getDouble("end.fade-seconds", 2));
    }

    void go(Stage next) {
        stage = next;
        tick = 0;
    }
}
