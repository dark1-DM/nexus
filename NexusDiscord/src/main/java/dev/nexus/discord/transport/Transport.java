package dev.nexus.discord.transport;

import dev.nexus.discord.DiscordMessage;
import dev.nexus.discord.Target;

import java.util.concurrent.CompletableFuture;

/** A way to get messages to Discord. Implementations never block the calling thread. */
public interface Transport {

    /** "discordsrv" or "webhook". */
    String name();

    /** True when messages can be sent right now. */
    boolean ready();

    /** True when the target has a destination for this transport. */
    boolean supports(Target target);

    /** Sends a message. Completes with the Discord message id (null when unknown) or exceptionally. */
    CompletableFuture<String> send(Target target, DiscordMessage message);

    /** Replaces the content of a message sent earlier. Completes with false when the message no longer exists. */
    CompletableFuture<Boolean> edit(Target target, String messageId, DiscordMessage message);

    /** Waits up to {@code millis} for queued messages (used once, when the server stops). */
    default void flush(long millis) {
    }

    default void close() {
    }
}
