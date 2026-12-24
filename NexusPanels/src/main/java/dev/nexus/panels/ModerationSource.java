package dev.nexus.panels;

import dev.nexus.moderation.NexusModeration;
import dev.nexus.moderation.Punishment;
import dev.nexus.moderation.PunishmentType;
import dev.nexus.moderation.Report;
import org.bukkit.Bukkit;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** The one place that touches NexusModeration; only loaded when that plugin runs. */
public final class ModerationSource {

    /** What the moderation panel shows. */
    public record Overview(List<Report> openReports, List<Punishment> recent) {
    }

    /** What the player panel shows. {@code ban} and {@code mute} are the ones in force, or null. */
    public record Standing(Punishment ban, Punishment mute, int warns, int warnWindowDays, List<Punishment> history) {
    }

    private ModerationSource() {
    }

    private static NexusModeration plugin() {
        return Bukkit.getPluginManager().getPlugin("NexusModeration") instanceof NexusModeration m && m.service() != null ? m : null;
    }

    public static CompletableFuture<Overview> overview(int recent) {
        NexusModeration m = plugin();
        if (m == null) {
            return CompletableFuture.completedFuture(new Overview(List.of(), List.of()));
        }
        var store = m.service().store();
        return store.openReports(100).thenCombine(store.recent(recent), Overview::new);
    }

    public static CompletableFuture<Standing> standing(UUID target, int history) {
        NexusModeration m = plugin();
        if (m == null) {
            return CompletableFuture.completedFuture(new Standing(null, null, 0, 0, List.of()));
        }
        var store = m.service().store();
        long now = System.currentTimeMillis();
        int days = m.service().settings().warnWindowDays();
        long since = now - days * 86_400_000L;
        var ban = store.active(target, PunishmentType.BAN, now);
        var mute = store.active(target, PunishmentType.MUTE, now);
        return CompletableFuture.allOf(ban, mute).thenCompose(v -> store.countWarns(target, since).thenCombine(store.history(target, history),
                (warns, list) -> new Standing(ban.join().orElse(null), mute.join().orElse(null), warns, days, list)));
    }
}
