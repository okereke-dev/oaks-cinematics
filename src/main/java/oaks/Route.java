package oaks;

import java.util.ArrayList;
import java.util.List;

/** Distances and the camera path. No Bukkit here, so RouteTest can check it. */
final class Route {
    static final int MIN = 10, MAX = 512;
    /** Ticks the client takes to glide to each new camera position: hides uneven ticks and network delays. */
    static final int GLIDE = 4;

    private Route() {}

    static boolean ready(double distanceSquared) {
        return distanceSquared >= MIN * MIN && distanceSquared <= MAX * MAX;
    }

    /** The world of a saved Location: a name, or a key like minecraft:oakvale since Paper 26.3. Null without one. */
    static String world(java.util.Map<?, ?> point) {
        Object w = point.get("world") != null ? point.get("world") : point.get("world_key");
        return w == null ? null : w.toString();
    }

    /** Slow start, slow end. */
    static double ease(double t) {
        t = Math.clamp(t, 0, 1);
        return t * t * t * (t * (6 * t - 15) + 10);
    }

    /** Gathers speed and keeps moving until close to the end, so that the landing is felt on the beat. */
    static double land(double t) {
        double u = Math.pow(Math.clamp(t, 0, 1), 1.3);
        return u * u * (3 - 2 * u);
    }

    static double mix(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** Mixes angles along the shorter side. */
    static float turn(float a, float b, double t) {
        double d = ((b - a) % 360 + 540) % 360 - 180;
        return (float) (a + d * t);
    }

    /**
     * Where the camera is, relative to the lookout's eyes: back, up, side and extra pitch.
     * It pulls out behind the player, drifts sideways with the logo on screen and comes back.
     */
    static double[] camera(double tick, double out, double hold, double back, double[] wide) {
        double k = tick < out + hold ? ease(tick / out) : 1 - ease((tick - out - hold) / back);
        double drift = ease(tick / (out + hold));
        return new double[]{wide[0] * k, wide[1] * k, mix(-wide[2], wide[2], drift) * k, wide[3] * k};
    }

    /**
     * The shot around the player. "eyes" and "end" are x, y, z, yaw, pitch of their eyes and of the marked frame.
     * k is how far out the camera is: 0 = in their eyes, 1 = at the frame. u is the slow drift: exactly the frame at 0,
     * and at 1 it has gone "turn" degrees on around them and "closer" blocks nearer. They stay at the same place on
     * screen all along, because the drift goes around and towards their chest.
     * "out" = where it leaves their eyes, in degrees round from straight behind them: well to the side they are out of
     * the picture while it is close, and come into it from the edge as it goes around.
     */
    static double[] arc(double[] eyes, double[] end, double k, double u, double lift, double turn, double closer, double out) {
        double behind = eyes[3] + 180, side = yaw(end[0] - eyes[0], end[2] - eyes[2]), sweep = turn((float) 0, (float) (side - behind), 1);
        double go = Math.toRadians(turn * u * Math.signum(sweep)), chest = eyes[1] - 0.5;
        double dx = end[0] - eyes[0], dy = end[1] - chest, dz = end[2] - eyes[2];
        double near = 1 - closer * u / Math.max(1, Math.sqrt(dx * dx + dy * dy + dz * dz));
        double radius = Math.hypot(dx, dz) * near, y = chest + dy * near;
        double angle = Math.toRadians(behind + mix(Math.signum(sweep) * out, sweep, k)) + go, rise = 16 * k * k * (1 - k) * (1 - k);
        return new double[]{eyes[0] - Math.sin(angle) * radius * k, mix(eyes[1], y, k) + lift * rise, eyes[2] + Math.cos(angle) * radius * k,
            turn((float) eyes[3], (float) (end[3] + Math.toDegrees(go)), k), mix(eyes[4], end[4], k) + lift * 1.5 * rise};
    }

    /**
     * The shot from the moment the camera leaves their eyes, while they are still walking, until the way back.
     * "eye" is where their eyes are now; "home" and "end" as in arc. g is how far it has dropped back to go along with
     * them: "behind" blocks away, "aside" degrees round from straight behind and "above" blocks up. k is how far it has
     * gone on from there to the frame. With both at 1 and the eyes at home it is the same as arc.
     */
    static double[] trail(double[] eye, double[] home, double[] end, double g, double k, double u, double lift, double turn, double closer,
                          double out, double behind, double aside, double above) {
        double[] last = arc(home, end, 1, u, 0, turn, closer, 0);
        double side = yaw(end[0] - home[0], end[2] - home[2]), sign = Math.signum(turn((float) 0, (float) (side - home[3] - 180), 1));
        double dx = last[0] - home[0], dz = last[2] - home[2], rise = 16 * k * k * (1 - k) * (1 - k);
        float near = (float) (eye[3] + 180 + sign * mix(out, aside, g));
        double angle = Math.toRadians(turn(near, yaw(dx, dz), k)), radius = mix(behind * g, Math.hypot(dx, dz), k);
        return new double[]{eye[0] - Math.sin(angle) * radius, eye[1] + mix(above * g, last[1] - home[1], k) + lift * rise,
            eye[2] + Math.cos(angle) * radius, turn((float) eye[3], (float) last[3], k), mix(eye[4], last[4], k) + lift * 1.5 * rise};
    }

    /**
     * The hour of the scene, chosen so that little is left to make up afterwards: the real one by day,
     * an early morning the server is about to reach, or a late afternoon before the night.
     */
    static double sceneHour(long server) {
        if (server >= 500 && server <= 10500) return -1;
        return server > 22500 || server < 500 ? 1000 : 10000;
    }

    /**
     * The next hour to show on the way to the server's: gathers speed, never passes "fastest" per tick
     * and slows down as it arrives. Waits if the server is the one behind. -1 = arrived.
     */
    static double clock(double shown, long server, int tick, double fastest) {
        double left = ((server - shown) % 24000 + 24000) % 24000;
        if (left <= 3) return -1;
        if (left > 18000) return shown;
        double step = Math.max(Math.min(2, fastest), Math.min(fastest * ease(tick / 100.0), left * 0.02));
        return (shown + Math.min(step, left)) % 24000;
    }

    // ---- The walk ------------------------------------------------------------------------------

    /** A curve through every mark, one sample about every quarter block. */
    static List<double[]> curve(List<double[]> marks) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i + 1 < marks.size(); i++) {
            double[] p0 = marks.get(Math.max(0, i - 1)), p1 = marks.get(i), p2 = marks.get(i + 1),
                p3 = marks.get(Math.min(marks.size() - 1, i + 2));
            int steps = Math.max(1, (int) Math.ceil(flat(p1, p2) * 4));
            // Never faster through a mark than the stretch is long: a short one after a long one would overshoot and turn back.
            double in = Math.min(1, 2 * flat(p1, p2) / Math.max(1e-6, flat(p0, p2))), on = Math.min(1, 2 * flat(p1, p2) / Math.max(1e-6, flat(p1, p3)));
            for (int n = 0; n < steps; n++) {
                double t = n / (double) steps, t2 = t * t, t3 = t2 * t;
                double[] q = new double[3];
                for (int k = 0; k < 3; k++) {
                    double a = (p2[k] - p0[k]) / 2 * in, b = (p3[k] - p1[k]) / 2 * on;
                    q[k] = p1[k] + a * t + (3 * (p2[k] - p1[k]) - 2 * a - b) * t2 + (a + b - 2 * (p2[k] - p1[k])) * t3;
                }
                out.add(q);
            }
        }
        out.add(marks.getLast().clone());
        return out;
    }

    /** The same marks with their yaw going on from one to the next the short way round, so that it can be drawn as a curve. */
    static List<double[]> unwind(List<double[]> marks) {
        List<double[]> out = new ArrayList<>();
        for (double[] q : marks) {
            double[] c = q.clone();
            if (!out.isEmpty()) c[3] = out.getLast()[3] + Math.IEEEremainder(q[3] - out.getLast()[3], 360);
            out.add(c);
        }
        return out;
    }

    /**
     * A camera's place on its way through the marks (x y z yaw pitch), t from 0 to 1. Every mark is met exactly, without
     * corners and without swinging past it. Stretches take as long as they are, in blocks or in turn.
     */
    static double[] glide(List<double[]> marks, double t) {
        int n = marks.size();
        if (n == 1) return marks.getFirst().clone();
        double[] at = new double[n];
        for (int i = 1; i < n; i++) {
            double[] p = marks.get(i - 1), q = marks.get(i);
            double blocks = Math.sqrt((q[0] - p[0]) * (q[0] - p[0]) + (q[1] - p[1]) * (q[1] - p[1]) + (q[2] - p[2]) * (q[2] - p[2]));
            at[i] = at[i - 1] + Math.max(0.01, Math.max(blocks, Math.hypot(q[3] - p[3], q[4] - p[4]) / 12));
        }
        double u = Math.clamp(t, 0, 1) * at[n - 1];
        int i = 0;
        while (i < n - 2 && u > at[i + 1]) i++;
        double h = at[i + 1] - at[i], k = (u - at[i]) / h, k2 = k * k, k3 = k2 * k;
        double[] out = new double[5];
        for (int c = 0; c < 5; c++) {
            out[c] = (2 * k3 - 3 * k2 + 1) * marks.get(i)[c] + (k3 - 2 * k2 + k) * h * slope(marks, at, i, c)
                + (3 * k2 - 2 * k3) * marks.get(i + 1)[c] + (k3 - k2) * h * slope(marks, at, i + 1, c);
        }
        return out;
    }

    private static double slope(List<double[]> marks, double[] at, int i, int c) {
        int n = marks.size();
        double in = i == 0 ? 0 : (marks.get(i)[c] - marks.get(i - 1)[c]) / (at[i] - at[i - 1]), on = i == n - 1 ? 0 : (marks.get(i + 1)[c] - marks.get(i)[c]) / (at[i + 1] - at[i]);
        if (i == 0) return on;
        if (i == n - 1) return in;
        // Flat at a turning point; otherwise between both sides, never so steep that it overshoots.
        if (in * on <= 0) return 0;
        double a = at[i] - at[i - 1], b = at[i + 1] - at[i];
        return 3 * (a + b) / ((2 * b + a) / in + (b + 2 * a) / on);
    }

    /** Turns the steps of the ground into slopes; both ends stay where they are. */
    static void soften(List<double[]> path, int reach) {
        double[] y = new double[path.size()];
        for (int i = 0; i < y.length; i++) {
            int r = Math.min(reach, Math.min(i, y.length - 1 - i));
            double sum = 0;
            for (int j = i - r; j <= i + r; j++) sum += path.get(j)[1];
            y[i] = sum / (2 * r + 1);
        }
        for (int i = 0; i < y.length; i++) path.get(i)[1] = y[i];
    }

    /** Lifts each point to the highest ground around it, so that whoever runs here clears the steps. */
    static void hop(List<double[]> path, int reach) {
        double[] y = new double[path.size()];
        for (int i = 0; i < y.length; i++) {
            y[i] = path.get(i)[1];
            for (int j = Math.max(0, i - reach); j <= Math.min(y.length - 1, i + reach); j++) y[i] = Math.max(y[i], path.get(j)[1]);
        }
        for (int i = 0; i < y.length; i++) path.get(i)[1] = y[i];
    }

    /** How far the otter has run on its way: sets off fast, tires early and is overtaken just before the end. */
    static double scamper(double t, double from, double to) {
        t = Math.clamp(t, 0, 1);
        double up = 0.12, down = 0.6, v = 1 / (down - up / 2 + (1 - down) / 2), a = t / up, b = (1 - t) / (1 - down);
        double done = t < up ? v * up * a * a * a * (1 - a / 2) : t < down ? v * (t - up / 2) : 1 - v * (1 - down) * b * b * b * (1 - b / 2);
        return mix(from, to, done);
    }

    private static double[] beside(double[] q, double yaw, double ahead, double left) {
        double r = Math.toRadians(yaw);
        return new double[]{q[0] - Math.sin(r) * ahead + Math.cos(r) * left, q[1], q[2] + Math.cos(r) * ahead + Math.sin(r) * left};
    }

    /** A line beside the path, not quite straight. Negative = on the right. */
    static List<double[]> lane(List<double[]> path, List<double[]> headings, double side) {
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < path.size(); i++) out.add(beside(path.get(i), headings.get(i)[0], 0, side + 0.25 * Math.sin(i * 0.09)));
        return out;
    }

    /** Where the otter stops to look at them: in front of the first look, a little to its side. */
    static double[] spot(double[] start, double yaw, double side, double ahead) {
        return beside(start, yaw, ahead, side * 0.45);
    }

    /** From out of the picture to that spot, and round into the lane. */
    static List<double[]> entrance(List<double[]> lane, double[] start, double yaw, double side, double ahead) {
        int join = Math.min(lane.size() - 1, (int) ((ahead + 4) * 4));
        List<double[]> out = curve(List.of(beside(start, yaw, 0.6, side * 4.6), beside(start, yaw, 2, side * 3),
            spot(start, yaw, side, ahead), lane.get(join).clone(), lane.get(Math.min(lane.size() - 1, join + 8)).clone()));
        for (int i = join + 9; i < lane.size(); i++) out.add(lane.get(i).clone());
        return out;
    }

    /** The distance along the path of its point closest to this one. */
    static double nearest(List<double[]> path, double[] q) {
        double best = Double.MAX_VALUE, at = 0, far = 0;
        for (int i = 0; i < path.size(); i++) {
            if (i > 0) far += flat(path.get(i - 1), path.get(i));
            if (flat(path.get(i), q) < best) {
                best = flat(path.get(i), q);
                at = far;
            }
        }
        return at;
    }

    static double length(List<double[]> path) {
        double d = 0;
        for (int i = 1; i < path.size(); i++) d += flat(path.get(i - 1), path.get(i));
        return d;
    }

    /** The point at this distance from the start. */
    static double[] at(List<double[]> path, double distance) {
        for (int i = 1; i < path.size(); i++) {
            double[] p = path.get(i - 1), q = path.get(i);
            double d = flat(p, q);
            if (distance <= d && d > 0) {
                double t = Math.max(0, distance / d);
                return new double[]{mix(p[0], q[0], t), mix(p[1], q[1], t), mix(p[2], q[2], t)};
            }
            distance -= d;
        }
        return path.getLast().clone();
    }

    /** Share of the walk done: sets off gently, keeps one pace, slows down to a stop. */
    static double pace(double t) {
        t = Math.clamp(t, 0, 1);
        if (t > 0.5) return 1 - pace(1 - t);
        double r = 0.25, v = 1 / (1 - r), u = t / r;
        // The speed itself follows a smooth step, so setting off and stopping have no jolt.
        return t < r ? v * r * u * u * u * (1 - u / 2) : v * (t - r / 2);
    }

    /** Yaw (unwrapped) and pitch at each point of the path: a few blocks ahead, averaged so that bends turn evenly. */
    static List<double[]> headings(List<double[]> path) {
        List<double[]> raw = new ArrayList<>();
        int n = path.size(), ahead = 16;
        for (int i = 0; i < n; i++) {
            double[] p = path.get(Math.max(0, Math.min(i, n - 1 - ahead))), q = path.get(Math.min(n - 1, i + ahead));
            double dx = q[0] - p[0], dz = q[2] - p[2], yaw = yaw(dx, dz);
            if (i > 0) yaw = turn((float) raw.getLast()[0], (float) yaw, 1);
            raw.add(new double[]{yaw, Math.clamp(-Math.toDegrees(Math.atan2(q[1] - p[1], Math.max(0.5, Math.hypot(dx, dz)))) * 0.5, -20, 20)});
        }
        for (int pass = 0; pass < 3; pass++) {
            List<double[]> next = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int from = Math.max(0, i - 8), to = Math.min(n - 1, i + 8);
                double yaw = 0, pitch = 0;
                for (int j = from; j <= to; j++) {
                    yaw += raw.get(j)[0];
                    pitch += raw.get(j)[1];
                }
                next.add(new double[]{yaw / (to - from + 1), pitch / (to - from + 1)});
            }
            raw = next;
        }
        return raw;
    }

    /** The camera at this share of the time: x, ground y, z, yaw, pitch. Starts with the view of A and ends with that of B. */
    static double[] walk(List<double[]> path, List<double[]> headings, double t, float yawA, float pitchA, float yawB, float pitchB, double bob) {
        double length = length(path), share = pace(t), done = share * length, left = done;
        int i = 1;
        while (i < path.size() - 1 && left > flat(path.get(i - 1), path.get(i))) left -= flat(path.get(i - 1), path.get(i++));
        double d = flat(path.get(i - 1), path.get(i)), k = d > 0 ? Math.clamp(left / d, 0, 1) : 1;
        double[] p = path.get(i - 1), q = path.get(i), h = headings.get(i - 1), g = headings.get(i);
        double in = ease(share / 0.3), out = ease((share - 0.6) / 0.4);
        float yaw = turn(turn(yawA, (float) mix(h[0], g[0], k), in), yawB, out);
        float pitch = turn(turn(pitchA, (float) mix(h[1], g[1], k), in), pitchB, out);
        // Rounded at the bottom of each step, and none near the ends.
        double sway = bob * (1 - Math.cos(done * 2.6)) * ease(Math.min(done, length - done) / 3);
        return new double[]{mix(p[0], q[0], k), mix(p[1], q[1], k) + sway, mix(p[2], q[2], k), yaw, pitch};
    }

    /**
     * The camera while the otter is there: lower and turned towards it, almost fully while it says hello and part of the
     * way once it leads. Gone before the camera passes it, so that the look goes back to the path on its own.
     */
    static double[] follow(double[] eye, double[] otter, double share, double in, double turn, double crouch) {
        double k = in * (1 - ease((share - 0.42) / 0.3)), much = mix(0.8, turn, ease(share / 0.2)) * k;
        double y = eye[1] - crouch * k, dx = otter[0] - eye[0], dz = otter[2] - eye[2];
        return new double[]{eye[0], y, eye[2], turn((float) eye[3], yaw(dx, dz), much),
            mix(eye[4], Math.toDegrees(Math.atan2(y - otter[1], Math.hypot(dx, dz))), much)};
    }

    /** The next moment to show: one tick later, drifting towards the real time instead of copying its irregularities. */
    static double steady(double shown, double real) {
        double off = real - shown - 0.05;
        return Math.abs(off) > 0.5 ? real : shown + 0.05 + Math.clamp(off * 0.1, -0.02, 0.03);
    }

    static float yaw(double dx, double dz) {
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    static double flat(double[] p, double[] q) {
        return Math.hypot(p[0] - q[0], p[2] - q[2]);
    }
}
