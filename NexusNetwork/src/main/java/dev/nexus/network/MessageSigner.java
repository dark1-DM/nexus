package dev.nexus.network;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/** HMAC-SHA256 over every field of a message except its database id. An empty secret signs nothing (single-server use). */
public final class MessageSigner {

    private final byte[] key;

    public MessageSigner(String secret) {
        this.key = secret == null || secret.isEmpty() ? null : secret.getBytes(StandardCharsets.UTF_8);
    }

    public boolean enabled() {
        return key != null;
    }

    public String sign(String from, String to, String channel, String payload, String nonce, String replyTo, long createdAt) {
        if (key == null) {
            return "";
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            String data = from.length() + ":" + from + to.length() + ":" + to + channel.length() + ":" + channel + nonce.length() + ":" + nonce
                    + replyTo.length() + ":" + replyTo + createdAt + ":" + payload;
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Constant-time comparison. */
    public boolean verify(Message m) {
        if (key == null) {
            return true;
        }
        String expected = sign(m.from(), m.to(), m.channel(), m.payload(), m.nonce(), m.replyTo(), m.createdAt());
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), m.signature().getBytes(StandardCharsets.UTF_8));
    }
}
