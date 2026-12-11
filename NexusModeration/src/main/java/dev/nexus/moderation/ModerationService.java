package dev.nexus.moderation;

import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.network.Message;
import dev.nexus.network.NetworkService;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

/** Issues, lifts and checks punishments. Everything that touches players runs on the main thread. */
public final class ModerationService {

    public static final UUID CONSOLE = new UUID(0, 0);

    private final Plugin plugin;
    private final ModerationStore store;
    private final MessageBundle messages;
    private volatile ModerationSettings settings;
    private final Map<UUID, Punishment> mutes = new ConcurrentHashMap<>();
    private final Map<UUID, Long> reportCooldown = new ConcurrentHashMap<>();
    private volatile NetworkService network;

    public ModerationService(Plugin plugin, ModerationStore store, MessageBundle messages, ModerationSettings settings) {
        this.plugin = plugin;
        this.store = store;
        this.messages = messages;
        this.settings = settings;
    }

    public ModerationStore store() {
        return store;
    }

    public ModerationSettings settings() {
        return settings;
    }

    public void update(ModerationSettings s) {
        this.settings = s;
    }

    /** Several servers on one database: a ban or mute on one takes effect on the others within a second. */
    public void attach(NetworkService net) {
        this.network = net;
        net.subscribe("moderation.changed", false, (Message m) -> {
            if (m.from().equals(net.serverId())) {
                return;
            }
            try {
                UUID id = UUID.fromString(m.payload());
                plugin.getServer().getScheduler().runTask(plugin, () -> refresh(id));
            } catch (IllegalArgumentException ignored) {
                // malformed: drop
            }
        });
    }

    public void detach() {
        NetworkService net = network;
        if (net != null) {
            net.unsubscribe("moderation.changed");
            network = null;
        }
    }

    /** Re-reads the player's active ban and mute (used after another server changed them). */
    public void refresh(UUID id) {
        long now = System.currentTimeMillis();
        store.active(id, PunishmentType.MUTE, now).thenAccept(o -> {
            if (o.isPresent()) {
                mutes.put(id, o.get());
            } else {
                mutes.remove(id);
            }
        });
        store.active(id, PunishmentType.BAN, now).thenAccept(o -> o.ifPresent(ban ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    Player p = plugin.getServer().getPlayer(id);
                    if (p != null) {
                        p.kick(banScreen(ban));
                    }
                })));
    }

    // ---- reads ----

    public Optional<Punishment> mute(UUID id) {
        Punishment p = mutes.get(id);
        if (p == null) {
            return Optional.empty();
        }
        if (!p.active(System.currentTimeMillis())) {
            mutes.remove(id, p);
            return Optional.empty();
        }
        return Optional.of(p);
    }

    public void cacheMute(UUID id, Punishment p) {
        mutes.put(id, p);
    }

    public void forget(UUID id) {
        mutes.remove(id);
        reportCooldown.remove(id);
    }

    public Component banScreen(Punishment p) {
        return messages.get("screen.ban", Placeholders.create().add("reason", p.reason()).add("staff", p.staffName())
                .add("duration", p.permanent() ? "permanent" : Durations.format(p.expiresAt() - System.currentTimeMillis()))
                .add("id", p.id()));
    }

    // ---- writes ----

    /** Issues a punishment. The future completes on the main thread (or off it when the plugin is shutting down). */
    public CompletableFuture<Punishment> issue(PunishmentType type, UUID target, String targetName, CommandSender staff, String reason, long durationMs) {
        long now = System.currentTimeMillis();
        UUID staffId = staff instanceof Player p ? p.getUniqueId() : CONSOLE;
        String staffName = staff instanceof Player p ? p.getName() : "Console";
        String why = reason == null || reason.isBlank() ? settings.defaultReason() : reason.length() > 400 ? reason.substring(0, 400) : reason;
        long expires = type.lasting() && durationMs > 0 ? now + durationMs : 0;
        Punishment draft = new Punishment(0, type, target, targetName, staffId, staffName, why, now, expires, 0, "");
        CompletableFuture<Punishment> out = new CompletableFuture<>();
        CompletableFuture<Integer> prior = type == PunishmentType.BAN || type == PunishmentType.MUTE
                ? store.lift(target, type, staffName, now) : CompletableFuture.completedFuture(0);
        prior.thenCompose(x -> store.insert(draft)).whenComplete((id, error) -> {
            if (error != null) {
                out.completeExceptionally(error);
                return;
            }
            Punishment saved = new Punishment(id, type, target, targetName, staffId, staffName, why, now, expires, 0, "");
            runMain(() -> {
                applyIssued(saved);
                out.complete(saved);
            });
        });
        return out;
    }

    private void applyIssued(Punishment p) {
        if (p.type() == PunishmentType.MUTE) {
            mutes.put(p.target(), p);
        }
        Player online = plugin.getServer().getPlayer(p.target());
        Placeholders ph = describe(p);
        if (online != null) {
            switch (p.type()) {
                case BAN -> online.kick(banScreen(p));
                case KICK -> online.kick(messages.get("screen.kick", ph));
                case MUTE -> messages.send(online, "notice.muted", ph);
                case WARN -> messages.send(online, "notice.warned", ph);
            }
        }
        announce(p, ph);
        plugin.getServer().getPluginManager().callEvent(new PunishmentEvent(p, false));
        publish(p.target());
        if (p.type() == PunishmentType.WARN) {
            escalate(p);
        }
    }

    private void escalate(Punishment warn) {
        ModerationSettings s = settings;
        if (s.escalation().isEmpty()) {
            return;
        }
        long since = System.currentTimeMillis() - s.warnWindowDays() * 86_400_000L;
        store.countWarns(warn.target(), since).thenAccept(count -> {
            ModerationSettings.Step hit = null;
            for (ModerationSettings.Step step : s.escalation()) {
                if (count == step.warns()) {
                    hit = step;
                }
            }
            if (hit != null) {
                ModerationSettings.Step step = hit;
                runMain(() -> issue(step.action(), warn.target(), warn.targetName(), plugin.getServer().getConsoleSender(),
                        "Automatic: " + count + " warnings", step.durationMs()));
            }
        });
    }

    /** Lifts the active ban or mute. Completes with how many were lifted. */
    public CompletableFuture<Integer> lift(PunishmentType type, UUID target, String targetName, CommandSender staff) {
        long now = System.currentTimeMillis();
        String by = staff instanceof Player p ? p.getName() : "Console";
        CompletableFuture<Integer> out = new CompletableFuture<>();
        store.lift(target, type, by, now).whenComplete((n, error) -> {
            if (error != null) {
                out.completeExceptionally(error);
                return;
            }
            runMain(() -> {
                if (n > 0) {
                    if (type == PunishmentType.MUTE) {
                        mutes.remove(target);
                        Player online = plugin.getServer().getPlayer(target);
                        if (online != null) {
                            messages.send(online, "notice.unmuted");
                        }
                    }
                    Punishment lifted = new Punishment(0, type, target, targetName, CONSOLE, by, "", now, 0, now, by);
                    plugin.getServer().getPluginManager().callEvent(new PunishmentEvent(lifted, true));
                    publish(target);
                }
                out.complete(n);
            });
        });
        return out;
    }

    public CompletableFuture<Integer> clearWarns(UUID target, CommandSender staff) {
        String by = staff instanceof Player p ? p.getName() : "Console";
        return store.clearWarns(target, by, System.currentTimeMillis());
    }

    // ---- reports ----

    public enum ReportOutcome { FILED, COOLDOWN, TOO_MANY, SELF }

    public CompletableFuture<ReportOutcome> report(Player reporter, UUID target, String targetName, String reason) {
        if (reporter.getUniqueId().equals(target)) {
            return CompletableFuture.completedFuture(ReportOutcome.SELF);
        }
        long now = System.currentTimeMillis();
        Long last = reportCooldown.get(reporter.getUniqueId());
        if (last != null && now - last < settings.reportCooldownSeconds() * 1000L) {
            return CompletableFuture.completedFuture(ReportOutcome.COOLDOWN);
        }
        reportCooldown.put(reporter.getUniqueId(), now);
        String why = reason.length() > 400 ? reason.substring(0, 400) : reason;
        return store.openReportsBy(reporter.getUniqueId()).thenCompose(open -> {
            if (open >= settings.reportMax()) {
                return CompletableFuture.completedFuture(ReportOutcome.TOO_MANY);
            }
            return store.insertReport(new Report(0, reporter.getUniqueId(), reporter.getName(), target, targetName, why, now, 0, ""))
                    .thenApply(id -> {
                        runMain(() -> alertStaff("alert.report", Placeholders.create().add("reporter", reporter.getName())
                                .add("target", targetName).add("reason", why).add("id", id)));
                        return ReportOutcome.FILED;
                    });
        });
    }

    // ---- helpers ----

    public Placeholders describe(Punishment p) {
        return Placeholders.create().add("player", p.targetName()).add("staff", p.staffName()).add("reason", p.reason())
                .add("type", p.type().name().toLowerCase(java.util.Locale.ROOT)).add("id", p.id())
                .add("duration", p.permanent() ? "permanent" : Durations.format(p.expiresAt() - p.createdAt()));
    }

    private void announce(Punishment p, Placeholders ph) {
        if (!settings.alertStaff()) {
            return;
        }
        alertStaff("alert." + p.type().name().toLowerCase(java.util.Locale.ROOT), ph);
    }

    public void alertStaff(String key, Placeholders ph) {
        for (Player online : plugin.getServer().getOnlinePlayers()) {
            if (online.hasPermission("nexusmoderation.alerts")) {
                messages.send(online, key, ph);
            }
        }
        Bukkit.getConsoleSender().sendMessage(messages.get(key, ph));
    }

    private void publish(UUID target) {
        NetworkService net = network;
        if (net != null) {
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> net.publish("*", "moderation.changed", target.toString()));
        }
    }

    private void runMain(Runnable r) {
        if (!plugin.isEnabled()) {
            r.run();
        } else if (plugin.getServer().isPrimaryThread()) {
            r.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, r);
        }
    }

    public List<String> blockedCommands() {
        return settings.mutedCommands();
    }
}
