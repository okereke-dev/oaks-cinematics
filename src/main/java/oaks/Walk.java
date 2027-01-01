package oaks;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * "kind: walk". Through their own eyes from the point "start" along the steps to the "lookout", with the otter ahead;
 * then out of them and around to the point "frame", there as the song rises. Made for the arrival.
 */
final class Walk extends Take {
    private final Location start, end;
    /** Eyes at the end of the lookout shot, when that point is marked; otherwise the widest free shot behind them. */
    private Location far;
    private double[] wide;
    /** Eye-level path: x, ground y, z. */
    private List<double[]> path;
    /** Yaw and pitch of the walk at each point of the path. */
    private List<double[]> headings;
    /** The same path on the ground itself, for their body. */
    private List<double[]> feet;
    private double length;
    /** Steps their body has taken. */
    private int trod;
    private boolean credit, name, farewell;
    /** Runs beside the camera until the lookout. */
    private Otter otter;
    private double from, until, open, close, back, rise, fade, leave;

    Walk(Show show, Player p, Session s) {
        super(show, p, s);
        start = s.source.point("start");
        end = s.source.point("lookout");
    }

    @Override Location first() {
        return start.clone().add(0, s.eyes, 0);
    }

    @Override List<Location> near() {
        Location frame = s.source.point("frame");
        return frame == null ? List.of(start, end) : List.of(start, end, frame);
    }

    @Override void dress() {
        s.body = show.body(p, end, away());
    }

    /** More than 64 blocks off: beyond that the client jumps instead of gliding. */
    private Location away() {
        Location l = end.clone().subtract(0, 80, 0);
        l.setPitch(0);
        return l;
    }

    @Override void open() {
        from = s.scene.getDouble("walk.from", 1.5);
        until = s.scene.getDouble("walk.until", 10.5);
        open = s.scene.getDouble("lookout.open", 15.5);
        close = s.scene.getDouble("lookout.close", 26);
        back = s.scene.getDouble("lookout.back-seconds", 2.5);
        rise = s.scene.getDouble("song.rise", 16);
        fade = s.fade();
        path = walkway();
        headings = Route.headings(path);
        length = Route.length(path);
        feet = new ArrayList<>();
        for (double[] q : path) feet.add(q.clone());
        ground(start.getWorld(), feet);
        feet.getLast()[1] = end.getY();
        Route.hop(feet, 1);
        for (int i = 0; i < 2; i++) Route.soften(feet, 2);
        Location frame = s.source.point("frame");
        if (frame != null && frame.getWorld() == end.getWorld()) far = frame.add(0, s.eyes, 0);
        else wide = frame(end, s.eyes);
        leave = far != null ? s.scene.getDouble("lookout.leave-at", until) : until;
        otter();
        // Started later on: what has been said already stays unsaid.
        credit = s.from > s.scene.getDouble("walk.credit-at", 4.5);
        name = s.from > rise + 1;
    }

    @Override double close() {
        return close;
    }

    @Override double back() {
        return back;
    }

    @Override String line() {
        return "lookout.tagline";
    }

    @Override void cues(double now) {
        if (!credit && now >= s.scene.getDouble("walk.credit-at", 4.5)) {
            credit = true;
            double stay = s.scene.getDouble("walk.credit-seconds", 2);
            if (!s.scene.getBoolean("walk.logo", true) || !Screen.logo(p, s, "studio", 1.2, stay, 1.2)) Screen.title(p, s, "walk.studio", "walk.presents", 1.2, stay, 1.2);
        }
        if (!name && now >= rise) {
            name = true;
            double stay = Math.max(1, Math.min(close - rise - 1.5, s.scene.getDouble("lookout.name-seconds", 8.4)));
            if (!s.scene.getBoolean("lookout.logo", true) || !Screen.logo(p, s, "name", 0.15, stay, 1.2)) Screen.title(p, s, "lookout.name", "", 0.15, stay, 1.2);
        }
        // Without a last place the camera returns to their eyes, and the last line is gone when the HUD returns.
        if (s.home == null && !farewell && !s.skip && now >= close) {
            farewell = true;
            Screen.title(p, s, "", line(), 0.8, Math.max(0.5, back - 2), 1.2);
        }
    }

    @Override Location camera(double aim) {
        Location to = aim < until || far != null ? step((aim - from) / (until - from), aim)
            : lookout(aim - until, open - until, close - open, back);
        return far != null && aim >= leave ? arc(to, aim, leave, rise, s.home == null ? close : close + fade + 1, back) : to;
    }

    @Override void cast(double now, double aim, Location to) {
        if (otter != null) {
            // It is behind the camera by the lookout; once there, nobody can see it go.
            if (aim < until + 0.3 && !otter.behind(aim, to)) {
                otter.move(aim, to);
                otter.sound(p, aim, s.scene.getDouble("walk.steps", 1.2), s.scene.getStringList("walk.voice"));
            } else {
                otter.remove();
                otter = null;
            }
        }
        // Their own body walks along, out of sight while the camera is inside it.
        Location stand = gait(aim, from, until, rise);
        boolean out = now > leave && s.seen.distanceSquared(gait(now, from, until, rise).toVector().add(new Vector(0, s.eyes, 0))) > 1.4;
        int steps = (int) (Route.pace((aim - from) / (until - from)) * length / 1.5);
        if (out && steps != trod) Otter.tread(p, stand, s.scene.getDouble("walk.own-steps", 0.6), steps % 2 == 0 ? 0.95f : 1.05f);
        trod = steps;
        if (!out) stand.subtract(0, 80, 0);
        s.body.teleport(stand);
    }

    @Override void clear() {
        if (otter != null) otter.remove();
        otter = null;
    }

    /** Puts each point on the ground below it, on top of the snow. */
    private static void ground(World w, List<double[]> track) {
        for (double[] q : track) {
            var ground = w.rayTraceBlocks(new Location(w, q[0], q[1] + 2.5, q[2]), new Vector(0, -1, 0), 7, FluidCollisionMode.ALWAYS, true);
            if (ground == null) continue;
            q[1] = ground.getHitPosition().getY();
            if (new Location(w, q[0], q[1] + 0.01, q[2]).getBlock().getBlockData() instanceof org.bukkit.block.data.type.Snow snow) q[1] += snow.getLayers() / 8.0;
        }
    }

    /**
     * The otter's way: in from the left to a spot in front of the camera, where it stops to look at them, and then
     * beside the camera's path, over the ground with its snow, hopping up the steps.
     */
    private void otter() {
        double side = s.scene.getDouble("walk.otter", 2);
        if (side == 0 || s.from > s.scene.getDouble("walk.otter-until", 7) || !p.hasResourcePack()) return;
        World w = start.getWorld();
        List<double[]> lane = Route.lane(path, headings, side), track = Route.entrance(lane, path.getFirst(), headings.getFirst()[0],
            Math.signum(side), s.scene.getDouble("walk.hello-blocks", 3.2));
        ground(w, track);
        Route.hop(track, 3);
        for (int i = 0; i < 2; i++) Route.soften(track, 3);
        double from = s.scene.getDouble("walk.from", 1.5), until = s.scene.getDouble("walk.until", 10.5), ends = s.scene.getDouble("walk.otter-until", until);
        try {
            otter = new Otter(track, new Location(w, track.getFirst()[0], track.getFirst()[1] + 1, track.getFirst()[2]),
                Route.nearest(track, Route.spot(path.getFirst(), headings.getFirst()[0], Math.signum(side), s.scene.getDouble("walk.hello-blocks", 3.2))),
                // Where the camera is by then, or a little before.
                Route.nearest(track, Route.at(path, Route.pace((ends - from) / (until - from)) * length)) - 1.5, from, ends, s.scene.getDouble("walk.hello", 1.1),
                show::ours);
        } catch (IOException e) {
            show.plugin.getLogger().warning("The arrival runs without its otter: " + e);
            return;
        }
        for (var part : otter.parts) {
            show.precise(part);
            p.showEntity(show.plugin, part);
        }
    }

    /** A, the steps and B as one line that follows the ground. */
    private List<double[]> walkway() {
        List<double[]> marks = new ArrayList<>();
        marks.add(new double[]{start.getX(), start.getY(), start.getZ()});
        for (String raw : s.source.points.getStringList("steps")) {
            String[] f = raw.trim().split("\\s+");
            if (f.length == 3) marks.add(new double[]{Double.parseDouble(f[0]), Double.parseDouble(f[1]), Double.parseDouble(f[2])});
        }
        // The last blocks straight towards the town: the client turns their body the way it walks, and leaves it so.
        double in = s.scene.getDouble("walk.straight", 2.6), yaw = Math.toRadians(end.getYaw());
        if (in > 0) for (double left : new double[]{in, in / 2}) {
            marks.add(new double[]{end.getX() + Math.sin(yaw) * left, end.getY(), end.getZ() - Math.cos(yaw) * left});
        }
        marks.add(new double[]{end.getX(), end.getY(), end.getZ()});
        List<double[]> path = Route.curve(marks);
        World w = start.getWorld();
        for (int i = 1; i < path.size() - 1; i++) {
            double[] q = path.get(i);
            var ground = w.rayTraceBlocks(new Location(w, q[0], q[1] + 1.5, q[2]), new Vector(0, -1, 0), 5, FluidCollisionMode.ALWAYS, true);
            if (ground != null) q[1] = ground.getHitPosition().getY();
        }
        // Several light passes: stairs become one even slope, without corners.
        for (int i = 0; i < 4; i++) Route.soften(path, 8);
        return path;
    }

    /** The widest shot with nothing between the camera and the lookout: back, up, side, pitch. */
    private double[] frame(Location at, double eyes) {
        double back = s.scene.getDouble("lookout.back", 9), up = s.scene.getDouble("lookout.up", 4),
            side = s.scene.getDouble("lookout.side", 2.5), pitch = s.scene.getDouble("lookout.pitch", 10);
        Location eye = at.clone().add(0, eyes, 0);
        for (double k = 1; k > 0.25; k -= 0.15) {
            double[] w = {back * k, up * k, side * k, pitch * k};
            if (clear(eye, offset(eye, w[0], w[1], w[2])) && clear(eye, offset(eye, w[0], w[1], -w[2]))
                && clear(eye, offset(eye, w[0], w[1], 0))) return w;
        }
        // A wall behind: go up over the edge instead, as far as the sky allows.
        for (double k = 1; k > 0.25; k -= 0.15) {
            if (clear(eye, offset(eye, -2 * k, up * 1.5 * k, 0))) return new double[]{-2 * k, up * 1.5 * k, 0, 0};
        }
        return new double[]{0, 0, 0, 0};
    }

    private static boolean clear(Location from, Location to) {
        Vector v = to.toVector().subtract(from.toVector());
        double d = v.length();
        return d < 0.01 || from.getWorld().rayTraceBlocks(from, v.normalize(), d + 0.7, FluidCollisionMode.ALWAYS, true) == null;
    }

    private static Location offset(Location eye, double back, double up, double side) {
        double yaw = Math.toRadians(eye.getYaw()), fx = -Math.sin(yaw), fz = Math.cos(yaw);
        return eye.clone().add(-fx * back - fz * side, up, -fz * back + fx * side);
    }

    /** First person along the path; t is the share of the time. */
    private Location step(double t, double at) {
        double[] q = Route.walk(path, headings, t, start.getYaw(), start.getPitch(), end.getYaw(), end.getPitch(), s.scene.getDouble("walk.bob", 0.03));
        q[1] += s.eyes;
        if (otter != null) {
            // From the first look on: down to its height and to its spot, and then along with it.
            double from = s.scene.getDouble("walk.from", 1.5), until = s.scene.getDouble("walk.until", 10.5);
            double whole = Route.pace((s.scene.getDouble("walk.otter-until", until) - from) / (until - from));
            q = Route.follow(q, otter.watched(at), Route.pace(t) / whole, Route.ease((at - 0.3) / 1.3), s.scene.getDouble("walk.follow", 0.5), s.scene.getDouble("walk.crouch", 0.5));
        }
        return new Location(start.getWorld(), q[0], q[1], q[2], (float) q[3], (float) q[4]);
    }

    /**
     * Out of their eyes and along with them as they walk, then around them to the marked point, there as the song rises,
     * and on very slowly until the way back.
     */
    private Location arc(Location eye, double at, double leave, double rise, double close, double back) {
        double pan = s.scene.getDouble("lookout.pan-at", leave), lift = s.scene.getDouble("lookout.lift", 2), turn = s.scene.getDouble("lookout.turn", 3),
            closer = s.scene.getDouble("lookout.closer", 1), out = s.scene.getDouble("lookout.leave", 125), u = (at - rise) / (close - rise);
        double[] home = marks(this.end, s.eyes), last = marks(far, 0);
        double[] q = at >= close ? Route.arc(home, last, 1 - Route.ease((at - close) / back), u, 0, turn, closer, out)
            : Route.trail(marks(eye, 0), home, last, Route.ease((at - leave) / s.scene.getDouble("lookout.leave-seconds", 3)),
                Route.land((at - pan) / (rise - pan)), u, at < rise ? lift : 0, turn, closer, out, s.scene.getDouble("lookout.behind", 3.5),
                s.scene.getDouble("lookout.aside", 27), s.scene.getDouble("lookout.above", 1.5));
        return new Location(end.getWorld(), q[0], q[1], q[2], (float) q[3], (float) q[4]);
    }

    private static double[] marks(Location l, double up) {
        return new double[]{l.getX(), l.getY() + up, l.getZ(), l.getYaw(), l.getPitch()};
    }

    /**
     * Where their body is at this second and where it looks: ahead along the path, down as they arrive, and slowly up
     * to the town, there as the song rises.
     */
    private Location gait(double at, double from, double until, double rise) {
        double done = Route.pace((at - from) / (until - from)) * length;
        double[] q = Route.at(feet, done), to = Route.at(feet, Math.min(length, done + 0.5)), back = Route.at(feet, Math.max(0, done - 0.5));
        float low = (float) s.scene.getDouble("lookout.head-from", 26), high = (float) s.scene.getDouble("lookout.head-to", 2);
        double takes = Math.max(0.5, s.scene.getDouble("lookout.head-seconds", 4));
        double down = Route.mix(6, low, Route.ease((at - until + 1.6) / 1.6));
        return new Location(end.getWorld(), q[0], q[1], q[2],
            Route.turn(Route.yaw(to[0] - back[0], to[2] - back[2]), end.getYaw(), Route.ease((at - until + 1.6) / 1.6)),
            (float) Route.mix(down, high, Route.ease((at - rise + takes) / takes)));
    }

    private Location lookout(double t, double open, double hold, double back) {
        double[] c = Route.camera(Math.min(t, open + hold + back), open, hold, back, wide);
        Location eye = end.clone().add(0, s.eyes, 0), to = offset(eye, c[0], c[1], c[2]);
        to.setPitch((float) Math.clamp(eye.getPitch() + c[3], -90, 90));
        return to;
    }
}
