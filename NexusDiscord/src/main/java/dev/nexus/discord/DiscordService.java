package dev.nexus.discord;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.discord.transport.Transport;
import dev.nexus.discord.transport.WebhookTransport;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** Picks the transport for each channel, renders formats and posts events. Safe to call from any thread. */
public final class DiscordService {

    /** Events whose "auto" setting means: only when DiscordSRV is not the transport (it posts them itself). */
    public static final Set<String> AUTO_EVENTS = Set.of("join", "leave", "chat");

    /** Looks up environment variables for {@code env:} webhook URLs (replaceable in tests). */
    static Function<String, String> environment = System::getenv;

    private final NexusDiscord plugin;
    private volatile WebhookTransport webhook;
    private volatile Transport discordsrv;

    public DiscordService(NexusDiscord plugin) {
        this.plugin = plugin;
        rebuildWebhook();
    }

    private ConfigFile config() {
        return plugin.settingsFile();
    }

    /** Creates the webhook transport from the current settings (after a reload). */
    public void rebuildWebhook() {
        WebhookTransport old = webhook;
        webhook = new WebhookTransport(config().getInt("transport.queue-size", 500),
                config().getInt("transport.timeout-seconds", 10), config().getBoolean("transport.allow-local-webhooks", false),
                msg -> plugin.getLogger().warning(msg));
        if (old != null) {
            // the old transport finishes its queue in the background; never wait on the server thread
            Thread retire = new Thread(() -> {
                old.flush(config().getInt("transport.reload-drain-millis", 5000));
                old.close();
            }, "NexusDiscord-webhook-retire");
            retire.setDaemon(true);
            retire.start();
        }
    }

    public void setDiscordSrv(Transport transport) {
        this.discordsrv = transport;
    }

    public Transport discordSrv() {
        return discordsrv;
    }

    public WebhookTransport webhook() {
        return webhook;
    }

    public String mode() {
        String m = config().getString("transport.mode", "auto").toLowerCase(Locale.ROOT);
        return m.equals("discordsrv") || m.equals("webhook") ? m : "auto";
    }

    /** True when DiscordSRV is used for messages (installed and allowed by the mode). */
    public boolean usesDiscordSrv() {
        return discordsrv != null && !mode().equals("webhook");
    }

    /** What /ndiscord status shows as the transport. */
    public String transportName() {
        return switch (mode()) {
            case "discordsrv" -> discordsrv == null ? "none (DiscordSRV missing)" : "discordsrv";
            case "webhook" -> "webhook";
            default -> discordsrv == null ? "webhook" : "discordsrv + webhook";
        };
    }

    /** The configured channel, or null when it does not exist. */
    public Target target(String channel) {
        if (channel == null || config().getSection("channels." + channel) == null) {
            return null;
        }
        String webhookUrl = secret(config().getString("channels." + channel + ".webhook", ""));
        return new Target(channel, config().getString("channels." + channel + ".discordsrv", "").trim(), webhookUrl);
    }

    public List<String> channels() {
        return new ArrayList<>(config().getKeys("channels"));
    }

    /** {@code env:NAME} reads the environment variable NAME; anything else is used as written. */
    static String secret(String raw) {
        String v = raw == null ? "" : raw.trim();
        if (v.regionMatches(true, 0, "env:", 0, 4)) {
            String value = environment.apply(v.substring(4).trim());
            return value == null ? "" : value.trim();
        }
        return v;
    }

    /** The transport a message to this channel uses, or null when none can deliver it. */
    public Transport transportFor(Target target) {
        if (target == null) {
            return null;
        }
        Transport srv = discordsrv;
        WebhookTransport hook = webhook;
        return switch (mode()) {
            case "discordsrv" -> srv != null && srv.supports(target) ? srv : null;
            case "webhook" -> hook.supports(target) ? hook : null;
            default -> srv != null && srv.supports(target) ? srv : hook.supports(target) ? hook : null;
        };
    }

    /** Whether an event in config.yml 'events' is switched on ("auto" = only when DiscordSRV isn't posting it). */
    public boolean enabled(String event) {
        Object v = config().raw().get("events." + event + ".enabled");
        if (v instanceof Boolean b) {
            return b;
        }
        if (v != null && String.valueOf(v).equalsIgnoreCase("auto")) {
            return !usesDiscordSrv();
        }
        return v != null && Boolean.parseBoolean(String.valueOf(v));
    }

    /** Values every format knows: {server}, {online}, {max}. */
    public Formats.Values base() {
        return new Formats.Values().raw("server", Formats.escape(plugin.formats().serverName()))
                .raw("online", ServerInfo.visibleCount()).raw("max", Bukkit.getMaxPlayers());
    }

    /** {avatar}-style head URL for a player. */
    public String avatar(UUID uuid, String name) {
        return config().getString("avatar-url", "https://mc-heads.net/avatar/{uuid}/64")
                .replace("{uuid}", uuid == null ? "" : uuid.toString().replace("-", ""))
                .replace("{player}", name == null ? "" : name);
    }

    public String avatar(OfflinePlayer player) {
        return avatar(player.getUniqueId(), player.getName());
    }

    /**
     * Posts an event if it is switched on: renders its format with the values and sends it to its channel.
     * Completes with the Discord message id, or null when nothing was sent.
     */
    public CompletableFuture<String> post(String event, Formats.Values values) {
        return post(event, values, null, null);
    }

    /** Like {@link #post(String, Formats.Values)}; webhooks show {@code senderName}/{@code senderAvatar} when given. */
    public CompletableFuture<String> post(String event, Formats.Values values, String senderName, String senderAvatar) {
        if (!enabled(event)) {
            return CompletableFuture.completedFuture(null);
        }
        String channel = config().getString("events." + event + ".channel", "events");
        String format = config().getString("events." + event + ".format", event);
        DiscordMessage message = plugin.formats().render(format, values);
        if (message == null) {
            return CompletableFuture.completedFuture(null);
        }
        if (senderName != null) {
            message = message.withSender(senderName, senderAvatar);
        }
        return send(channel, message);
    }

    /** Sends a message to a channel. Completes with the message id, null when the channel has no usable target. */
    public CompletableFuture<String> send(String channel, DiscordMessage message) {
        Transport t = transportFor(target(channel));
        if (t == null || message == null) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<String> f = t.send(target(channel), message);
        return f.exceptionally(e -> null);
    }

    /** Stops the transports, waiting at most {@code millis} for queued messages. */
    public void shutdown(long millis) {
        long start = System.currentTimeMillis();
        Transport srv = discordsrv;
        if (srv != null) {
            srv.flush(millis);
        }
        webhook.flush(Math.max(0, millis - (System.currentTimeMillis() - start)));
        webhook.close();
        if (srv != null) {
            srv.close();
        }
    }

    // ---------------------------------------------------------------- status counters

    public long sent() {
        return webhook.sentCount() + (discordsrv instanceof Counted c ? c.sentCount() : 0);
    }

    public long failed() {
        return webhook.failedCount() + (discordsrv instanceof Counted c ? c.failedCount() : 0);
    }

    public long dropped() {
        return webhook.droppedCount() + (discordsrv instanceof Counted c ? c.droppedCount() : 0);
    }

    public int queued() {
        return webhook.queued() + (discordsrv instanceof Counted c ? c.queued() : 0);
    }

    public String lastError() {
        String e = discordsrv instanceof Counted c ? c.lastError() : "";
        return e.isEmpty() ? webhook.lastError() : e;
    }

    /** A transport that counts what it did (for /ndiscord status). */
    public interface Counted {
        long sentCount();

        long failedCount();

        long droppedCount();

        int queued();

        String lastError();
    }
}
