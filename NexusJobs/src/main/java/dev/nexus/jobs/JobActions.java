package dev.nexus.jobs;

import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

/** Joining and leaving with the player-facing messages, shared by the commands and the menus. */
public final class JobActions {

    private JobActions() {
    }

    public static boolean join(NexusJobs plugin, Player player, Job job) {
        JobService.ChangeResult r = plugin.jobs().join(player, job, false);
        Placeholders ph = plugin.jobs().placeholders(job, plugin.jobs().level(player.getUniqueId(), job));
        var msg = plugin.messages();
        switch (r) {
            case OK -> msg.send(player, "join.done", ph);
            case ALREADY -> msg.send(player, "join.already", ph);
            case LIMIT -> {
                int max = plugin.jobs().maxJobs(player);
                msg.send(player, "join.limit", ph.add("max", max == Integer.MAX_VALUE ? "∞" : String.valueOf(max)));
            }
            case COOLDOWN -> msg.send(player, "join.cooldown",
                    ph.add("time", plugin.nexus().time().formatMillis(plugin.jobs().cooldown(player, job, true))));
            case NO_PERMISSION -> msg.send(player, "join.no-permission", ph);
            case PAUSED -> msg.send(player, "error.paused");
            case NOT_LOADED -> msg.send(player, "error.not-loaded");
            case CANCELLED -> msg.send(player, "error.cancelled");
            default -> msg.send(player, "error.unknown-job", Placeholders.of("job", "?"));
        }
        return r == JobService.ChangeResult.OK;
    }

    public static boolean leave(NexusJobs plugin, Player player, Job job) {
        JobService.ChangeResult r = plugin.jobs().leave(player, job, false);
        Placeholders ph = plugin.jobs().placeholders(job, plugin.jobs().level(player.getUniqueId(), job));
        var msg = plugin.messages();
        switch (r) {
            case OK -> msg.send(player, plugin.settingsFile().getBoolean("switching.reset-progress-on-leave", false)
                    ? "leave.done-reset" : "leave.done", ph);
            case NOT_IN -> msg.send(player, "leave.not-in", ph);
            case COOLDOWN -> msg.send(player, "leave.cooldown",
                    ph.add("time", plugin.nexus().time().formatMillis(plugin.jobs().cooldown(player, job, false))));
            case NOT_LOADED -> msg.send(player, "error.not-loaded");
            case CANCELLED -> msg.send(player, "error.cancelled");
            default -> msg.send(player, "error.unknown-job", Placeholders.of("job", "?"));
        }
        return r == JobService.ChangeResult.OK;
    }
}
