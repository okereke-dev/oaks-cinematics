package oaks;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;

/**
 * "kind: shots". The camera goes through the points marked in game with /cutscene camera, in one or several shots.
 * Logos, lines and sounds come from "cues", by the second. Needs no code of its own.
 */
final class Shots extends Take {
    /** One continuous movement through its points. */
    record Shot(double from, double until, List<Location> points, List<double[]> marks, double[] look, String ease, double black) {}

    private final List<Shot> shots = new ArrayList<>();
    private final List<Map<?, ?>> cues;
    private final boolean[] done;
    private double close;
    private int last;

    Shots(Show show, Player p, Session s) {
        super(show, p, s);
        cues = s.scene.getMapList("cues");
        done = new boolean[cues.size()];
        read(s.source, shots);
        close = shots.getLast().until;
    }

    /** The shots of a scene; what is wrong with them as text, or nothing. */
    static List<String> read(Scene scene, List<Shot> out) {
        List<String> wrong = new ArrayList<>();
        List<Location> cameras = scene.cameras();
        if (cameras.isEmpty()) {
            wrong.add("no camera points: stand where the camera should be and use /cutscene camera " + scene.id);
            return wrong;
        }
        List<Map<?, ?>> list = scene.set.getMapList("shots");
        // Without a list of shots, one through every point.
        if (list.isEmpty()) list = List.of(Map.of("seconds", scene.set.getDouble("seconds", 10)));
        double at = 0;
        for (int n = 0; n < list.size(); n++) {
            Map<?, ?> f = list.get(n);
            String name = "shot " + (n + 1);
            double seconds = f.get("seconds") == null ? 6 : number(f.get("seconds"), -1);
            if (seconds < 0.5 || seconds > 600) {
                wrong.add(name + ": \"seconds\" must be 0.5 to 600");
                seconds = 0.5;
            }
            List<Location> through = new ArrayList<>();
            if (f.get("points") instanceof List<?> numbers) {
                for (Object k : numbers) {
                    int i = (int) number(k, 0);
                    if (i < 1 || i > cameras.size()) wrong.add(name + ": there is no camera point " + k);
                    else through.add(cameras.get(i - 1));
                }
            } else through.addAll(cameras);
            if (through.isEmpty()) through.add(cameras.getFirst());
            if (through.stream().anyMatch(l -> l.getWorld() != through.getFirst().getWorld())) wrong.add(name + ": its points are in different worlds");
            double[] look = null;
            if (f.get("look") != null) {
                String[] xyz = String.valueOf(f.get("look")).trim().split("\\s+");
                try {
                    look = new double[]{Double.parseDouble(xyz[0]), Double.parseDouble(xyz[1]), Double.parseDouble(xyz[2])};
                } catch (RuntimeException e) {
                    wrong.add(name + ": \"look\" must be x y z");
                }
            }
            String ease = f.get("ease") == null ? "both" : String.valueOf(f.get("ease"));
            if (!List.of("both", "in", "out", "none").contains(ease)) wrong.add(name + ": \"ease\" must be both, in, out or none");
            double black = Math.clamp(number(f.get("fade"), 0), 0, seconds / 2);
            if (n > 0) {
                Location was = out.getLast().points.getLast(), is = through.getFirst();
                if (was.getWorld() != is.getWorld()) wrong.add(name + ": starts in another world than the shot before ends");
                else if (was.distanceSquared(is) > 96 * 96 && black < 1) wrong.add(name + ": starts " + (int) was.distance(is) + " blocks away; give it \"fade: 1\" or more, so that the land loads in the dark");
            }
            List<double[]> marks = new ArrayList<>();
            for (Location l : through) marks.add(new double[]{l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()});
            out.add(new Shot(at, at + seconds, through, Route.unwind(marks), look, ease, black));
            at += seconds;
        }
        return wrong;
    }

    static double number(Object o, double otherwise) {
        try {
            double n = o == null ? otherwise : Double.parseDouble(o.toString());
            return Double.isFinite(n) ? n : otherwise;
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    @Override Location first() {
        return place(shots.getFirst(), 0);
    }

    @Override List<Location> near() {
        return List.of(shots.getFirst().points.getFirst());
    }

    @Override boolean jumps() {
        return true;
    }

    @Override void open() {
        Location at = s.source.point("player");
        if (at != null && at.getWorld() == first().getWorld()) s.body.teleport(at);
        for (int i = 0; i < done.length; i++) done[i] = number(cues.get(i).get("at"), 0) < s.from - 0.05;
    }

    @Override void dress() {
        // Their own body in the picture, if a place is marked for it: at once, in the dark, so that it has their skin by then.
        Location at = s.source.point("player");
        if (at != null) s.body = show.body(p, at, at);
    }

    @Override double close() {
        return close;
    }

    private int index(double at) {
        int i = 0;
        while (i + 1 < shots.size() && at >= shots.get(i).until) i++;
        return i;
    }

    private static Location place(Shot f, double t) {
        t = Math.clamp(t, 0, 1);
        double k = switch (f.ease) {
            case "in" -> t * t * (1.5 - 0.5 * t);
            case "out" -> 1 - (1 - t) * (1 - t) * (1.5 - 0.5 * (1 - t));
            case "none" -> t;
            default -> Route.ease(t);
        };
        double[] q = Route.glide(f.marks, k);
        Location l = new Location(f.points.getFirst().getWorld(), q[0], q[1], q[2], (float) q[3], (float) Math.clamp(q[4], -90, 90));
        if (f.look != null) {
            double dx = f.look[0] - q[0], dy = f.look[1] - q[1], dz = f.look[2] - q[2];
            l.setYaw(Route.yaw(dx, dz));
            l.setPitch((float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))));
        }
        return l;
    }

    @Override Location camera(double aim) {
        Shot f = shots.get(index(aim));
        return place(f, (aim - f.from) / (f.until - f.from));
    }

    @Override boolean cuts(double aim) {
        int i = index(aim);
        boolean cut = i != last;
        last = i;
        return cut;
    }

    @Override Location next(double aim) {
        int i = index(aim) + 1;
        return i < shots.size() && shots.get(i).from - aim < 0.6 ? place(shots.get(i), 0) : null;
    }

    @Override double dark(double now) {
        double k = 0;
        for (int i = 1; i < shots.size(); i++) {
            Shot f = shots.get(i);
            // Down in half a second before it begins; its "fade" seconds to come back, the first half of them all black.
            if (f.black > 0) k = Math.max(k, now < f.from ? 1 - (f.from - now) / 0.5 : 1 - (now - f.from - f.black / 2) / (f.black / 2));
        }
        return Math.clamp(k, 0, 1);
    }

    @Override void cues(double now) {
        for (int i = 0; i < done.length; i++) {
            Map<?, ?> c = cues.get(i);
            if (done[i] || now < number(c.get("at"), 0)) continue;
            done[i] = true;
            double in = number(c.get("in"), 0.8), stay = number(c.get("stay"), 3), out = number(c.get("out"), 0.8);
            if (c.get("logo") == null || !Screen.logo(p, s, String.valueOf(c.get("logo")), in, stay, out)) {
                if (c.get("title") != null || c.get("subtitle") != null) Screen.show(p, s, Screen.line(p, c.get("title")), Screen.line(p, c.get("subtitle")), in, stay, out);
            }
            if (c.get("sound") != null) {
                String[] f = String.valueOf(c.get("sound")).trim().split("\\s+");
                p.playSound(p, f[0], SoundCategory.RECORDS, f.length > 1 ? Float.parseFloat(f[1]) : 1, f.length > 2 ? Float.parseFloat(f[2]) : 1);
            }
        }
    }

    /** What is wrong with the cues. */
    static void check(Scene scene, double ends, List<String> wrong) {
        int n = 0;
        for (Map<?, ?> c : scene.set.getMapList("cues")) {
            String name = "cue " + ++n;
            if (number(c.get("at"), -1) < 0) wrong.add(name + ": \"at\" must be a second of the scene");
            else if (number(c.get("at"), 0) >= ends) wrong.add(name + ": comes after the last shot ends");
            if (c.get("logo") != null && !Screen.LOGOS.containsKey(String.valueOf(c.get("logo")))) wrong.add(name + ": there is no logo " + c.get("logo") + " (" + String.join(", ", Screen.LOGOS.keySet().stream().sorted().toList()) + ")");
            if (c.get("sound") != null) {
                String[] f = String.valueOf(c.get("sound")).trim().split("\\s+");
                for (int i = 1; i < f.length; i++) if (Double.isNaN(number(f[i], Double.NaN))) wrong.add(name + ": \"sound\" must be a name, volume and pitch");
                Sounds.check(f[0], name, wrong);
            }
            if (c.get("logo") == null && c.get("title") == null && c.get("subtitle") == null && c.get("sound") == null) wrong.add(name + ": has no title, subtitle, logo or sound");
        }
    }
}
