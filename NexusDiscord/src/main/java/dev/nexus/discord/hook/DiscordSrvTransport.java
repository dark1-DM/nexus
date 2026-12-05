package dev.nexus.discord.hook;

import dev.nexus.discord.DiscordMessage;
import dev.nexus.discord.DiscordService;
import dev.nexus.discord.Target;
import dev.nexus.discord.transport.Transport;
import github.scarsz.discordsrv.DiscordSRV;
import github.scarsz.discordsrv.dependencies.jda.api.EmbedBuilder;
import github.scarsz.discordsrv.dependencies.jda.api.MessageBuilder;
import github.scarsz.discordsrv.dependencies.jda.api.entities.Message;
import github.scarsz.discordsrv.dependencies.jda.api.entities.TextChannel;
import github.scarsz.discordsrv.util.DiscordUtil;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Sends through DiscordSRV's bot (JDA). Only loaded when DiscordSRV is installed. Messages sent before DiscordSRV is
 * connected wait in a bounded queue and go out when it is ready.
 */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class DiscordSrvTransport implements Transport, DiscordService.Counted {

    private record Pending(Target target, DiscordMessage message, CompletableFuture<String> result) {
    }

    private final Deque<Pending> waiting = new ArrayDeque<>();
    private final int queueSize;
    private final Consumer<String> warn;
    private final AtomicLong sent = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicInteger inFlight = new AtomicInteger();
    private volatile String lastError = "";

    public DiscordSrvTransport(int queueSize, Consumer<String> warn) {
        this.queueSize = Math.max(1, queueSize);
        this.warn = warn;
    }

    @Override
    public String name() {
        return "discordsrv";
    }

    @Override
    public boolean ready() {
        return DiscordSRV.isReady && DiscordSRV.getPlugin().isEnabled() && DiscordSRV.getPlugin().getJda() != null;
    }

    @Override
    public boolean supports(Target target) {
        return target.hasDiscordSrv();
    }

    /** The Discord channel for a game channel name or a channel id, or null. */
    static TextChannel channel(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        if (key.chars().allMatch(Character::isDigit)) {
            return DiscordUtil.getTextChannelById(key);
        }
        return DiscordSRV.getPlugin().getDestinationTextChannelForGameChannelName(key);
    }

    @Override
    public CompletableFuture<String> send(Target target, DiscordMessage message) {
        CompletableFuture<String> result = new CompletableFuture<>();
        if (!ready()) {
            synchronized (waiting) {
                if (waiting.size() >= queueSize) {
                    Pending old = waiting.pollFirst();
                    dropped.incrementAndGet();
                    if (old != null) {
                        old.result().completeExceptionally(new IllegalStateException("dropped: queue full"));
                    }
                }
                waiting.addLast(new Pending(target, message, result));
            }
            return result;
        }
        dispatch(target, message, result);
        return result;
    }

    private void dispatch(Target target, DiscordMessage message, CompletableFuture<String> result) {
        TextChannel channel = channel(target.discordsrv());
        if (channel == null) {
            fail(result, "DiscordSRV has no Discord channel for '" + target.discordsrv() + "' (channel " + target.name() + ")");
            return;
        }
        inFlight.incrementAndGet();
        try {
            channel.sendMessage(build(message)).allowedMentions(Collections.emptySet()).submit()
                    .whenComplete((msg, error) -> {
                        inFlight.decrementAndGet();
                        if (error != null) {
                            fail(result, "Discord refused a message for channel " + target.name() + ": " + error.getMessage());
                        } else {
                            sent.incrementAndGet();
                            result.complete(msg.getId());
                        }
                    });
        } catch (RuntimeException e) {
            inFlight.decrementAndGet();
            fail(result, "could not send to channel " + target.name() + ": " + e.getMessage());
        }
    }

    @Override
    public CompletableFuture<Boolean> edit(Target target, String messageId, DiscordMessage message) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        TextChannel channel = ready() ? channel(target.discordsrv()) : null;
        if (channel == null) {
            result.complete(false);
            return result;
        }
        inFlight.incrementAndGet();
        try {
            channel.editMessageById(messageId, build(message)).submit().whenComplete((msg, error) -> {
                inFlight.decrementAndGet();
                result.complete(error == null);
            });
        } catch (RuntimeException e) {
            inFlight.decrementAndGet();
            result.complete(false);
        }
        return result;
    }

    /** Sends what waited for DiscordSRV to connect (called on DiscordReadyEvent). */
    public void ready(boolean flushWaiting) {
        if (!flushWaiting) {
            return;
        }
        while (true) {
            Pending p;
            synchronized (waiting) {
                p = waiting.pollFirst();
            }
            if (p == null) {
                return;
            }
            dispatch(p.target(), p.message(), p.result());
        }
    }

    private void fail(CompletableFuture<String> result, String reason) {
        failed.incrementAndGet();
        lastError = reason;
        warn.accept(reason);
        result.completeExceptionally(new IllegalStateException(reason));
    }

    static Message build(DiscordMessage m) {
        MessageBuilder b = new MessageBuilder();
        if (m.content() != null && !m.content().isBlank()) {
            b.setContent(m.content());
        }
        DiscordMessage.Embed e = m.embed();
        if (e != null) {
            EmbedBuilder eb = new EmbedBuilder();
            if (!e.title().isEmpty()) {
                eb.setTitle(e.title(), e.url().isEmpty() ? null : e.url());
            }
            if (!e.description().isEmpty()) {
                eb.setDescription(e.description());
            }
            if (e.color() >= 0) {
                eb.setColor(e.color());
            }
            if (!e.authorName().isEmpty()) {
                eb.setAuthor(e.authorName(), blank(e.authorUrl()), blank(e.authorIcon()));
            }
            if (!e.thumbnail().isEmpty()) {
                eb.setThumbnail(e.thumbnail());
            }
            if (!e.image().isEmpty()) {
                eb.setImage(e.image());
            }
            for (DiscordMessage.Field f : e.fields()) {
                eb.addField(f.name(), f.value(), f.inline());
            }
            if (!e.footer().isEmpty()) {
                eb.setFooter(e.footer(), blank(e.footerIcon()));
            }
            if (e.timestamp() != null) {
                eb.setTimestamp(e.timestamp());
            }
            b.setEmbed(eb.build());
        }
        return b.build();
    }

    private static String blank(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    /** Messages still waiting for DiscordSRV fail (DiscordSRV stopped). */
    @Override
    public void close() {
        while (true) {
            Pending p;
            synchronized (waiting) {
                p = waiting.pollFirst();
            }
            if (p == null) {
                return;
            }
            dropped.incrementAndGet();
            p.result().completeExceptionally(new IllegalStateException("DiscordSRV stopped"));
        }
    }

    @Override
    public void flush(long millis) {
        long end = System.currentTimeMillis() + millis;
        try {
            while (inFlight.get() > 0 && System.currentTimeMillis() < end) {
                TimeUnit.MILLISECONDS.sleep(25);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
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
        synchronized (waiting) {
            return waiting.size() + inFlight.get();
        }
    }

    @Override
    public String lastError() {
        return lastError;
    }
}
