package dev.nexus.notifications;

import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.time.LocalTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The notification bus. Other plugins call {@link #notify}; the service checks the player's preferences, delivers
 * live through the category's channels or stores the notification for the next join, and keeps an inbox.
 * <p>
 * Text safety: the template is trusted MiniMessage written by a plugin; every {@code <key>} is replaced by the
 * value with all formatting characters escaped, so a player name or chat text can never inject tags or click events.
 */
public final class NotificationService implements Listener {

    private final Plugin plugin;
    private final NotificationStore store;
    private volatile NotificationSettings settings;
    private final Map<String, NotificationCategory> categories = new LinkedHashMap<>();
    private final Map<UUID, Map<String, String>> prefs = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<Long>> liveWindow = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, long[]>> lastSent = new ConcurrentHashMap<>(); // key -> {time, count}
    private final Map<UUID, BossBar> bars = new ConcurrentHashMap<>();

    public NotificationService(Plugin plugin, NotificationStore store, NotificationSettings settings) {
        this.plugin = plugin;
        this.store = store;
        update(settings);
    }

    public void update(NotificationSettings settings) {
        this.settings = settings;
        synchronized (categories) {
            categories.clear();
            settings.categories().forEach(c -> categories.put(c.id(), c));
        }
    }

    public NotificationSettings settings() {
        return settings;
    }

    public NotificationStore store() {
        return store;
    }

    public List<NotificationCategory> categories() {
        synchronized (categories) {
            return List.copyOf(categories.values());
        }
    }

    public Optional<NotificationCategory> category(String id) {
        synchronized (categories) {
            return Optional.ofNullable(categories.get(id));
        }
    }

    /** Adds a category at runtime (other plugins). Returns false when the id is taken. */
    public boolean registerCategory(NotificationCategory category) {
        synchronized (categories) {
            return categories.putIfAbsent(category.id(), category) == null;
        }
    }

    // ------------------------------------------------------------------ safe text

    /** The template with every {@code <key>} replaced by the escaped value. Unknown tags in the template stay MiniMessage. */
    public static String render(String template, Map<String, ?> values) {
        String out = template;
        if (values != null) {
            for (Map.Entry<String, ?> e : values.entrySet()) {
                out = out.replace("<" + e.getKey() + ">", TextFormatter.escape(String.valueOf(e.getValue())));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ sending

    /** Result of {@link #notify}. */
    public enum Outcome { DELIVERED, QUEUED, INBOX_ONLY, SUPPRESSED, UNKNOWN_CATEGORY }

    public CompletableFuture<Outcome> notify(UUID recipient, String categoryId, String template, Map<String, ?> values) {
        return notify(recipient, categoryId, template, values, null);
    }

    /**
     * Sends a notification. {@code priority} null = the category's default. Safe from any thread.
     */
    public CompletableFuture<Outcome> notify(UUID recipient, String categoryId, String template, Map<String, ?> values, Priority priority) {
        Optional<NotificationCategory> cat = category(categoryId);
        if (cat.isEmpty()) {
            return CompletableFuture.completedFuture(Outcome.UNKNOWN_CATEGORY);
        }
        String text = render(template, values);
        if (text.length() > 900) {
            text = text.substring(0, 900);
        }
        Priority p = priority == null ? cat.get().priority() : priority;
        long now = System.currentTimeMillis();
        Player online = Bukkit.getPlayer(recipient);
        if (online == null) {
            return store.insert(new Notification(0, recipient, categoryId, text, p, now, 0, 1, false),
                    settings.inboxSize(), settings.pendingCap()).thenApply(id -> Outcome.QUEUED);
        }
        CompletableFuture<Outcome> result = new CompletableFuture<>();
        String finalText = text;
        runMain(() -> result.complete(deliverOnline(online, cat.get(), finalText, p, now)));
        return result;
    }

    /** Sends to everyone online who may receive the category. Returns the number of players it reached live. */
    public int broadcast(String categoryId, String template, Map<String, ?> values) {
        int n = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (notify(p.getUniqueId(), categoryId, template, values).isDone()) {
                n++;
            }
        }
        return n;
    }

    private Outcome deliverOnline(Player player, NotificationCategory cat, String text, Priority priority, long now) {
        UUID id = player.getUniqueId();
        if (cat.permission() != null && !player.hasPermission(cat.permission())) {
            return Outcome.SUPPRESSED;
        }
        if (!enabled(id, cat)) {
            return Outcome.SUPPRESSED;
        }
        // coalescing: the same text again within the window only raises the counter in the inbox
        Map<String, long[]> sent = lastSent.computeIfAbsent(id, k -> new ConcurrentHashMap<>());
        String key = cat.id() + "|" + text;
        long[] last = sent.get(key);
        if (last != null && now - last[0] < settings.coalesceSeconds() * 1000L) {
            last[1]++;
            store.bumpCount(id, cat.id(), text, 1);
            return Outcome.INBOX_ONLY;
        }
        sent.put(key, new long[]{now, 1});
        if (sent.size() > 200) {
            sent.values().removeIf(v -> now - v[0] > settings.coalesceSeconds() * 1000L);
        }
        boolean disturb = priority == Priority.HIGH || !doNotDisturb(id);
        boolean limited = priority != Priority.HIGH && overRate(id, now);
        if (!disturb) {
            // do-not-disturb: keep it for later
            store.insert(new Notification(0, id, cat.id(), text, priority, now, 0, 1, false), settings.inboxSize(), settings.pendingCap());
            return Outcome.QUEUED;
        }
        if (limited || priority == Priority.LOW && overRate(id, now)) {
            store.insert(new Notification(0, id, cat.id(), text, priority, now, 0, 1, true), settings.inboxSize(), settings.pendingCap());
            return Outcome.INBOX_ONLY;
        }
        show(player, cat, text);
        store.insert(new Notification(0, id, cat.id(), text, priority, now, 0, 1, true), settings.inboxSize(), settings.pendingCap());
        return Outcome.DELIVERED;
    }

    private boolean overRate(UUID id, long now) {
        Deque<Long> w = liveWindow.computeIfAbsent(id, k -> new ArrayDeque<>());
        synchronized (w) {
            while (!w.isEmpty() && now - w.peekFirst() > 60_000) {
                w.pollFirst();
            }
            if (w.size() >= settings.maxPerMinute()) {
                return true;
            }
            w.addLast(now);
            return false;
        }
    }

    /** Shows text through the category's channels. Main thread. */
    private void show(Player player, NotificationCategory cat, String text) {
        Component c = TextFormatter.parse(text);
        for (Channel ch : cat.channels()) {
            switch (ch) {
                case CHAT -> player.sendMessage(TextFormatter.parse(settings.prefix() + text));
                case ACTION_BAR -> player.sendActionBar(c);
                case TITLE -> player.showTitle(Title.title(c, Component.empty()));
                case BOSS_BAR -> bossBar(player, c);
                case SOUND -> player.playSound(player.getLocation(), settings.sound(), 1f, 1f);
            }
        }
    }

    private void bossBar(Player player, Component text) {
        BossBar bar = BossBar.bossBar(text, 1f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
        BossBar old = bars.put(player.getUniqueId(), bar);
        if (old != null) {
            player.hideBossBar(old);
        }
        player.showBossBar(bar);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (bars.remove(player.getUniqueId(), bar)) {
                player.hideBossBar(bar);
            }
        }, settings.bossBarSeconds() * 20L);
    }

    // ------------------------------------------------------------------ preferences

    public boolean enabled(UUID id, NotificationCategory cat) {
        if (cat.forced()) {
            return true;
        }
        Map<String, String> p = prefs.get(id);
        return p == null || !"off".equals(p.get("cat." + cat.id()));
    }

    public CompletableFuture<Integer> setEnabled(UUID id, NotificationCategory cat, boolean on) {
        Map<String, String> p = prefs.computeIfAbsent(id, k -> new ConcurrentHashMap<>());
        p.put("cat." + cat.id(), on ? "on" : "off");
        return store.savePref(id, "cat." + cat.id(), on ? "on" : "off");
    }

    public boolean dndSwitch(UUID id) {
        Map<String, String> p = prefs.get(id);
        return p != null && "on".equals(p.get("dnd"));
    }

    public CompletableFuture<Integer> setDnd(UUID id, boolean on) {
        prefs.computeIfAbsent(id, k -> new ConcurrentHashMap<>()).put("dnd", on ? "on" : "off");
        return store.savePref(id, "dnd", on ? "on" : "off");
    }

    /** True when the player switched do-not-disturb on, or the server's quiet hours are running. */
    public boolean doNotDisturb(UUID id) {
        if (dndSwitch(id)) {
            return true;
        }
        int from = settings.quietFromHour();
        int to = settings.quietToHour();
        if (from < 0 || to < 0 || from == to) {
            return false;
        }
        Map<String, String> p = prefs.get(id);
        if (p != null && "off".equals(p.get("quiet"))) {
            return false;
        }
        int h = LocalTime.now(settings.zone()).getHour();
        return from < to ? h >= from && h < to : h >= from || h < to;
    }

    // ------------------------------------------------------------------ joins

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        store.loadPrefs(id).thenAccept(m -> {
            prefs.put(id, m);
            runMain(() -> Bukkit.getScheduler().runTaskLater(plugin, () -> deliverPending(id), settings.joinDelayTicks()));
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        prefs.remove(id);
        liveWindow.remove(id);
        lastSent.remove(id);
        BossBar bar = bars.remove(id);
        if (bar != null) {
            event.getPlayer().hideBossBar(bar);
        }
    }

    /** Delivers what was queued while the player was away (a summary when there is a lot). */
    public CompletableFuture<Integer> deliverPending(UUID id) {
        return store.pending(id).thenApply(list -> {
            if (list.isEmpty()) {
                return 0;
            }
            runMain(() -> {
                Player player = Bukkit.getPlayer(id);
                if (player == null) {
                    return;
                }
                List<Notification> shown = new ArrayList<>();
                for (Notification n : list) {
                    Optional<NotificationCategory> cat = category(n.category());
                    if (cat.isPresent() && (cat.get().permission() == null || player.hasPermission(cat.get().permission()))
                            && enabled(id, cat.get())) {
                        shown.add(n);
                    }
                }
                if (shown.size() <= settings.joinListMax()) {
                    for (Notification n : shown) {
                        category(n.category()).ifPresent(cat -> show(player, cat, n.text()));
                    }
                } else {
                    player.sendMessage(TextFormatter.parse(settings.prefix() + settings.summaryText().replace("<count>", String.valueOf(shown.size()))));
                }
            });
            store.markDelivered(id);
            return list.size();
        });
    }

    private void runMain(Runnable r) {
        if (Bukkit.isPrimaryThread()) {
            r.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, r);
        }
    }

    public Collection<UUID> trackedPlayers() {
        return List.copyOf(prefs.keySet());
    }
}
