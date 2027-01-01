package oaks;

import java.util.List;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** What the camera does in one showing of a scene. Everything around it (black, bands, chat, HUD, end) is the same for all: see Show. */
abstract class Take {
    final Show show;
    final Player p;
    final Session s;

    Take(Show show, Player p, Session s) {
        this.show = show;
        this.p = p;
        this.s = s;
    }

    /** Where the camera waits in the dark. */
    abstract Location first();

    /** What their client must have before the eyes open. */
    abstract List<Location> near();

    /** Whether it may start anywhere else: then they pass to the first place once it is dark. */
    boolean jumps() {
        return false;
    }

    /** As the black falls: bodies that take a moment to get their skin. */
    void dress() {}

    /** Just before the clock starts. */
    abstract void open();

    /** The second at which the last black begins. */
    abstract double close();

    /** Without a last place: how long the camera takes to return to their eyes. */
    double back() {
        return 0;
    }

    /** Setting with the line over the last black. */
    String line() {
        return "end.line";
    }

    /** Logos, lines and sounds that are due. */
    abstract void cues(double now);

    abstract Location camera(double aim);

    /** Whoever else is in the picture, once the camera is in place. */
    void cast(double now, double aim, Location to) {}

    /** Whether the picture jumps at this second: then the camera must not glide there. */
    boolean cuts(double aim) {
        return false;
    }

    /** Where the next shot begins, from a moment before it does; otherwise null. */
    Location next(double aim) {
        return null;
    }

    /** How black it is between two shots: 0 = not at all. */
    double dark(double now) {
        return 0;
    }

    void clear() {}
}
