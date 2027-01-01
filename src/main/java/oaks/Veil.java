package oaks;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.ClientboundClearTitlesPacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundDeleteChatPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundRecipeBookAddPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerInventoryPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;

/**
 * What is on its way to one player's screen and does not belong to the scene. Chat, advancements and recipes wait here
 * and arrive, all and in order, when it ends: the client counts signed messages and disconnects if one is missing.
 * Bars at the top wait too, until the HUD returns. Titles and action bars of others are dropped. Everything but lift() and the constructor runs on the network thread.
 */
final class Veil extends ChannelDuplexHandler {
    private static final String NAME = "oaks_arrival";
    /** What Xaero's minimap obeys when it reads it in a chat message: no map, and as it was. */
    static final String MAP_OFF = "\u00a7n\u00a7o\u00a7m\u00a7i\u00a7n\u00a7i\u00a7m\u00a7a\u00a7p";
    static final String MAP_ON = "\u00a7r\u00a7e\u00a7s\u00a7e\u00a7t\u00a7x\u00a7a\u00a7e\u00a7r\u00a7o";

    private record Held(Object packet, ChannelPromise done) {}

    private final Deque<Held> held = new ArrayDeque<>();
    /** The scene's own titles, as plain text. */
    private final Set<String> ours = ConcurrentHashMap.newKeySet();
    private final Channel channel;
    /** Duration of a title whose text has not come yet. */
    private Held times;
    private volatile boolean titles = true;
    /** What happened meanwhile to bars their client does not know of, and which ones those are. */
    private final Deque<Held> bars = new ArrayDeque<>();
    private final Set<UUID> unseen = new HashSet<>();
    private boolean bare = true;
    /** Their legs: the black and the film bands are worn there, and any word of what they really wear would take them off. */
    private static final int MENU_LEGS = 7, INVENTORY_LEGS = 37;
    private final int self;
    private ItemStack worn;
    private String part = "scene";
    /** What would have taken them off, for the log. */
    private final Map<String, Integer> caught = new TreeMap<>();

    Veil(Player p) {
        channel = ((CraftPlayer) p).getHandle().connection.connection.channel;
        self = p.getEntityId();
        channel.eventLoop().execute(() -> {
            if (!channel.isActive()) return;
            if (channel.pipeline().get(NAME) != null) channel.pipeline().remove(NAME);
            channel.pipeline().addBefore("packet_handler", NAME, this);
        });
    }

    /** For those without a pipeline: RouteTest's stand-in for the game. */
    Veil(Channel channel, int self) {
        this.channel = channel;
        this.self = self;
        channel.pipeline().addLast(NAME, this);
    }

    void own(String title) {
        ours.add(title);
    }

    /** Titles of others may pass again: the scene is over. */
    void free() {
        titles = false;
    }

    /** The bars at the top may be seen again. */
    void hud() {
        channel.eventLoop().execute(() -> {
            bare = false;
            ChannelHandlerContext ctx = channel.pipeline().context(this);
            if (ctx != null) bars(ctx);
        });
    }

    private void bars(ChannelHandlerContext ctx) {
        for (Held h; (h = bars.poll()) != null; ) ctx.write(h.packet, h.done);
        unseen.clear();
        ctx.flush();
    }

    /** One they see already may still change or go: their client fails if it is told of a bar it does not know. */
    private void bar(ChannelHandlerContext ctx, ClientboundBossEventPacket m, ChannelPromise done) {
        boolean[] fresh = new boolean[1];
        UUID[] id = new UUID[1];
        m.dispatch(new ClientboundBossEventPacket.Handler() {
            @Override public void add(UUID bar, Component name, float progress, BossEvent.BossBarColor color, BossEvent.BossBarOverlay overlay, boolean darken, boolean music, boolean fog) {
                id[0] = bar;
                fresh[0] = true;
            }
            @Override public void remove(UUID bar) {
                id[0] = bar;
            }
            @Override public void updateProgress(UUID bar, float progress) {
                id[0] = bar;
            }
            @Override public void updateName(UUID bar, Component name) {
                id[0] = bar;
            }
            @Override public void updateStyle(UUID bar, BossEvent.BossBarColor color, BossEvent.BossBarOverlay overlay) {
                id[0] = bar;
            }
            @Override public void updateProperties(UUID bar, boolean darken, boolean music, boolean fog) {
                id[0] = bar;
            }
        });
        if (fresh[0]) unseen.add(id[0]);
        if (unseen.contains(id[0])) bars.add(new Held(m, done));
        else ctx.write(m, done);
    }

    /** What they really wear is next, and may pass from here on. */
    void bareLegs() {
        channel.eventLoop().execute(() -> worn = null);
    }

    /** What was kept off their legs so far, for the log; asked for on the network thread. */
    void told(java.util.function.Consumer<String> to) {
        channel.eventLoop().execute(() -> {
            if (!caught.isEmpty()) to.accept(caught.toString());
        });
    }

    /** The part of the scene that plays, so the log tells when something came. */
    void during(String part) {
        channel.eventLoop().execute(() -> this.part = part);
    }

    private void caught(String what) {
        caught.merge(part + " " + what, 1, Integer::sum);
    }

    /** Ours, with an overlay for the camera, passes and is remembered; the rest loses its legs. */
    private void equipment(ChannelHandlerContext ctx, ClientboundSetEquipmentPacket m, ChannelPromise done) {
        ItemStack legs = null;
        for (var slot : m.getSlots()) if (slot.getFirst() == EquipmentSlot.LEGS) legs = slot.getSecond();
        var overlay = legs == null ? null : legs.get(DataComponents.EQUIPPABLE);
        if (overlay != null && overlay.cameraOverlay().isPresent()) worn = legs;
        else if (legs != null && worn != null) {
            caught("equipment");
            var rest = new ArrayList<>(m.getSlots());
            rest.removeIf(slot -> slot.getFirst() == EquipmentSlot.LEGS);
            if (rest.isEmpty()) drop(done);
            else ctx.write(new ClientboundSetEquipmentPacket(self, rest), done);
            return;
        }
        ctx.write(m, done);
    }

    private void content(ChannelHandlerContext ctx, ClientboundContainerSetContentPacket m, ChannelPromise done) {
        caught("inventory");
        List<ItemStack> items = new ArrayList<>(m.items());
        if (items.size() > MENU_LEGS) items.set(MENU_LEGS, worn);
        ctx.write(new ClientboundContainerSetContentPacket(m.containerId(), m.stateId(), items, m.carriedItem()), done);
    }

    /** Everything that waited arrives now. */
    void lift() {
        channel.eventLoop().execute(() -> {
            if (channel.pipeline().get(NAME) == this) channel.pipeline().remove(NAME);
        });
    }

    /** Shuts whatever the player has open: the pause menu, the chat or a menu of a plugin. */
    static void shut(Player p) {
        ((CraftPlayer) p).getHandle().connection.send(new ClientboundContainerClosePacket(0));
    }

    /** Whether their client shows the world already. */
    static boolean loaded(Player p) {
        return ((CraftPlayer) p).getHandle().connection.hasClientLoaded();
    }

    @Override public void handlerRemoved(ChannelHandlerContext ctx) {
        if (times != null) drop(times.done);
        times = null;
        bars(ctx);
        for (Held h; (h = held.poll()) != null; ) ctx.write(h.packet, h.done);
        ctx.flush();
    }

    @Override public void write(ChannelHandlerContext ctx, Object packet, ChannelPromise done) {
        switch (packet) {
            case ClientboundSystemChatPacket m when m.overlay() -> drop(done);
            case ClientboundSystemChatPacket m when m.content().getString().equals(MAP_OFF) || m.content().getString().equals(MAP_ON) -> ctx.write(m, done);
            case ClientboundBossEventPacket m when bare -> bar(ctx, m, done);
            case ClientboundSystemChatPacket m -> held.add(new Held(m, done));
            case ClientboundPlayerChatPacket m -> held.add(new Held(m, done));
            case ClientboundDisguisedChatPacket m -> held.add(new Held(m, done));
            case ClientboundDeleteChatPacket m -> held.add(new Held(m, done));
            case ClientboundUpdateAdvancementsPacket m -> held.add(new Held(m, done));
            case ClientboundRecipeBookAddPacket m -> held.add(new Held(m, done));
            case ClientboundSetEquipmentPacket m when m.getEntity() == self -> equipment(ctx, m, done);
            case ClientboundContainerSetContentPacket m when worn != null && m.containerId() == 0 -> content(ctx, m, done);
            case ClientboundContainerSetSlotPacket m when worn != null && m.getContainerId() == 0 && m.getSlot() == MENU_LEGS -> {
                caught("slot");
                ctx.write(new ClientboundContainerSetSlotPacket(0, m.getStateId(), MENU_LEGS, worn), done);
            }
            case ClientboundSetPlayerInventoryPacket m when worn != null && m.slot() == INVENTORY_LEGS -> {
                caught("player slot");
                drop(done);
            }
            case ClientboundSetActionBarTextPacket m when titles && !m.text().getString().isEmpty() -> drop(done);
            case ClientboundSetTitlesAnimationPacket m when titles -> {
                if (times != null) drop(times.done);
                times = new Held(m, done);
            }
            case ClientboundSetTitleTextPacket m when titles -> title(ctx, m, m.text(), done);
            case ClientboundSetSubtitleTextPacket m when titles -> title(ctx, m, m.text(), done);
            case ClientboundClearTitlesPacket m when titles -> drop(done);
            default -> ctx.write(packet, done);
        }
    }

    private void title(ChannelHandlerContext ctx, Object packet, Component text, ChannelPromise done) {
        Held first = times;
        times = null;
        boolean mine = ours.contains(text.getString());
        if (first != null) {
            if (mine) ctx.write(first.packet, first.done);
            else drop(first.done);
        }
        if (mine) ctx.write(packet, done);
        else drop(done);
    }

    private static void drop(ChannelPromise done) {
        done.trySuccess();
    }
}
