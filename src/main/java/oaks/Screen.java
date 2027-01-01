package oaks;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.title.Title;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** What lies over the picture: the black, the eyelids, the film bands, logos and lines. */
final class Screen {
    private static final MiniMessage MINI = MiniMessage.miniMessage();
    /** Where the client gets the black, eyelids and bands. Not the head: cosmetic hats are sent there again and again. */
    private static final EquipmentSlot OVERLAY = EquipmentSlot.LEGS;
    private static final int LIDS = 24, BARS = 92, FADES = 40;
    /** Plain black without the resource pack. */
    private static final ItemStack BLACK = lid(NamespacedKey.minecraft("block/black_concrete"));
    /** Nothing, but told apart from the empty line of someone else's title. */
    static final Component NOTHING = Component.text("\u200C");
    /** White lettering from the pack (tools/logo-entrada.js, logo-nombre.py), by the name a scene calls it: each in pieces, pulled back over the gap between letters. */
    static final Map<String, List<Component>> LOGOS = Map.of(
        "studio", List.of(drawn("\uE010\uE014\uE011\uE014\uE012\uE014"), drawn("\uE013\uE014")),
        "name", List.of(drawn("\uE015\uE014\uE016\uE014\uE017\uE014"), NOTHING));

    private Screen() {}

    /** One of the pack's logos; false without the pack or if there is none of that name. */
    static boolean logo(Player p, Session s, String name, double in, double stay, double out) {
        List<Component> drawn = LOGOS.get(name);
        if (drawn == null || !p.hasResourcePack()) return false;
        show(p, s, drawn.get(0), drawn.get(1), in, stay, out);
        return true;
    }

    static void dark(Player p, Session s) {
        s.dark = true;
        if (s.stage != Session.Stage.RIDE) p.sendEquipmentChange(p, OVERLAY, BLACK);
    }

    static void light(Player p, Session s) {
        s.dark = false;
        s.bar = 0;
        if (s.veil != null) s.veil.bareLegs();
        p.sendEquipmentChange(p, OVERLAY, p.getInventory().getItem(OVERLAY));
    }

    /** The eyelids open in the pack's frames; without the pack the black simply goes. */
    static void blink(Player p, Session s, double now) {
        int frame = (int) (Math.max(0, now) / Math.max(0.1, s.scene.getDouble("wake.open-seconds", 1.6)) * LIDS);
        if (s.scene.getString("wake.style", "eyes").equals("fade")) {
            double k = now / Math.max(0.1, s.scene.getDouble("wake.open-seconds", 1.6));
            if (k >= 1) s.dark = false;
            veiled(p, s, 1 - k);
            return;
        }
        if (frame >= LIDS && banded(p, s)) s.dark = false;
        else if (frame >= LIDS || !p.hasResourcePack()) light(p, s);
        else p.sendEquipmentChange(p, OVERLAY, lid(NamespacedKey.fromString("friendlyoaks:arrival/" + (banded(p, s) ? "film_" : "lid_") + frame)));
    }

    /**
     * A hat whose camera overlay covers the screen. Only the client ever sees it; the real armour is
     * never touched.
     */
    static ItemStack lid(NamespacedKey texture) {
        ItemStack hat = ItemStack.of(Material.LEATHER_HELMET);
        hat.editMeta(m -> {
            var e = m.getEquippable();
            e.setSlot(OVERLAY);
            e.setCameraOverlay(texture);
            m.setEquippable(e);
        });
        return hat;
    }

    /** The film bands are there from the first look on, and slide away as the camera comes back. */
    static void bars(Player p, Session s, double now, double close, double back) {
        if (s.dark || !banded(p, s)) return;
        int bar = (int) Math.round(BARS * (1 - Route.ease((now - close) / (back - 0.1))));
        if (bar <= 0 && s.bar == 0) return;
        // Sent every tick even when it is the same: any update of their inventory would take it off.
        s.bar = bar;
        if (bar <= 0) light(p, s);
        else p.sendEquipmentChange(p, OVERLAY, lid(NamespacedKey.fromString("friendlyoaks:arrival/bar_" + bar)));
    }

    /** Drawn by the pack, so only with it. */
    static boolean banded(Player p, Session s) {
        return p.hasResourcePack() && s.scene.getBoolean("bars", true);
    }

    /** The film bands with the black over everything else: 0 = the bands alone, 1 = all black. */
    static void veiled(Player p, Session s, double k) {
        int frame = (int) Math.round(Math.clamp(k, 0, 1) * FADES);
        s.bar = BARS;
        if (frame >= FADES) p.sendEquipmentChange(p, OVERLAY, BLACK);
        else if (!banded(p, s)) light(p, s);
        else if (frame > 0) p.sendEquipmentChange(p, OVERLAY, lid(NamespacedKey.fromString("friendlyoaks:arrival/fade_" + frame)));
        else p.sendEquipmentChange(p, OVERLAY, lid(NamespacedKey.fromString("friendlyoaks:arrival/bar_" + BARS)));
    }

    static Component text(Player p, Session s, String key) {
        return line(p, s.scene.getString(key));
    }

    /** MiniMessage with their name; nothing for none. */
    static Component line(Player p, Object text) {
        return text == null || text.toString().isEmpty() ? NOTHING : MINI.deserialize(text.toString(), Placeholder.unparsed("player", p.getName()));
    }

    static void title(Player p, Session s, String titleKey, String subtitleKey, double in, double stay, double out) {
        Component top = titleKey.isEmpty() ? NOTHING : text(p, s, titleKey), bottom = subtitleKey.isEmpty() ? NOTHING : text(p, s, subtitleKey);
        show(p, s, top, bottom, in, stay, out);
    }

    static void show(Player p, Session s, Component top, Component bottom, double in, double stay, double out) {
        if (s.veil != null) for (Component c : List.of(top, bottom)) {
            s.veil.own(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c));
        }
        p.showTitle(Title.title(top, bottom, Title.Times.times(millis(in), millis(stay), millis(out))));
    }

    static Component drawn(String glyphs) {
        return Component.text(glyphs, net.kyori.adventure.text.format.NamedTextColor.WHITE)
            .font(net.kyori.adventure.key.Key.key("friendlyoaks", "studio")).shadowColor(net.kyori.adventure.text.format.ShadowColor.none());
    }

    static Duration millis(double seconds) {
        return Duration.ofMillis(Math.max(0, Math.round(seconds * 1000)));
    }
}
