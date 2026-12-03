package dev.nexus.spawn;

import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * New-player onboarding: the steps under {@code onboarding.steps} in config.yml run one after another for a player
 * on their first join. A step waits {@code delay-seconds}, then sends a message key from messages.yml (which may
 * hold [title], [actionbar] and [sound] lines), runs console and player commands. Leaving the server stops it.
 */
public final class Onboarding implements Listener {

    /** One step of the onboarding. */
    public record Step(int delayTicks, String message, List<String> commands, List<String> playerCommands) {
    }

    private final NexusSpawn plugin;
    private final Map<UUID, BukkitTask> running = new ConcurrentHashMap<>();

    public Onboarding(NexusSpawn plugin) {
        this.plugin = plugin;
    }

    public boolean enabled() {
        return plugin.settingsFile().getBoolean("onboarding.enabled", true);
    }

    public List<Step> steps() {
        List<Step> out = new ArrayList<>();
        List<Map<?, ?>> raw = plugin.settingsFile().raw().getMapList("onboarding.steps");
        for (Map<?, ?> m : raw) {
            Object delay = m.get("delay-seconds");
            double seconds = delay instanceof Number n ? n.doubleValue() : 0;
            Object message = m.get("message");
            out.add(new Step((int) Math.max(0, Math.round(seconds * 20)),
                    message == null ? "" : message.toString(), strings(m.get("commands")), strings(m.get("player-commands"))));
        }
        return out;
    }

    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> list) {
            list.forEach(x -> out.add(String.valueOf(x)));
        } else if (o != null) {
            out.add(o.toString());
        }
        return out;
    }

    public boolean isRunning(Player player) {
        return running.containsKey(player.getUniqueId());
    }

    /** Starts (or restarts) the onboarding for a player. False when it is off or has no steps. */
    public boolean start(Player player) {
        stop(player.getUniqueId());
        List<Step> steps = steps();
        if (steps.isEmpty()) {
            return false;
        }
        schedule(player, steps, 0);
        return true;
    }

    private void schedule(Player player, List<Step> steps, int index) {
        if (index >= steps.size()) {
            running.remove(player.getUniqueId());
            return;
        }
        Step step = steps.get(index);
        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) {
                running.remove(player.getUniqueId());
                return;
            }
            run(player, step);
            schedule(player, steps, index + 1);
        }, Math.max(1, step.delayTicks()));
        running.put(player.getUniqueId(), task);
    }

    private void run(Player player, Step step) {
        Placeholders ph = Placeholders.create().add("player", player.getName())
                .add("online", plugin.getServer().getOnlinePlayers().size());
        if (!step.message().isBlank() && plugin.messages().exists(step.message())) {
            plugin.messages().send(player, step.message(), ph);
        }
        for (String command : step.commands()) {
            plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), fill(command, player));
        }
        for (String command : step.playerCommands()) {
            player.performCommand(fill(command, player));
        }
    }

    private static String fill(String command, Player player) {
        String c = command.replace("{player}", player.getName()).replace("{uuid}", player.getUniqueId().toString());
        return c.startsWith("/") ? c.substring(1) : c;
    }

    public void stop(UUID uuid) {
        BukkitTask task = running.remove(uuid);
        if (task != null) {
            task.cancel();
        }
    }

    public void stopAll() {
        running.values().forEach(BukkitTask::cancel);
        running.clear();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        stop(event.getPlayer().getUniqueId());
    }
}
