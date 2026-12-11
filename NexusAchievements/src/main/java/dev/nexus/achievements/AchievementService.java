package dev.nexus.achievements;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.reward.RewardBundle;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** Progress, unlocking, titles and badges. Online players are kept in memory and saved in batches and on quit. */
public final class AchievementService {

    /** What other plugins (Profiles) need to show about a player, also for players who are offline. */
    public record Summary(int completed, int total, String title, String badge) {
    }

    private static final class Data {
        final Map<String, Long> progress = new ConcurrentHashMap<>();
        final Map<String, Long> done = new ConcurrentHashMap<>();
        final java.util.Set<String> dirty = ConcurrentHashMap.newKeySet();
        volatile String title = "";
        volatile String badge = "";
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final MessageBundle messages;
    private final AchievementStore store;
    private volatile AchievementCatalog catalog;
    private volatile boolean broadcast;
    private final Map<UUID, Data> online = new ConcurrentHashMap<>();

    public AchievementService(Plugin plugin, NexusAPI nexus, MessageBundle messages, AchievementStore store, AchievementCatalog catalog, boolean broadcast) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.messages = messages;
        this.store = store;
        this.catalog = catalog;
        this.broadcast = broadcast;
    }

    public AchievementCatalog catalog() {
        return catalog;
    }

    public void update(AchievementCatalog catalog, boolean broadcast) {
        this.catalog = catalog;
        this.broadcast = broadcast;
    }

    public AchievementStore store() {
        return store;
    }

    // ---- loading and saving ----

    public CompletableFuture<Void> load(UUID id) {
        return store.load(id).thenCombine(store.choice(id), (rows, choice) -> {
            Data d = new Data();
            for (var r : rows) {
                d.progress.put(r.id(), r.progress());
                if (r.doneAt() > 0) {
                    d.done.put(r.id(), r.doneAt());
                }
            }
            d.title = choice.title();
            d.badge = choice.badge();
            online.put(id, d);
            return (Void) null;
        });
    }

    public CompletableFuture<Void> unload(UUID id) {
        Data d = online.remove(id);
        return d == null ? CompletableFuture.completedFuture(null) : store.save(id, rows(d, true));
    }

    public CompletableFuture<Void> flushAll() {
        List<CompletableFuture<Void>> all = new ArrayList<>();
        online.forEach((id, d) -> all.add(store.save(id, rows(d, true))));
        return CompletableFuture.allOf(all.toArray(new CompletableFuture[0]));
    }

    private Map<String, long[]> rows(Data d, boolean clear) {
        Map<String, long[]> out = new HashMap<>();
        for (String id : List.copyOf(d.dirty)) {
            if (clear) {
                d.dirty.remove(id);
            }
            out.put(id, new long[]{d.progress.getOrDefault(id, 0L), d.done.getOrDefault(id, 0L)});
        }
        return out;
    }

    public boolean loaded(UUID id) {
        return online.containsKey(id);
    }

    // ---- reading ----

    public long progress(UUID id, String achievement) {
        Data d = online.get(id);
        return d == null ? 0 : d.progress.getOrDefault(achievement, 0L);
    }

    public boolean done(UUID id, String achievement) {
        Data d = online.get(id);
        return d != null && d.done.containsKey(achievement);
    }

    public int completedCount(UUID id) {
        Data d = online.get(id);
        return d == null ? 0 : (int) d.done.keySet().stream().filter(k -> catalog.get(k) != null).count();
    }

    public List<Achievement> completed(UUID id) {
        Data d = online.get(id);
        if (d == null) {
            return List.of();
        }
        return catalog.all().stream().filter(a -> d.done.containsKey(a.id())).toList();
    }

    /** Achievements the player finished that carry a title. */
    public List<Achievement> titles(UUID id) {
        return completed(id).stream().filter(a -> !a.title().isBlank()).toList();
    }

    /** Raw MiniMessage text of the chosen title, or "" when none is chosen (or it is no longer earned). */
    public String titleText(UUID id) {
        Data d = online.get(id);
        if (d == null || d.title.isBlank()) {
            return "";
        }
        Achievement a = catalog.get(d.title);
        return a != null && d.done.containsKey(a.id()) ? a.title() : "";
    }

    public Component titleComponent(UUID id) {
        String t = titleText(id);
        return t.isEmpty() ? Component.empty() : TextFormatter.parse(t);
    }

    public String badge(UUID id) {
        Data d = online.get(id);
        if (d == null || d.badge.isBlank()) {
            return "";
        }
        Achievement a = catalog.get(d.badge);
        return a != null && d.done.containsKey(a.id()) ? a.badge() : "";
    }

    public String chosenTitleId(UUID id) {
        Data d = online.get(id);
        return d == null ? "" : d.title;
    }

    /** Summary for anybody, online (from memory) or offline (from the database). */
    public CompletableFuture<Summary> summary(UUID id) {
        if (online.containsKey(id)) {
            return CompletableFuture.completedFuture(new Summary(completedCount(id), catalog.size(), titleText(id), badge(id)));
        }
        return store.load(id).thenCombine(store.choice(id), (rows, choice) -> {
            java.util.Set<String> done = rows.stream().filter(r -> r.doneAt() > 0).map(AchievementStore.Row::id).collect(Collectors.toSet());
            Achievement t = catalog.get(choice.title());
            Achievement b = catalog.get(choice.badge());
            return new Summary((int) done.stream().filter(k -> catalog.get(k) != null).count(), catalog.size(),
                    t != null && done.contains(t.id()) ? t.title() : "", b != null && done.contains(b.id()) ? b.badge() : "");
        });
    }

    // ---- choosing ----

    public boolean selectTitle(Player p, String achievementId) {
        Data d = online.get(p.getUniqueId());
        if (d == null) {
            return false;
        }
        String id = achievementId == null ? "" : achievementId.toLowerCase(java.util.Locale.ROOT);
        if (!id.isEmpty()) {
            Achievement a = catalog.get(id);
            if (a == null || a.title().isBlank() || !d.done.containsKey(id)) {
                return false;
            }
        }
        d.title = id;
        store.saveChoice(p.getUniqueId(), new AchievementStore.Choice(d.title, d.badge));
        return true;
    }

    public boolean selectBadge(Player p, String achievementId) {
        Data d = online.get(p.getUniqueId());
        if (d == null) {
            return false;
        }
        String id = achievementId == null ? "" : achievementId.toLowerCase(java.util.Locale.ROOT);
        if (!id.isEmpty()) {
            Achievement a = catalog.get(id);
            if (a == null || a.badge().isBlank() || !d.done.containsKey(id)) {
                return false;
            }
        }
        d.badge = id;
        store.saveChoice(p.getUniqueId(), new AchievementStore.Choice(d.title, d.badge));
        return true;
    }

    // ---- progress ----

    /** Counts a shared progress event towards every achievement it matches. */
    public void handle(NexusProgressEvent e) {
        Player p = e.player();
        Data d = online.get(p.getUniqueId());
        if (d == null) {
            return;
        }
        java.util.Set<String> doneBefore = java.util.Set.copyOf(d.done.keySet());
        for (Achievement a : catalog.all()) {
            if (a.type() != e.type() || d.done.containsKey(a.id()) || !a.keys().matches(e.key())) {
                continue;
            }
            if (a.ignorePlaced() && e.playerPlaced()) {
                continue;
            }
            if (!doneBefore.containsAll(a.requires())) {
                continue;
            }
            add(p, d, a, Math.max(1, e.amount()));
        }
    }

    private void add(Player p, Data d, Achievement a, long amount) {
        long now = d.progress.merge(a.id(), amount, Long::sum);
        d.dirty.add(a.id());
        if (now >= a.amount()) {
            complete(p, d, a);
        }
    }

    /** Admin: adds progress as if the player did it. Returns false when the player is not loaded or the id is unknown. */
    public boolean addProgress(Player p, String id, long amount) {
        Data d = online.get(p.getUniqueId());
        Achievement a = catalog.get(id);
        if (d == null || a == null || d.done.containsKey(a.id())) {
            return false;
        }
        add(p, d, a, amount);
        return true;
    }

    /** Admin: unlocks now (rewards included). False when unknown, not loaded or already done. */
    public boolean grant(Player p, String id) {
        Data d = online.get(p.getUniqueId());
        Achievement a = catalog.get(id);
        if (d == null || a == null || d.done.containsKey(a.id())) {
            return false;
        }
        d.progress.put(a.id(), Math.max(a.amount(), d.progress.getOrDefault(a.id(), 0L)));
        complete(p, d, a);
        return true;
    }

    /** Admin: takes an achievement away again (no refund of rewards). */
    public boolean revoke(UUID id, String achievementId) {
        Data d = online.get(id);
        Achievement a = catalog.get(achievementId);
        if (d == null || a == null) {
            return false;
        }
        boolean had = d.done.remove(a.id()) != null || d.progress.remove(a.id()) != null;
        d.dirty.remove(a.id());
        store.delete(id, a.id());
        return had;
    }

    private void complete(Player p, Data d, Achievement a) {
        long now = System.currentTimeMillis();
        if (d.done.putIfAbsent(a.id(), now) != null) {
            return;
        }
        d.dirty.remove(a.id());
        store.save(p.getUniqueId(), Map.of(a.id(), new long[]{d.progress.getOrDefault(a.id(), a.amount()), now}));
        Placeholders ph = Placeholders.create().add("achievement", a.name()).add("player", p.getName()).parsed("title", a.title());
        messages.send(p, "unlocked", ph);
        if (!a.title().isBlank()) {
            messages.send(p, "unlocked-title", ph);
        }
        if (a.announce() && broadcast) {
            for (Player other : plugin.getServer().getOnlinePlayers()) {
                if (!other.equals(p)) {
                    messages.send(other, "broadcast", ph);
                }
            }
        }
        RewardBundle r = a.rewards();
        if (!r.isEmpty()) {
            r.give(nexus, p, RewardBundle.Overflow.DROP, ph);
        }
        plugin.getServer().getPluginManager().callEvent(new AchievementUnlockedEvent(p, a));
    }

    /** Saves the progress of everybody online that changed (called every 30 seconds). */
    public void saveDirty() {
        online.forEach((id, d) -> {
            Map<String, long[]> rows = rows(d, true);
            if (!rows.isEmpty()) {
                store.save(id, rows);
            }
        });
    }

    public Optional<Achievement> find(String id) {
        return Optional.ofNullable(catalog.get(id));
    }
}
