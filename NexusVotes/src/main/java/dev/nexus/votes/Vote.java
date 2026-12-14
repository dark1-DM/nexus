package dev.nexus.votes;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/** One vote as a voting site reported it. The id is the same for the same site, name and time, which is what makes a resend harmless. */
public record Vote(String id, String username, String service, String address, long votedAt) {

    public static Vote of(String username, String service, String address, long votedAt) {
        String name = username.trim();
        String site = service.trim();
        return new Vote(hash(site.toLowerCase(Locale.ROOT) + '|' + name.toLowerCase(Locale.ROOT) + '|' + votedAt), name, site, address == null ? "" : address.trim(), votedAt);
    }

    private static String hash(String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d, 0, 20);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Minecraft names are 3 to 16 characters of letters, digits and underscore; Bedrock names may start with a dot. */
    public static boolean validName(String name) {
        return name != null && name.length() >= 1 && name.length() <= 32 && name.matches("[.A-Za-z0-9_ ]+");
    }
}
