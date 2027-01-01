package oaks;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.SoundCategory;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The otter that runs beside the camera. Seven item displays with the parts of ModelEngine's model, which the
 * pack already has, posed here: it needs no mob, and only the one who watches ever gets it.
 */
final class Otter {
    private static final List<String> PARTS = List.of("body", "tail", "head", "front_leg_left", "front_leg_right", "back_leg_left", "back_leg_right");
    /** Above the ground, so that its light is that of the air. */
    private static final double RAISED = 0.5;
    /** Blocks it covers in one cycle of its gallop. */
    private static final double STRIDE = 2.3;

    /** sample, part, {x y z qx qy qz qw}. */
    private final float[][][] walk = new float[24][PARTS.size()][], idle = new float[30][PARTS.size()][];
    final List<ItemDisplay> parts = new ArrayList<>();
    /** x, ground y, z along its way, as long as the camera's path. */
    private final List<double[]> track;
    private final double spot, end, length, comes, stops, goes, until;
    private double run, last = -1;
    private int trod, said;

    /** spot and end = how far along its way it stops to look at them and has run in all; the rest are seconds of the song. */
    Otter(List<double[]> track, Location near, double spot, double end, double from, double until, double hello, java.util.function.Consumer<ItemDisplay> dress) throws IOException {
        this.track = track;
        this.spot = spot;
        this.end = end;
        this.length = Route.length(track);
        // Off a little before the camera, after looking at them for "hello" seconds.
        this.goes = from - 0.3;
        this.stops = goes - hello;
        this.comes = stops - 1.1;
        this.until = until;
        var poses = Otter.class.getResourceAsStream("/otter.txt");
        if (poses == null) throw new IOException("otter.txt is missing");
        try (var in = new BufferedReader(new InputStreamReader(poses, StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                String[] f = line.split(" ");
                float[] pose = new float[7];
                for (int i = 0; i < 7; i++) pose[i] = Float.parseFloat(f[3 + i]);
                (f[0].equals("walk") ? walk : idle)[Integer.parseInt(f[1])][PARTS.indexOf(f[2])] = pose;
            }
        }
        for (String name : PARTS) {
            ItemStack item = ItemStack.of(Material.PAPER);
            item.editMeta(m -> m.setItemModel(new NamespacedKey("modelengine", "nocsy_otter_v2/" + name)));
            parts.add(near.getWorld().spawn(near, ItemDisplay.class, d -> {
                d.setPersistent(false);
                d.setVisibleByDefault(false);
                d.setItemStack(item);
                d.setTeleportDuration(Route.GLIDE);
                d.setViewRange(4);
                if (name.equals("body")) {
                    d.setShadowRadius(0.4f);
                    d.setShadowStrength(0.7f);
                }
                dress.accept(d);
            }));
        }
    }

    /** How far along its way it is at this second. */
    private double far(double at) {
        return at < goes ? spot * Route.pace((at - comes) / (stops - comes)) : Route.scamper((at - goes) / (until - goes), spot, end);
    }

    /** What the camera looks at: the spot where it stops, and from there on the otter. */
    double[] watched(double at) {
        double[] q = Route.at(track, far(Math.max(at, goes)));
        return new double[]{q[0], q[1] + (at < goes ? 0.62 : Route.mix(0.62, 0.45, Route.ease(at - goes))), q[2]};
    }

    void move(double seconds, Location camera) {
        double at = far(seconds), speed = last < 0 ? 0 : Math.max(0, at - last) * 20;
        run += last < 0 ? 0 : Math.max(0, at - last) / STRIDE;
        last = at;
        double[] q = Route.at(track, at), to = Route.at(track, Math.min(length, at + 0.8)), from = Route.at(track, Math.max(0, at - 0.8));
        double dx = to[0] - from[0], dz = to[2] - from[2];
        // Turned to the camera while it says hello.
        double hello = Route.ease((seconds - stops + 0.45) / 0.55) * (1 - Route.ease((seconds - goes + 0.15) / 0.5));
        double cx = camera.getX() - q[0], cy = camera.getY() - q[1] - 0.6, cz = camera.getZ() - q[2];
        float yaw = Route.turn(Route.yaw(dx, dz), Route.yaw(cx, cz), hello);
        Location l = new Location(parts.getFirst().getWorld(), q[0], q[1] + RAISED, q[2], yaw,
            (float) (-Math.toDegrees(Math.atan2(to[1] - from[1], Math.hypot(dx, dz))) * 0.8 * (1 - hello)));
        // Its head up to their eyes, and a curious tilt to one side halfway through.
        double eyes = Route.ease((seconds - comes) / 0.3) * (1 - Route.ease((seconds - goes + 0.15) / 0.4));
        float up = (float) (-Math.atan2(cy, Math.hypot(cx, cz)) * eyes);
        // It already looks at them on its way in, as far as its neck allows.
        float aside = (float) Math.toRadians(Math.clamp(Math.IEEEremainder(Route.yaw(cx, cz) - yaw, 360), -65, 65) * eyes);
        float tilt = (float) (Math.toRadians(16) * Route.ease((seconds - stops - 0.15) / 0.4) * (1 - Route.ease((seconds - goes + 0.3) / 0.35)));
        float pace = (float) Route.ease(speed / 2.5);
        for (int i = 0; i < parts.size(); i++) {
            float[] a = sample(idle, i, seconds / 1.5), b = sample(walk, i, run), pose = blend(a, b, pace);
            Quaternionf turn = new Quaternionf(pose[3], pose[4], pose[5], pose[6]);
            if (PARTS.get(i).equals("head")) turn.premul(new Quaternionf().rotateY(-aside).rotateX(up).rotateZ(tilt));
            ItemDisplay d = parts.get(i);
            d.teleport(l);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(2);
            d.setTransformation(new Transformation(new Vector3f(pose[0], pose[1] - (float) RAISED, pose[2]),
                turn, new Vector3f(1, 1, 1), new Quaternionf()));
        }
    }

    /** Whether it has run and the camera has it behind: nobody can see it go. */
    boolean behind(double seconds, Location camera) {
        if (seconds < goes + 1) return false;
        Location l = parts.getFirst().getLocation();
        return Math.abs(Math.IEEEremainder(Route.yaw(l.getX() - camera.getX(), l.getZ() - camera.getZ()) - camera.getYaw(), 360)) > 105;
    }

    /** The sound of a step on what is there. With the music's category, so that one slider moves both and the balance stays. */
    static void tread(Player p, Location ground, double loud, float pitch) {
        var in = ground.clone().add(0, 0.05, 0).getBlock();
        var on = in.isEmpty() ? in.getRelative(0, -1, 0) : in;
        p.playSound(ground, on.getBlockData().getSoundGroup().getStepSound(), SoundCategory.RECORDS, (float) loud, pitch);
    }

    /** Its steps on whatever it treads, and its voice. They come from where it is, and only to the one who watches. */
    void sound(Player p, double seconds, double steps, List<String> voice) {
        Location l = parts.getFirst().getLocation();
        // Gone before it leaves the picture, so that nobody notices it stay behind.
        double loud = steps * (1 - Route.ease((seconds - until + 2.4) / 1.6));
        int tread = (int) Math.floor(run * 2);
        if (tread != trod && loud > 0.01) {
            tread(p, l.clone().subtract(0, RAISED, 0), loud, tread % 2 == 0 ? 1.35f : 1.5f);
        }
        trod = tread;
        // "sound volume pitch seconds", counted from when it stops to look at them.
        for (; said < voice.size(); said++) {
            String[] f = voice.get(said).trim().split("\\s+");
            if (f.length != 4) continue;
            if (seconds < stops + Double.parseDouble(f[3])) break;
            p.playSound(l, f[0], SoundCategory.RECORDS, Float.parseFloat(f[1]), Float.parseFloat(f[2]));
        }
    }

    void remove() {
        for (ItemDisplay d : parts) d.remove();
        parts.clear();
    }

    private static float[] sample(float[][][] poses, int part, double cycles) {
        double f = (cycles - Math.floor(cycles)) * poses.length;
        int i = (int) f % poses.length;
        return blend(poses[i][part], poses[(i + 1) % poses.length][part], (float) (f - Math.floor(f)));
    }

    private static float[] blend(float[] a, float[] b, float t) {
        float[] out = new float[7];
        float same = a[3] * b[3] + a[4] * b[4] + a[5] * b[5] + a[6] * b[6] < 0 ? -1 : 1, size = 0;
        for (int i = 0; i < 7; i++) {
            out[i] = a[i] + ((i < 3 ? 1 : same) * b[i] - a[i]) * t;
            if (i > 2) size += out[i] * out[i];
        }
        size = (float) Math.sqrt(size);
        for (int i = 3; i < 7; i++) out[i] /= size;
        return out;
    }
}
