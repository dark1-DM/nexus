package dev.nexus.network;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.logging.Level;

/**
 * The network layer other plugins use: a registry of servers, a signed message bus over the shared database (the "outbox"
 * transport), request/reply, cache invalidation, global lease locks, presence and player transfer.
 * <p>
 * Everything that touches the database blocks; the plugin calls {@link #heartbeat}, {@link #poll} and {@link #cleanup} from async
 * tasks. Message handlers run on the polling thread unless registered with {@code onMain}.
 */
public final class NetworkService {

    /** A handler of a bus channel. For requests the returned string is sent back; for plain messages it is ignored. */
    public interface Handler extends BiFunction<Message, NetworkService, String> {
    }

    private record Registered(Handler handler, boolean onMain) {
    }

    private final Plugin plugin;
    private final NetworkStore store;
    private volatile NetworkSettings settings;
    private volatile MessageSigner signer;
    private final LongSupplier clock;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Registered> handlers = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<String>> pending = new ConcurrentHashMap<>();
    private final Map<String, Long> seenNonces = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> e) {
            return size() > 5000;
        }
    };
    private final List<Consumer<String>> invalidationListeners = new CopyOnWriteArrayList<>();
    private volatile long lastMessageId;
    private volatile boolean started;
    private volatile boolean maintenance;
    private volatile Consumer<Boolean> maintenanceListener = on -> { };
    private volatile int rejected;
    private final Deque<String> recentRejections = new ArrayDeque<>();

    public NetworkService(Plugin plugin, NetworkStore store, NetworkSettings settings, LongSupplier clock) {
        this.plugin = plugin;
        this.store = store;
        this.clock = clock;
        update(settings);
    }

    /**
     * Applies new settings. Fails closed: when messages must be signed and the secret is missing or weak this throws and the
     * previous settings stay in force (a service that was just created has none, so it cannot be built at all).
     *
     * @throws IllegalStateException with the reason, never containing the secret
     */
    public void update(NetworkSettings settings) {
        boolean shared = store.shared();
        var problem = settings.secretProblem(shared);
        if (problem.isPresent()) {
            throw new IllegalStateException("network authentication is required" + (shared ? " (the database is shared between servers)" : "")
                    + " but " + problem.get() + ". Set security.secret to the same random text of at least " + SecretPolicy.MIN_LENGTH
                    + " characters on every server.");
        }
        this.settings = settings;
        this.signer = new MessageSigner(settings.secret());
    }

    public NetworkSettings settings() {
        return settings;
    }

    public NetworkStore store() {
        return store;
    }

    public String serverId() {
        return settings.serverId();
    }

    /** True when messages are signed and checked (a secret is configured). */
    public boolean signed() {
        return signer.enabled();
    }

    /** Called (on any thread) whenever this server's maintenance flag changes. */
    public void onMaintenanceChange(Consumer<Boolean> listener) {
        this.maintenanceListener = listener;
    }

    public boolean maintenance() {
        return maintenance;
    }

    /** Number of bus messages dropped for a bad signature, replay, skew or size since start. */
    public int rejectedCount() {
        return rejected;
    }

    public synchronized List<String> recentRejections() {
        return List.copyOf(recentRejections);
    }

    // ------------------------------------------------------------------ lifecycle

    /** Starts listening from now on: messages already in the outbox belong to the past. */
    public void start() throws SQLException {
        lastMessageId = store.maxMessageId();
        started = true;
        heartbeat();
    }

    public void stop() {
        started = false;
        try {
            store.clearServer(serverId());
            store.removeServer(serverId());
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not remove this server from the registry", e);
        }
        pending.values().forEach(f -> f.completeExceptionally(new IllegalStateException("network stopped")));
        pending.clear();
    }

    // ------------------------------------------------------------------ registry

    public void heartbeat() throws SQLException {
        int online = Bukkit.getOnlinePlayers().size();
        double tps = 20.0;
        try {
            double[] t = Bukkit.getTPS();
            tps = Math.min(20.0, t[0]);
        } catch (RuntimeException | LinkageError ignored) {
            // no TPS in this environment
        }
        NetworkSettings s = settings;
        store.heartbeat(new ServerInfo(s.serverId(), s.group(), java.util.Set.copyOf(s.tags()), s.connectHost(), s.connectPort(), maintenance,
                online, Bukkit.getMaxPlayers(), tps, Bukkit.getMinecraftVersion(), clock.getAsLong(), true));
    }

    public List<ServerInfo> servers() {
        try {
            return store.servers(clock.getAsLong(), settings.staleSeconds() * 1000L);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read the server list", e);
            return List.of();
        }
    }

    public Optional<ServerInfo> server(String id) {
        return servers().stream().filter(s -> s.id().equalsIgnoreCase(id)).findFirst();
    }

    /** Sets this server's maintenance flag, or another server's (it picks the change up from its next heartbeat... it is told over the bus). */
    public boolean setMaintenance(String serverId, boolean on) {
        try {
            if (serverId.equals(serverId())) {
                maintenance = on;
                maintenanceListener.accept(on);
                heartbeat();
                return true;
            }
            if (store.setMaintenance(serverId, on) == 0) {
                return false;
            }
            publish(serverId, "network.maintenance", on ? "on" : "off");
            return true;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not change maintenance mode", e);
            return false;
        }
    }

    // ------------------------------------------------------------------ bus: sending

    /** Handler for a channel. {@code onMain} runs it on the main thread (slower, but may use the Bukkit API). Names are lower-case dotted. */
    public void subscribe(String channel, boolean onMain, Handler handler) {
        handlers.put(channel, new Registered(handler, onMain));
    }

    public void unsubscribe(String channel) {
        handlers.remove(channel);
    }

    /** Plugin-friendly overload: handler gets only the message. */
    public void subscribe(String channel, boolean onMain, Consumer<Message> handler) {
        subscribe(channel, onMain, (m, n) -> {
            handler.accept(m);
            return null;
        });
    }

    /** Sends to a server id, {@code *} (every other server) or {@code group:<name>}. Blocks on the database; false when it could not be sent. */
    public boolean publish(String target, String channel, String payload) {
        return send(target, channel, payload, newNonce(), "") >= 0;
    }

    private long send(String target, String channel, String payload, String nonce, String replyTo) {
        if (payload == null) {
            payload = "";
        }
        if (payload.length() > settings.maxPayload()) {
            plugin.getLogger().warning("Message on '" + channel + "' dropped: payload over " + settings.maxPayload() + " characters.");
            return -1;
        }
        long now = clock.getAsLong();
        String sig = signer.sign(serverId(), target, channel, payload, nonce, replyTo, now);
        try {
            return store.insert(new Message(0, serverId(), target, channel, payload, nonce, replyTo, now, sig));
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not send a message on '" + channel + "'", e);
            return -1;
        }
    }

    /**
     * Sends a request and completes with the handler's answer, or exceptionally with a TimeoutException. The target must be one
     * server id (a reply from several servers would be ambiguous).
     */
    public CompletableFuture<String> request(String serverId, String channel, String payload, long timeoutMillis) {
        String nonce = "rq-" + newNonce();
        CompletableFuture<String> future = new CompletableFuture<>();
        pending.put(nonce, future);
        future.orTimeout(timeoutMillis, TimeUnit.MILLISECONDS).whenComplete((v, e) -> pending.remove(nonce));
        if (send(serverId, channel, payload, nonce, "") < 0) {
            pending.remove(nonce);
            future.completeExceptionally(new IllegalStateException("could not send the request"));
        }
        return future;
    }

    // ------------------------------------------------------------------ bus: receiving

    /** Reads new messages and dispatches them. Call about every poll interval from an async task. Returns how many were handled. */
    public int poll() {
        if (!started) {
            return 0;
        }
        List<Message> batch;
        try {
            batch = store.messagesFor(lastMessageId, serverId(), settings.group(), 200);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read the message bus", e);
            return 0;
        }
        int handled = 0;
        for (Message m : batch) {
            lastMessageId = Math.max(lastMessageId, m.id());
            if (accept(m)) {
                dispatch(m);
                handled++;
            }
        }
        return handled;
    }

    private boolean accept(Message m) {
        long now = clock.getAsLong();
        String problem = null;
        if (m.payload().length() > settings.maxPayload()) {
            problem = "too large";
        } else if (!signer.verify(m)) {
            problem = "bad signature";
        } else if (Math.abs(now - m.createdAt()) > settings.maxSkewSeconds() * 1000L) {
            problem = "clock skew or stale";
        } else {
            synchronized (seenNonces) {
                if (seenNonces.putIfAbsent(m.from() + "/" + m.nonce() + "/" + m.replyTo(), now) != null) {
                    problem = "replayed";
                }
            }
        }
        if (problem != null) {
            synchronized (this) {
                rejected++;
                recentRejections.addLast(problem + " from " + m.from() + " on " + m.channel());
                while (recentRejections.size() > 20) {
                    recentRejections.removeFirst();
                }
            }
            plugin.getLogger().warning("Dropped a bus message (" + problem + ") from '" + m.from() + "' on '" + m.channel() + "'.");
            return false;
        }
        return true;
    }

    private void dispatch(Message m) {
        if (!m.replyTo().isEmpty()) {
            CompletableFuture<String> f = pending.remove(m.replyTo());
            if (f != null) {
                f.complete(m.payload());
            }
            return;
        }
        if (m.channel().equals("network.maintenance")) {
            maintenance = m.payload().equals("on");
            maintenanceListener.accept(maintenance);
            try {
                heartbeat();
            } catch (SQLException ignored) {
                // the next heartbeat tells the registry
            }
            return;
        }
        if (m.channel().equals("network.invalidate")) {
            invalidationListeners.forEach(l -> l.accept(m.payload()));
            return;
        }
        Registered r = handlers.get(m.channel());
        if (r == null) {
            return;
        }
        Runnable run = () -> {
            String answer;
            try {
                answer = r.handler().apply(m, this);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Handler of '" + m.channel() + "' failed", e);
                answer = null;
            }
            if (m.nonce().startsWith("rq-") && answer != null) {
                send(m.from(), m.channel(), answer, newNonce(), m.nonce());
            }
        };
        if (r.onMain()) {
            Bukkit.getScheduler().runTask(plugin, run);
        } else {
            run.run();
        }
    }

    private String newNonce() {
        byte[] b = new byte[12];
        random.nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    // ------------------------------------------------------------------ cache invalidation

    /** Tells every other server that {@code key} changed; their listeners clear what they cached. */
    public boolean invalidate(String key) {
        return publish("*", "network.invalidate", key);
    }

    public void onInvalidate(Consumer<String> listener) {
        invalidationListeners.add(listener);
    }

    // ------------------------------------------------------------------ locks

    /** Takes or renews a named lease held by this server. False when another server holds it. Blocks. */
    public boolean lock(String name, long ttlSeconds) {
        try {
            return store.acquire(name, serverId(), ttlSeconds * 1000L);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not take lock " + name, e);
            return false;
        }
    }

    public boolean unlock(String name) {
        try {
            return store.release(name, serverId());
        } catch (SQLException e) {
            return false;
        }
    }

    /**
     * Runs {@code job} only on the one server that wins the lease for {@code name}; others skip it. The lease is held for
     * {@code ttlSeconds} (not released) so a job scheduled on every server at the same time runs once per period.
     */
    public boolean runOnce(String name, long ttlSeconds, Runnable job) {
        if (lock(name, ttlSeconds)) {
            job.run();
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ presence

    public void playerJoined(Player p) {
        try {
            store.setPresent(p.getUniqueId(), p.getName(), serverId());
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not record presence of " + p.getName(), e);
        }
    }

    public void playerLeft(UUID id) {
        try {
            store.setAbsent(id, serverId());
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not clear presence", e);
        }
    }

    public Optional<NetworkStore.Presence> find(String nameOrUuid) {
        try {
            return store.find(nameOrUuid);
        } catch (SQLException e) {
            return Optional.empty();
        }
    }

    public List<NetworkStore.Presence> onlinePlayers() {
        try {
            return store.online();
        } catch (SQLException e) {
            return List.of();
        }
    }

    // ------------------------------------------------------------------ transfer

    /** Why a transfer could not start. */
    public enum TransferResult { STARTED, UNKNOWN_SERVER, SERVER_OFFLINE, MAINTENANCE, NO_ADDRESS, SAME_SERVER, ERROR }

    /**
     * Sends a player to another server. The player's data is flushed first, a transfer record tells the target who is coming,
     * then the client is told to connect (Paper's transfer packet: the target needs {@code accepts-transfers=true}).
     * Call on the main thread; the database work is quick but blocking.
     */
    public TransferResult transfer(Player player, String targetId) {
        TransferResult r = prepareTransfer(player, targetId);
        if (r == TransferResult.STARTED) {
            ServerInfo t = server(targetId).orElseThrow();
            player.transfer(t.host(), t.port());
        }
        return r;
    }

    /** Everything {@link #transfer} does except telling the client to reconnect: checks the target and writes the transfer record. */
    public TransferResult prepareTransfer(Player player, String targetId) {
        if (targetId.equalsIgnoreCase(serverId())) {
            return TransferResult.SAME_SERVER;
        }
        Optional<ServerInfo> target = server(targetId);
        if (target.isEmpty()) {
            return TransferResult.UNKNOWN_SERVER;
        }
        ServerInfo t = target.get();
        if (!t.online()) {
            return TransferResult.SERVER_OFFLINE;
        }
        if (t.maintenance() && !player.hasPermission("nexusnetwork.maintenance.bypass")) {
            return TransferResult.MAINTENANCE;
        }
        if (t.host().isEmpty()) {
            return TransferResult.NO_ADDRESS;
        }
        try {
            dev.nexus.core.api.Nexus.api().database().awaitQueued(3000);
            store.startTransfer(player.getUniqueId(), serverId(), t.id(), clock.getAsLong() + 30_000L);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not start the transfer of " + player.getName(), e);
            return TransferResult.ERROR;
        }
        return TransferResult.STARTED;
    }

    /** On join: returns the server a player was transferred from, if a transfer to this server was waiting. */
    public Optional<String> arrivedFrom(UUID player) {
        try {
            return store.consumeTransfer(player, serverId(), clock.getAsLong());
        } catch (SQLException e) {
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------ housekeeping

    /** Deletes old messages and the presence rows of servers that stopped answering. */
    public void cleanup() {
        try {
            store.purgeMessages(clock.getAsLong() - settings.messageTtlSeconds() * 1000L);
            for (ServerInfo s : store.servers(clock.getAsLong(), settings.staleSeconds() * 1000L)) {
                if (!s.online() && clock.getAsLong() - s.lastHeartbeat() > settings.staleSeconds() * 3000L) {
                    store.clearServer(s.id());
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Network housekeeping failed", e);
        }
    }
}
