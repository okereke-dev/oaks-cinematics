package oaks;

public class RouteTest {
    private static int checks;

    private static void check(boolean ok) {
        checks++;
        if (!ok) throw new AssertionError("check " + checks);
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < 1e-6;
    }

    public static void main(String[] args) {
        check(!Route.ready(0));
        // Never faster than the scene allows, and even at the slowest allowed there in time, with the server's hour moving on
        for (int tick = 0; tick < 300; tick++) {
            double moved = Route.clock(10000, 18000, tick, 3) - 10000;
            check(moved >= 0 && moved <= 3);
        }
        for (long begin = 10501; begin < 24500; begin += 250) {
            double shown = Route.sceneHour(begin % 24000);
            int tick = 0;
            while (shown >= 0 && tick < 12000) {
                double next = Route.clock(shown, (begin + tick) % 24000, tick, 3);
                // Only there once it really is
                check(next >= 0 || ((begin + tick - shown) % 24000 + 24000) % 24000 <= 3);
                shown = next;
                tick++;
            }
            check(tick < 11000);
        }
        check(!Route.ready(99.9));
        check(Route.ready(100));
        check(Route.ready(512 * 512));
        check(!Route.ready(513 * 513));
        check(near(Route.ease(0), 0) && near(Route.ease(1), 1) && near(Route.ease(0.5), 0.5) && near(Route.ease(3), 1));
        // Angles take the short way round
        check(near(Route.turn(170, -170, 0.5), 180));
        check(near(Route.turn(-170, 170, 1), -190));
        check(near(Route.turn(0, 90, 0.5), 45));
        // The camera starts and ends in the player's eyes, and never jumps
        double[] wide = {9, 4, 2.5, 10};
        for (double v : Route.camera(0, 100, 140, 50, wide)) check(near(v, 0));
        for (double v : Route.camera(290, 100, 140, 50, wide)) check(near(v, 0));
        check(near(Route.camera(150, 100, 140, 50, wide)[0], 9));
        double[] last = Route.camera(0, 100, 140, 50, wide);
        for (int t = 1; t <= 290; t++) {
            double[] c = Route.camera(t, 100, 140, 50, wide);
            check(Math.hypot(Math.hypot(c[0] - last[0], c[1] - last[1]), c[2] - last[2]) < 0.45);
            last = c;
        }
        // The shot around the player: from their eyes to the exact frame, then on without jolts and with them in place
        double[] eyes = {88.5, 127.62, 29.5, 157.3, 17.8}, end = {96.45375, 130.36293, 32.30814, 154.83653, 9.300019};
        double[] in = Route.arc(eyes, end, 0, -0.5, 2, 3, 1, 100), there = Route.arc(eyes, end, 1, 0, 2, 3, 1, 100);
        for (int k = 0; k < 5; k++) {
            check(Math.abs(Math.IEEEremainder(in[k] - eyes[k], 360)) < 1e-4);
            check(Math.abs(Math.IEEEremainder(there[k] - end[k], 360)) < 1e-4);
        }
        double[] frame = end;
        double[] was = null, pace = null;
        for (double t = 10.5; t <= 29.6; t += 0.05) {
            double k = t < 26 ? Route.land((t - 10.5) / 5.5) : 1 - Route.ease((t - 26) / 3.5);
            double[] c = Route.arc(eyes, end, k, (t - 16) / 10, t < 16 ? 2 : 0, 3, 1, 100);
            if (was != null) {
                double[] v = new double[5];
                for (int n = 0; n < 5; n++) {
                    v[n] = Math.IEEEremainder(c[n] - was[n], 360);
                    if (pace != null) check(Math.abs(v[n] - pace[n]) < (n < 3 ? 0.02 : 0.06));
                }
                pace = v;
                check(Math.hypot(v[0], v[2]) < 0.3);
                if (t > 16.1 && t < 25.9) check(Math.hypot(v[0], v[2]) > 0.001);
            }
            was = c;
            if (t > 16 && t < 26) {
                double off = Math.IEEEremainder(Route.yaw(88.5 - c[0], 29.5 - c[2]) - c[3], 360);
                double first = Math.IEEEremainder(Route.yaw(88.5 - end[0], 29.5 - end[2]) - end[3], 360);
                check(Math.abs(off - first) < 0.05);
            }
        }
        // The real hour by day; otherwise the shown hour catches up smoothly while the server runs on
        check(Route.sceneHour(6000) == -1 && Route.sceneHour(18000) == 10000 && Route.sceneHour(23500) == 1000);
        for (long begin : new long[]{10600, 13000, 18000, 22500, 23000, 0, 400}) {
            double shown = Route.sceneHour(begin), before = 0;
            long server = begin;
            int ticks = 0;
            while (shown >= 0 && ticks < 6000) {
                double next = Route.clock(shown, server % 24000, ticks++, 6);
                if (next < 0) break;
                double step = ((next - shown) % 24000 + 24000) % 24000;
                check(step <= 6.001 && (step <= before + 2.01));
                before = step;
                shown = next;
                server++;
            }
            check(ticks < 3000);
        }
        // Saved points name their world in either format
        check("oakvale".equals(Route.world(java.util.Map.of("world", "oakvale", "x", 1))));
        check("minecraft:oakvale".equals(Route.world(java.util.Map.of("world_key", "minecraft:oakvale", "x", 1))));
        check(Route.world(java.util.Map.of("x", 1)) == null);
        // The walk passes by every mark, keeps its ends and never jumps
        var marks = java.util.List.of(new double[]{0, 70, 0}, new double[]{10, 72, 5}, new double[]{20, 71, -3}, new double[]{40, 75, 0});
        var path = Route.curve(marks);
        for (double[] m : marks) check(path.stream().anyMatch(q -> near(q[0], m[0]) && near(q[1], m[1]) && near(q[2], m[2])));
        for (int i = 1; i < path.size(); i++) check(Math.hypot(path.get(i)[0] - path.get(i - 1)[0], path.get(i)[2] - path.get(i - 1)[2]) < 0.6);
        Route.soften(path, 6);
        check(near(path.getFirst()[1], 70) && near(path.getLast()[1], 75));
        check(near(Route.at(path, 0)[0], 0) && near(Route.at(path, 999)[0], 40));
        check(near(Route.pace(0), 0) && near(Route.pace(1), 1) && near(Route.pace(0.5), 0.5) && near(Route.pace(-1), 0));
        for (int i = 1; i <= 100; i++) check(Route.pace(i / 100.0) > Route.pace((i - 1) / 100.0));
        // What the client draws: the walk turns and moves without jolts, through uneven server ticks
        var hill = Route.curve(java.util.List.of(new double[]{72.5, 118, 60.5}, new double[]{79.5, 120, 54.5},
            new double[]{87.26, 125, 48.57}, new double[]{88.33, 126, 29.41}));
        for (int i = 1; i < hill.size() - 1; i++) hill.get(i)[1] = Math.ceil(hill.get(i)[1]);
        for (int i = 0; i < 4; i++) Route.soften(hill, 8);
        var headings = Route.headings(hill);
        double time = 0, real = 0;
        double[] seen = null, speed = null;
        for (int tick = 1; tick < 260; tick++) {
            real = tick * 0.05 + (tick % 3 - 1) * 0.012;
            double next = Route.steady(time, real);
            check(next > time && Math.abs(next - real) < 0.05);
            time = next;
            double[] to = Route.walk(hill, headings, (time + 0.15 - 1.5) / 9, -130, 0, 170.1f, 17.8f, 0.03);
            to[3] = (to[3] + 360) % 360;
            if (seen == null) seen = to.clone();
            double[] moved = new double[5];
            for (int k = 0; k < 5; k++) {
                moved[k] = (to[k] - seen[k]) / Route.GLIDE;
                seen[k] += moved[k];
                if (speed != null) check(Math.abs(moved[k] - speed[k]) < (k < 3 ? 0.03 : 0.4));
            }
            speed = moved;
        }
        check(Math.abs(seen[0] - 88.33) < 0.01 && Math.abs(seen[2] - 29.41) < 0.01 && Math.abs(seen[3] - 170.1) < 0.1 && Math.abs(seen[4] - 17.8) < 0.1);
        check(Route.steady(3, 9) == 9);
        // The otter comes in, looks at them, leads and is left behind, and the camera follows without jolts
        for (double[] plan : new double[][]{{2.9, 12.6, 7.8, 7.4, 11.8, 16.1}, {2.7, 10.9, 6.9, 6.4, 10.1, 14}}) {
            double from = plan[0], until = plan[1], ends = plan[2], leave = plan[3], pan = plan[4], rise = plan[5], goes = from - 0.3, stops = goes - 1.1, comes = stops - 1.1;
            var way = Route.curve(java.util.List.of(new double[]{76.27, 119, 57.22}, new double[]{79.5, 120, 54.5},
                new double[]{87.26, 125, 48.57}, new double[]{89.5, 126, 31.9}, new double[]{89, 126, 30.7}, new double[]{88.5, 126, 29.5}));
            // They end up facing the town: straight on, and never back again
            double all = Route.length(way);
            for (double left = 1.1; left > 0.05; left -= 0.1) {
                double[] p = Route.at(way, all - left), q = Route.at(way, all - left + 0.05);
                check(Math.abs(Math.IEEEremainder(Route.yaw(q[0] - p[0], q[2] - p[2]) - 157.3, 360)) < 3);
            }
            for (int i = 0; i < 6; i++) Route.soften(way, 8);
            var look = Route.headings(way);
            var lane = Route.lane(way, look, 2);
            var track = Route.entrance(lane, way.getFirst(), look.getFirst()[0], 1, 3.2);
            double length = Route.length(way), whole = Route.pace((ends - from) / (until - from)),
                runs = Route.nearest(track, Route.at(way, whole * length)) - 1.5, spot = Route.nearest(track, Route.spot(way.getFirst(), look.getFirst()[0], 1, 3.2));
            check(spot > 3 && spot < 6);
            double[] view = null, rate = null;
            double leaves = -1, before = 0, comesIn = -1, walked = 0;
            for (double at = 0; at <= rise + 0.5; at += 0.05) {
                double far = at < goes ? spot * Route.pace((at - comes) / (stops - comes)) : Route.scamper((at - goes) / (ends - goes), spot, runs);
                check(far >= before - 1e-9 && far - before < 0.4);
                before = far;
                double t = (at - from) / (until - from);
                double[] q = Route.walk(way, look, t, -131, 0, 157.3f, 17.8f, 0.03), o = Route.at(track, far);
                q[1] += 1.62;
                double[] watched = Route.at(track, Math.max(far, spot)).clone();
                watched[1] += 0.5;
                q = Route.follow(q, watched, Route.pace(t) / whole, Route.ease((at - 0.3) / 1.3), 0.5, 0.5);
                // Out of their eyes while they walk: they come in from the edge, walk on in the picture and stay in it
                double[] body = q;
                if (at >= leave) {
                    double g = Route.ease((at - leave) / 3), k = Route.land((at - pan) / (rise - pan));
                    q = Route.trail(q, eyes, frame, g, k, (at - rise) / 10, at < rise ? 2 : 0, 3, 1, 125, 3.5, 27, 1.5);
                    double apart = Math.sqrt(Math.pow(q[0] - body[0], 2) + Math.pow(q[1] - body[1], 2) + Math.pow(q[2] - body[2], 2));
                    double side = Math.abs(Math.IEEEremainder(Route.yaw(body[0] - q[0], body[2] - q[2]) - q[3], 360));
                    double half = Math.toDegrees(Math.atan2(0.45, apart));
                    if (apart > 1.18 && apart < 1.6) check(side - half > 68.5);
                    if (comesIn < 0 && apart > 1.18 && side < 51) {
                        comesIn = at;
                        walked = (1 - Route.pace(t)) * length;
                    }
                    check(comesIn < 0 || side < 51);
                    if (Math.abs(at - rise) < 0.01) for (int n = 0; n < 5; n++) check(Math.abs(Math.IEEEremainder(q[n] - frame[n], 360)) < 0.06);
                }
                // Once behind it is taken away.
                if (leaves > 0 && at > leaves + 1) o = null;
                double away = o == null ? 180 : Math.IEEEremainder(Route.yaw(o[0] - q[0], o[2] - q[2]) - q[3], 360);
                if (at <= comes) check(Math.abs(away) > 65);
                if (at > stops && at < goes) check(Math.abs(away) < 15);
                if (Math.abs(away) > 51 && leaves < 0 && at > goes) leaves = at;
                check(leaves < 0 || Math.abs(away) > 51);
                if (view != null) {
                    double[] v = new double[5];
                    for (int n = 0; n < 5; n++) {
                        v[n] = Math.IEEEremainder(q[n] - view[n], 360);
                        if (rate != null) check(Math.abs(v[n] - rate[n]) / Route.GLIDE < (n < 3 ? 0.025 : 0.15));
                    }
                    rate = v;
                }
                view = q;
            }
            System.out.printf("otter: in at %.1f, looks from %.1f to %.1f, out of the picture at %.1f; the player in it from %.1f with %.1f blocks to go%n", comes, stops, goes, leaves, comesIn, walked);
            check(leaves > 5 && leaves < leave + 0.3 && comesIn > leaves && walked > 7);
        }
        for (int i = 1; i <= 200; i++) check(Route.scamper(i / 200.0, 4, 35) > Route.scamper(i / 200.0 - 0.005, 4, 35));
        check(near(Route.scamper(0, 4, 35), 4) && near(Route.scamper(1, 4, 35), 35));
        check(near(Route.yaw(0, 1), 0) && near(Route.yaw(-1, 0), 90));
        System.out.println(checks + " route checks passed");
    }
}
