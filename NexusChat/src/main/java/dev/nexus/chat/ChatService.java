package dev.nexus.chat;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.player.NexusPlayer;
import dev.nexus.core.social.BlockList;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Channels, whispers and the rules for who hears what. */
public final class ChatService {

    public enum WhisperResult { OK, SELF, OFFLINE, BLOCKED, NO_REPLY_TARGET, MUTED_CHANNEL }

    private static final Pattern MENTION = Pattern.compile("@([A-Za-z0-9_.]{1,16})");

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final MessageBundle messages;
    private volatile ChatSettings settings;
    private final Map<String, ChatChannel> registered = new ConcurrentHashMap<>();
    private final Map<UUID, String> active = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> hidden = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> lastWhisper = new ConcurrentHashMap<>();
    private final Set<UUID> spies = ConcurrentHashMap.newKeySet();
    private final ChatFilter filter;

    public ChatService(Plugin plugin, NexusAPI nexus, MessageBundle messages, ChatSettings settings, ChatFilter filter) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.messages = messages;
        this.settings = settings;
        this.filter = filter;
    }

    public ChatSettings settings() {
        return settings;
    }

    public void update(ChatSettings s) {
        this.settings = s;
    }

    public ChatFilter filter() {
        return filter;
    }

    // ---- channels ----

    /** Adds a channel from another plugin (a guild or party channel, say). It stays until {@link #unregister}. */
    public void register(ChatChannel channel) {
        registered.put(channel.id().toLowerCase(Locale.ROOT), channel);
    }

    public void unregister(String id) {
        registered.remove(id.toLowerCase(Locale.ROOT));
    }

    public List<ChatChannel> channels() {
        Map<String, ChatChannel> all = new LinkedHashMap<>();
        settings.channels().forEach(c -> all.put(c.id(), c));
        registered.forEach(all::put);
        return List.copyOf(all.values());
    }

    public Optional<ChatChannel> channel(String id) {
        if (id == null) {
            return Optional.empty();
        }
        String key = id.toLowerCase(Locale.ROOT);
        return channels().stream().filter(c -> c.id().equals(key)).findFirst();
    }

    public boolean canUse(Player p, ChatChannel c) {
        return c.permission().isBlank() || p.hasPermission(c.permission());
    }

    public ChatChannel active(Player p) {
        Optional<ChatChannel> c = channel(active.get(p.getUniqueId()));
        if (c.isPresent() && canUse(p, c.get())) {
            return c.get();
        }
        return channel(settings.defaultChannel()).or(() -> channels().stream().findFirst()).orElseThrow();
    }

    public boolean setActive(Player p, String id) {
        Optional<ChatChannel> c = channel(id);
        if (c.isEmpty() || !canUse(p, c.get())) {
            return false;
        }
        active.put(p.getUniqueId(), c.get().id());
        Set<String> off = hidden.get(p.getUniqueId());
        if (off != null) {
            off.remove(c.get().id());
        }
        return true;
    }

    /** Hides or shows a channel for one player (they no longer hear it). Returns true when it is hidden now. */
    public boolean toggleHidden(Player p, String id) {
        Set<String> set = hidden.computeIfAbsent(p.getUniqueId(), k -> ConcurrentHashMap.newKeySet());
        String key = id.toLowerCase(Locale.ROOT);
        if (!set.remove(key)) {
            set.add(key);
            return true;
        }
        return false;
    }

    public boolean isHidden(Player p, String id) {
        return hidden.getOrDefault(p.getUniqueId(), Set.of()).contains(id);
    }

    // ---- audience ----

    private BlockList blocks() {
        return plugin.getServer().getServicesManager().load(BlockList.class);
    }

    public boolean blocksBetween(UUID a, UUID b) {
        BlockList list = blocks();
        return list != null && (list.blocked(a, b) || list.blocked(b, a));
    }

    /** Who of {@code candidates} hears a message of {@code sender} in {@code channel}. The sender always does. */
    public List<Player> audience(Player sender, ChatChannel channel, Collection<? extends Player> candidates) {
        Collection<? extends Player> pool = channel.members() != null ? channel.members().apply(sender) : candidates;
        List<Player> out = new ArrayList<>();
        BlockList list = blocks();
        for (Player r : pool) {
            if (r.equals(sender)) {
                out.add(r);
                continue;
            }
            if (!canUse(r, channel) || isHidden(r, channel.id())) {
                continue;
            }
            if (channel.radius() > 0 && (!r.getWorld().equals(sender.getWorld()) || r.getLocation().distanceSquared(sender.getLocation()) > channel.radius() * channel.radius())) {
                continue;
            }
            if (list != null && list.blocked(r.getUniqueId(), sender.getUniqueId())) {
                continue;
            }
            out.add(r);
        }
        return out;
    }

    // ---- rendering ----

    /** The message text as a component: plain text, {@code @mentions} highlighted, & colour codes only with permission. */
    public Component body(Player sender, String text) {
        Component base = sender != null && settings.colors() && sender.hasPermission("nexuschat.color")
                ? LegacyComponentSerializer.legacyAmpersand().deserialize(text) : Component.text(text);
        if (!settings.mentions()) {
            return base;
        }
        return base.replaceText(b -> b.match(MENTION).replacement((m, c) -> {
            Player target = plugin.getServer().getPlayerExact(m.group(1));
            return target == null ? c : Component.text("@" + target.getName(), NamedTextColor.YELLOW);
        }));
    }

    public Component render(String senderName, ChatChannel channel, Component message, Player viewer) {
        Component line = TextFormatter.parse(channel.format(),
                Placeholder.unparsed("player", senderName), Placeholder.unparsed("channel", channel.label()),
                Placeholder.component("message", message));
        return forViewer(line, viewer);
    }

    /** Bedrock players get plain legacy colours: no gradients, hover or click, which their chat cannot show. */
    public Component forViewer(Component line, Player viewer) {
        if (viewer != null && isBedrock(viewer)) {
            return LegacyComponentSerializer.legacySection().deserialize(TextFormatter.toBedrock(line));
        }
        return line;
    }

    public boolean isBedrock(Player p) {
        return nexus.players().get(p).map(NexusPlayer::isBedrock).orElse(false);
    }

    /** Players named in {@code @mentions} that are in {@code audience} (for the ping sound). */
    public List<Player> mentioned(String text, Collection<Player> audience) {
        List<Player> out = new ArrayList<>();
        if (!settings.mentions()) {
            return out;
        }
        Matcher m = MENTION.matcher(text);
        while (m.find()) {
            for (Player p : audience) {
                if (p.getName().equalsIgnoreCase(m.group(1)) && !out.contains(p)) {
                    out.add(p);
                }
            }
        }
        return out;
    }

    // ---- whispers ----

    public WhisperResult whisper(Player from, Player to, String text) {
        if (from.equals(to)) {
            return WhisperResult.SELF;
        }
        if (!to.isOnline()) {
            return WhisperResult.OFFLINE;
        }
        if (blocksBetween(from.getUniqueId(), to.getUniqueId())) {
            return WhisperResult.BLOCKED;
        }
        Component body = Component.text(text);
        String toFormat = settings.whisperTo();
        String fromFormat = settings.whisperFrom();
        from.sendMessage(forViewer(TextFormatter.parse(toFormat, Placeholder.unparsed("target", to.getName()), Placeholder.unparsed("player", from.getName()),
                Placeholder.component("message", body)), from));
        to.sendMessage(forViewer(TextFormatter.parse(fromFormat, Placeholder.unparsed("target", to.getName()), Placeholder.unparsed("player", from.getName()),
                Placeholder.component("message", body)), to));
        lastWhisper.put(from.getUniqueId(), to.getUniqueId());
        lastWhisper.put(to.getUniqueId(), from.getUniqueId());
        for (Player spy : plugin.getServer().getOnlinePlayers()) {
            if (spies.contains(spy.getUniqueId()) && spy.hasPermission("nexuschat.spy") && !spy.equals(from) && !spy.equals(to)) {
                spy.sendMessage(TextFormatter.parse(settings.spyFormat(), Placeholder.unparsed("target", to.getName()), Placeholder.unparsed("player", from.getName()),
                        Placeholder.component("message", body)));
            }
        }
        return WhisperResult.OK;
    }

    public Optional<Player> replyTarget(Player from) {
        UUID id = lastWhisper.get(from.getUniqueId());
        return id == null ? Optional.empty() : Optional.ofNullable(plugin.getServer().getPlayer(id));
    }

    public boolean toggleSpy(Player p) {
        if (!spies.remove(p.getUniqueId())) {
            spies.add(p.getUniqueId());
            return true;
        }
        return false;
    }

    public void forget(UUID id) {
        active.remove(id);
        hidden.remove(id);
        lastWhisper.remove(id);
        spies.remove(id);
        filter.forget(id);
    }

    public MessageBundle messages() {
        return messages;
    }
}
