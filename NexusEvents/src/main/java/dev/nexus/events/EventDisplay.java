package dev.nexus.events;

import dev.nexus.core.message.Placeholders;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The boss bar and the "ends in N minutes" announcements of running competitions. Main thread only. */
public final class EventDisplay {

    private final NexusEvents plugin;
    private final Map<UUID, BossBar> bars = new HashMap<>();
    /** Run id to the last countdown announced, so each one is said once. */
    private final Map<Long, Integer> announced = new HashMap<>();

    EventDisplay(NexusEvents plugin) {
        this.plugin = plugin;
    }

    void tick(long now) {
        List<EventService.Live> running = plugin.service().running().stream()
                .filter(l -> l.endsAt > now)
                .sorted((a, b) -> Long.compare(a.endsAt, b.endsAt))
                .toList();
        countdown(running, now);
        if (running.isEmpty() || !plugin.settingsFile().getBoolean("bossbar.enabled", true)) {
            clear();
            return;
        }
        Map<Long, Map<UUID, Integer>> ranks = new HashMap<>();
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            // one bar per player: the soonest ending event they score in, else the soonest ending one
            EventService.Live l = running.stream().filter(r -> r.scoreOf(p.getUniqueId()) > 0).findFirst().orElse(running.getFirst());
            long score = l.scoreOf(p.getUniqueId());
            int position = 0;
            if (score > 0) {
                position = ranks.computeIfAbsent(l.runId, id -> ranks(l)).getOrDefault(p.getUniqueId(), 0);
            }
            long total = l.def.community() ? l.total() : 0;
            var place = l.def.arena() == null ? null : plugin.worldEvents().where(l);
            var text = plugin.messages().get(l.def.community() ? "bossbar.goal" : place != null ? "bossbar.world" : score > 0 ? "bossbar.joined" : "bossbar.open",
                    Placeholders.create().add("event", l.def.name()).add("left", clock(l.endsAt - now)).add("position", String.valueOf(position)).add("score", String.valueOf(score))
                            .add("total", String.valueOf(total)).add("target", String.valueOf(l.def.target()))
                            .add("x", place == null ? "" : String.valueOf(place.getBlockX())).add("z", place == null ? "" : String.valueOf(place.getBlockZ())), p);
            // a competition bar runs down with the time, a community goal fills up
            float progress = Math.max(0f, Math.min(1f, l.def.community() ? total / (float) l.def.target() : (l.endsAt - now) / (l.def.durationMinutes() * 60_000f)));
            BossBar bar = bars.get(p.getUniqueId());
            if (bar == null) {
                bar = BossBar.bossBar(text, progress, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
                bars.put(p.getUniqueId(), bar);
                p.showBossBar(bar);
            } else {
                bar.name(text);
                bar.progress(progress);
            }
        }
    }

    private Map<UUID, Integer> ranks(EventService.Live l) {
        Map<UUID, Integer> out = new HashMap<>();
        int i = 1;
        for (EventStore.Score s : plugin.service().standings(l, Integer.MAX_VALUE)) {
            out.put(s.player(), i++);
        }
        return out;
    }

    private void countdown(List<EventService.Live> running, long now) {
        for (EventService.Live l : running) {
            long left = l.endsAt - now;
            for (int minutes : plugin.settingsFile().raw().getIntegerList("announce-minutes-left")) {
                long mark = minutes * 60_000L;
                // the 5 second window stops a restarted server from announcing a mark that already passed
                if (minutes < l.def.durationMinutes() && left <= mark && left > mark - 5_000L && !Integer.valueOf(minutes).equals(announced.get(l.runId))) {
                    announced.put(l.runId, minutes);
                    for (Player p : plugin.getServer().getOnlinePlayers()) {
                        plugin.messages().send(p, "broadcast.ending", Placeholders.of("event", l.def.name(), "minutes", String.valueOf(minutes)));
                    }
                }
            }
        }
    }

    void forget(Player player) {
        BossBar bar = bars.remove(player.getUniqueId());
        if (bar != null) {
            player.hideBossBar(bar);
        }
    }

    void clear() {
        bars.forEach((id, bar) -> {
            Player p = plugin.getServer().getPlayer(id);
            if (p != null) {
                p.hideBossBar(bar);
            }
        });
        bars.clear();
    }

    private static String clock(long ms) {
        long s = Math.max(0, ms) / 1000L;
        return String.format("%d:%02d", s / 60, s % 60);
    }
}
