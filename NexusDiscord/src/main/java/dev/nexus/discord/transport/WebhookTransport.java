package dev.nexus.discord.transport;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.nexus.discord.DiscordMessage;
import dev.nexus.discord.Target;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Discord webhooks over HTTPS (java.net.http) on one background thread. Messages to one webhook are sent in order,
 * a bounded queue per webhook drops the oldest message when full, rate limits (429) are waited out and server errors
 * retried, up to 3 attempts. Webhook URLs are never logged; errors name the channel instead.
 */
public final class WebhookTransport implements Transport, dev.nexus.discord.DiscordService.Counted {

    private static final Pattern DISCORD = Pattern.compile(
            "^https://(?:(?:canary|ptb)\\.)?discord(?:app)?\\.com/api(?:/v\\d+)?/webhooks/\\d+/[A-Za-z0-9_.-]+$");
    private static final Pattern LOCAL = Pattern.compile("^http://(?:localhost|127\\.0\\.0\\.1)(?::\\d+)?/.+$");

    private record Job(Target target, String method, String messageId, JsonObject body, CompletableFuture<String> result) {
    }

    private final HttpClient http;
    private final ExecutorService worker;
    private final Map<String, Deque<Job>> queues = new HashMap<>();
    private final int queueSize;
    private final Duration timeout;
    private final boolean allowLocal;
    private final Consumer<String> warn;
    private final AtomicLong sent = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private volatile String lastError = "";
    private boolean draining;

    public WebhookTransport(int queueSize, int timeoutSeconds, boolean allowLocal, Consumer<String> warn) {
        this.queueSize = Math.max(1, queueSize);
        this.timeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
        this.allowLocal = allowLocal;
        this.warn = warn;
        this.worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "NexusDiscord-webhooks");
            t.setDaemon(true);
            return t;
        });
        this.http = HttpClient.newBuilder().connectTimeout(this.timeout).build();
    }

    /** True when the URL is a Discord webhook URL (or a local test URL when allowed). */
    public boolean valid(String url) {
        return url != null && (DISCORD.matcher(url).matches() || (allowLocal && LOCAL.matcher(url).matches()));
    }

    @Override
    public String name() {
        return "webhook";
    }

    @Override
    public boolean ready() {
        return true;
    }

    @Override
    public boolean supports(Target target) {
        return target.hasWebhook() && valid(target.webhook());
    }

    @Override
    public CompletableFuture<String> send(Target target, DiscordMessage message) {
        return enqueue(new Job(target, "POST", null, json(message), new CompletableFuture<>()));
    }

    @Override
    public CompletableFuture<Boolean> edit(Target target, String messageId, DiscordMessage message) {
        JsonObject body = json(message);
        body.remove("username");
        body.remove("avatar_url");
        return enqueue(new Job(target, "PATCH", messageId, body, new CompletableFuture<>()))
                .thenApply(id -> id != null);
    }

    private CompletableFuture<String> enqueue(Job job) {
        if (!supports(job.target())) {
            job.result().completeExceptionally(new IllegalStateException("channel " + job.target().name() + " has no valid webhook"));
            return job.result();
        }
        synchronized (queues) {
            Deque<Job> q = queues.computeIfAbsent(job.target().webhook(), k -> new ArrayDeque<>());
            if (q.size() >= queueSize) {
                Job old = q.pollFirst();
                dropped.incrementAndGet();
                if (old != null) {
                    old.result().completeExceptionally(new IllegalStateException("dropped: queue full"));
                }
            }
            q.addLast(job);
            if (!draining) {
                draining = true;
                worker.execute(this::drain);
            }
        }
        return job.result();
    }

    /** Sends queued jobs one by one (on the worker thread). */
    private void drain() {
        while (true) {
            Job job;
            synchronized (queues) {
                job = null;
                for (Deque<Job> q : queues.values()) {
                    if (!q.isEmpty()) {
                        job = q.pollFirst();
                        break;
                    }
                }
                if (job == null) {
                    draining = false;
                    return;
                }
            }
            run(job);
        }
    }

    private void run(Job job) {
        String base = job.target().webhook();
        String url = job.method().equals("PATCH") ? base + "/messages/" + job.messageId() : base + "?wait=true";
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                        .header("Content-Type", "application/json").header("User-Agent", "NexusDiscord (Minecraft server)")
                        .method(job.method(), HttpRequest.BodyPublishers.ofString(job.body().toString())).build();
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                int code = response.statusCode();
                if (code == 429) {
                    sleep(retryAfter(response));
                    continue;
                }
                if (code >= 500) {
                    sleep(1000L * attempt);
                    continue;
                }
                if (code == 404 && job.method().equals("PATCH")) {
                    job.result().complete(null); // the message was deleted
                    return;
                }
                if (code >= 200 && code < 300) {
                    sent.incrementAndGet();
                    job.result().complete(messageId(response.body(), job.messageId()));
                    return;
                }
                fail(job, "Discord answered " + code + " for channel " + job.target().name() + ": " + shortBody(response.body()));
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail(job, "interrupted while sending to channel " + job.target().name());
                return;
            } catch (Exception e) {
                if (attempt == 3) {
                    fail(job, "could not reach Discord for channel " + job.target().name() + ": " + e.getClass().getSimpleName());
                    return;
                }
                sleep(1000L * attempt);
            }
        }
        fail(job, "gave up on channel " + job.target().name() + " after 3 attempts (rate limited or Discord errors)");
    }

    private void fail(Job job, String reason) {
        failed.incrementAndGet();
        lastError = reason;
        warn.accept(reason);
        job.result().completeExceptionally(new IllegalStateException(reason));
    }

    private static long retryAfter(HttpResponse<String> response) {
        try {
            JsonObject o = JsonParser.parseString(response.body()).getAsJsonObject();
            if (o.has("retry_after")) {
                return (long) Math.ceil(o.get("retry_after").getAsDouble() * 1000);
            }
        } catch (RuntimeException ignored) {
            // fall back to the header
        }
        return response.headers().firstValue("Retry-After").map(v -> {
            try {
                return (long) Math.ceil(Double.parseDouble(v) * 1000);
            } catch (NumberFormatException e) {
                return 1000L;
            }
        }).orElse(1000L);
    }

    private static String messageId(String body, String fallback) {
        try {
            JsonObject o = JsonParser.parseString(body).getAsJsonObject();
            return o.has("id") ? o.get("id").getAsString() : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static String shortBody(String body) {
        String b = body == null ? "" : body.replaceAll("\\s+", " ");
        return b.length() > 160 ? b.substring(0, 160) + "…" : b;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(Math.min(Math.max(50, millis), 30_000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The JSON body Discord expects. Mentions are always switched off. */
    static JsonObject json(DiscordMessage m) {
        JsonObject o = new JsonObject();
        if (m.content() != null && !m.content().isBlank()) {
            o.addProperty("content", m.content());
        }
        if (m.username() != null && !m.username().isBlank()) {
            o.addProperty("username", m.username());
        }
        if (m.avatarUrl() != null && !m.avatarUrl().isBlank()) {
            o.addProperty("avatar_url", m.avatarUrl());
        }
        JsonArray embeds = new JsonArray();
        if (m.embed() != null) {
            embeds.add(embed(m.embed()));
        }
        o.add("embeds", embeds);
        JsonObject mentions = new JsonObject();
        mentions.add("parse", new JsonArray());
        o.add("allowed_mentions", mentions);
        return o;
    }

    private static JsonObject embed(DiscordMessage.Embed e) {
        JsonObject o = new JsonObject();
        put(o, "title", e.title());
        put(o, "description", e.description());
        put(o, "url", e.url());
        if (e.color() >= 0) {
            o.addProperty("color", e.color());
        }
        if (!e.authorName().isEmpty()) {
            JsonObject a = new JsonObject();
            a.addProperty("name", e.authorName());
            put(a, "icon_url", e.authorIcon());
            put(a, "url", e.authorUrl());
            o.add("author", a);
        }
        if (!e.thumbnail().isEmpty()) {
            JsonObject t = new JsonObject();
            t.addProperty("url", e.thumbnail());
            o.add("thumbnail", t);
        }
        if (!e.image().isEmpty()) {
            JsonObject t = new JsonObject();
            t.addProperty("url", e.image());
            o.add("image", t);
        }
        if (!e.fields().isEmpty()) {
            JsonArray fields = new JsonArray();
            for (DiscordMessage.Field f : e.fields()) {
                JsonObject fo = new JsonObject();
                fo.addProperty("name", f.name());
                fo.addProperty("value", f.value());
                fo.addProperty("inline", f.inline());
                fields.add(fo);
            }
            o.add("fields", fields);
        }
        if (!e.footer().isEmpty()) {
            JsonObject f = new JsonObject();
            f.addProperty("text", e.footer());
            put(f, "icon_url", e.footerIcon());
            o.add("footer", f);
        }
        if (e.timestamp() != null) {
            o.addProperty("timestamp", DateTimeFormatter.ISO_INSTANT.format(e.timestamp()));
        }
        return o;
    }

    private static void put(JsonObject o, String key, String value) {
        if (value != null && !value.isEmpty()) {
            o.addProperty(key, value);
        }
    }

    @Override
    public void flush(long millis) {
        long end = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < end) {
            synchronized (queues) {
                if (!draining) {
                    return;
                }
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @Override
    public void close() {
        worker.shutdown();
        try {
            worker.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        worker.shutdownNow();
    }

    @Override
    public long sentCount() {
        return sent.get();
    }

    @Override
    public long failedCount() {
        return failed.get();
    }

    @Override
    public long droppedCount() {
        return dropped.get();
    }

    @Override
    public int queued() {
        synchronized (queues) {
            return queues.values().stream().mapToInt(Deque::size).sum();
        }
    }

    @Override
    public String lastError() {
        return lastError;
    }
}
