package oaks;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** /cutscene: making scenes in game, trying them out and showing them. */
final class Commands {
    private static final List<String> PLACES = List.of("start", "lookout", "frame", "end", "player");
    private static final List<String> ALL = List.of("list", "info", "check", "play", "stop", "send", "join", "new", "copy", "mark", "unmark", "camera", "step", "undo", "first-join", "forget", "reload");

    private final Show show;

    Commands(Show show) {
        this.show = show;
    }

    static void note(CommandSender to, String text) {
        to.sendMessage(Component.text("\uF38F ", TextColor.color(0xF3C93F)).append(Component.text(text, TextColor.color(0x8FD16A))));
    }

    boolean run(CommandSender sender, String[] args) {
        if (args.length == 0 || !sender.hasPermission(Show.PERM)) return false;
        String verb = args[0].toLowerCase(Locale.ROOT);
        switch (verb) {
            case "list" -> {
                String first = show.library.first();
                for (String id : show.library.ids()) {
                    Scene scene = show.library.get(id);
                    int wrong = scene.check().size();
                    note(sender, id + " \u00b7 " + (scene.walk() ? "walk" : "shots") + " \u00b7 " + (wrong == 0 ? "ready" : wrong + " to fix") + (id.equals(first) ? " \u00b7 new players see it" : ""));
                }
                return true;
            }
            case "reload" -> {
                // Cinematics has loaded the code again and with it every scene.
                for (String line : show.library.trouble) note(sender, line);
                note(sender, show.library.ids().size() + " scenes loaded \u00b7 version " + show.library.builtin("plugin.yml").getString("version"));
                return true;
            }
            case "stop" -> {
                Player p = args.length > 1 ? show.plugin.getServer().getPlayerExact(args[1]) : sender instanceof Player me ? me : null;
                if (p == null) return false;
                show.armed.remove(p.getUniqueId());
                if (show.playing(p)) show.end(p);
                show.quiet(p);
                note(sender, "Stopped for " + p.getName() + ".");
                return true;
            }
            case "forget" -> {
                Player p = args.length == 2 ? show.plugin.getServer().getPlayerExact(args[1]) : null;
                if (p == null) return false;
                show.forget(p);
                note(sender, p.getName() + " counts as having seen no scene.");
                return true;
            }
            case "first-join" -> {
                if (args.length != 2) return false;
                String id = args[1].equals("off") ? "" : args[1];
                if (!id.isEmpty() && !ready(sender, id)) return true;
                if (!id.isEmpty() && !show.library.get(id).walk()) {
                    note(sender, "Only a scene of kind walk can be the first thing a new player sees.");
                    return true;
                }
                try {
                    show.library.first(id);
                } catch (IOException e) {
                    note(sender, "Could not save config.yml: " + e.getMessage());
                }
                show.doors();
                note(sender, id.isEmpty() ? "New players start at the normal spawn." : "New players start with " + id + ".");
                return true;
            }
            default -> { }
        }
        if (args.length < 2) return false;
        String id = args[1].toLowerCase(Locale.ROOT);
        if (verb.equals("send")) {
            // /cutscene send <player> <scene>, also from the console. Respects "once".
            Player p = show.plugin.getServer().getPlayerExact(args[1]);
            if (args.length != 3 || p == null) return false;
            if (!ready(sender, args[2])) return true;
            note(sender, show.play(p, args[2], null) ? "Showing " + args[2] + " to " + p.getName() + "." : "Not now: they are in a scene, or have seen it and it is shown only once.");
            return true;
        }
        if (verb.equals("new") || verb.equals("copy")) {
            String name = verb.equals("new") ? id : args.length == 3 ? args[2].toLowerCase(Locale.ROOT) : "";
            Scene from = verb.equals("copy") ? known(sender, id) : null;
            if (verb.equals("copy") && from == null) return true;
            if (!name.matches(Library.ID)) return false;
            if (show.library.exists(name)) note(sender, "There is a scene named " + name + " already.");
            else if (show.library.make(name, from) == null) note(sender, "Could not write it; see the log.");
            else note(sender, from == null ? "Made " + name + ". Stand where the camera should be and use /cutscene camera " + name + ", at least twice; then /cutscene play " + name + "." : "Copied " + id + " to " + name + ".");
            show.doors();
            return true;
        }
        Scene scene = known(sender, id);
        if (scene == null) return true;
        switch (verb) {
            case "info" -> {
                for (String key : PLACES) if (scene.points.contains(key)) place(sender, key, scene.point(key));
                int n = 0;
                for (Location l : scene.cameras()) place(sender, "camera " + ++n, l);
                if (scene.walk()) note(sender, "steps in between: " + scene.points.getStringList("steps").size());
                report(sender, scene);
                return true;
            }
            case "check" -> {
                report(sender, scene);
                return true;
            }
            default -> { }
        }
        if (!(sender instanceof Player p)) return false;
        switch (verb) {
            case "play" -> {
                double from = args.length > 2 ? Shots.number(args[2], -1) : 0;
                if (from < 0) return false;
                if (!ready(p, id)) return true;
                if (show.playing(p)) show.end(p);
                String why = show.start(p, scene, from, null);
                if (why != null) note(p, "Cannot start: " + why + ".");
            }
            case "join" -> {
                if (!ready(p, id)) return true;
                if (!scene.walk()) {
                    note(p, "Only a scene of kind walk can start at a login.");
                    return true;
                }
                show.armed.put(p.getUniqueId(), id);
                note(p, "Your next login starts with " + id + ". Cancel with /cutscene stop.");
            }
            case "mark", "unmark" -> {
                if (args.length != 3 || !PLACES.contains(args[2])) return false;
                if (show.playing(p)) show.end(p);
                Location at = p.getLocation();
                if (verb.equals("mark") && !args[2].equals("frame") && !args[2].equals("player") && !Show.standing(at)) {
                    note(p, "Stand on clear, solid ground first.");
                    return true;
                }
                Scene owner = scene.owner(args[2]);
                if (verb.equals("mark")) owner.mark(args[2], at);
                else owner.own.set(args[2], null);
                if (save(p, owner)) note(p, (verb.equals("mark") ? "Marked " : "Removed ") + args[2] + " of " + owner.id + (verb.equals("mark") ? " here, with your view." : "."));
                report(p, show.library.get(id));
            }
            case "camera", "step" -> {
                if (show.playing(p)) show.end(p);
                if (verb.equals("step") != scene.walk()) {
                    note(p, scene.walk() ? "This one walks: use /cutscene step, and mark frame for the camera." : "This one has no walk: use /cutscene camera.");
                    return true;
                }
                String key = verb.equals("step") ? "steps" : "cameras";
                Scene owner = scene.owner(key);
                List<String> lines = new ArrayList<>(owner.own.getStringList(key));
                Location l = p.getLocation();
                lines.add(verb.equals("step") ? String.format(Locale.ROOT, "%.2f %.2f %.2f", l.getX(), l.getY(), l.getZ()) : Scene.line(p.getEyeLocation()));
                owner.own.set(key, lines);
                if (save(p, owner)) note(p, (verb.equals("step") ? "Step " : "Camera point ") + lines.size() + " of " + owner.id + " is here" + (verb.equals("step") ? "." : ", with your view."));
            }
            case "undo" -> {
                String key = scene.walk() ? "steps" : "cameras";
                Scene owner = scene.owner(key);
                List<String> lines = new ArrayList<>(owner.own.getStringList(key));
                if (lines.isEmpty()) {
                    note(p, "Nothing to remove.");
                    return true;
                }
                lines.removeLast();
                owner.own.set(key, lines);
                if (save(p, owner)) note(p, "Removed the last one; " + lines.size() + " left.");
            }
            default -> { return false; }
        }
        return true;
    }

    private Scene known(CommandSender to, String id) {
        Scene scene = show.library.get(id);
        if (scene == null) note(to, "There is no scene named " + id + ". /cutscene list");
        return scene;
    }

    private boolean ready(CommandSender to, String id) {
        Scene scene = known(to, id);
        if (scene == null) return false;
        if (scene.check().isEmpty()) return true;
        report(to, scene);
        return false;
    }

    private static void report(CommandSender to, Scene scene) {
        List<String> wrong = scene.check();
        note(to, scene.id + (wrong.isEmpty() ? " is ready." : " needs this first:"));
        for (String line : wrong) note(to, "- " + line);
    }

    private boolean save(CommandSender to, Scene scene) {
        try {
            scene.save();
        } catch (IOException e) {
            note(to, "Could not save the points: " + e.getMessage());
            return false;
        }
        show.load();
        return true;
    }

    private static void place(CommandSender to, String name, Location l) {
        note(to, name + " \u00b7 " + (l == null ? "its world is not loaded" : String.format(Locale.ROOT, "%s %.1f %.1f %.1f \u00b7 yaw %.1f pitch %.1f",
            l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch())));
    }

    List<String> complete(CommandSender sender, String[] args) {
        if (!sender.hasPermission(Show.PERM)) return List.of();
        List<String> all = switch (args.length) {
            case 1 -> ALL;
            case 2 -> switch (args[0]) {
                case "send", "stop", "forget" -> null;
                case "first-join" -> with(show.library.ids(), "off");
                case "list", "reload", "new" -> List.of();
                default -> show.library.ids();
            };
            case 3 -> switch (args[0]) {
                case "mark", "unmark" -> PLACES;
                case "send" -> show.library.ids();
                default -> List.of();
            };
            default -> List.of();
        };
        // Null lets the server offer the players' names.
        return all == null ? null : all.stream().filter(s -> s.startsWith(args[args.length - 1].toLowerCase(Locale.ROOT))).toList();
    }

    private static List<String> with(List<String> ids, String more) {
        List<String> all = new ArrayList<>(ids);
        all.add(more);
        return all;
    }
}
