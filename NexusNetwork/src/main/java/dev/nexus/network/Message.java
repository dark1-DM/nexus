package dev.nexus.network;

/**
 * A bus message. {@code to} is a server id, {@code *} for everyone, or {@code group:<name>}. {@code replyTo} is the nonce of
 * the request this answers (empty for plain messages).
 */
public record Message(long id, String from, String to, String channel, String payload, String nonce, String replyTo,
                      long createdAt, String signature) {
}
