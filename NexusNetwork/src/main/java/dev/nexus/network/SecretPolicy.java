package dev.nexus.network;

import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** What counts as a usable shared secret for signing bus messages. */
public final class SecretPolicy {

    /** Shortest accepted secret. 32 characters of random text is well beyond brute force for an HMAC key. */
    public static final int MIN_LENGTH = 32;
    private static final int MIN_DISTINCT = 10;
    private static final Set<String> PLACEHOLDERS = Set.of("changeme", "change-me", "change_me", "secret", "password", "default", "example",
            "your-secret-here", "yoursecret", "nexus", "nexusnetwork", "test", "12345678");

    private SecretPolicy() {
    }

    /** The reason a secret is not acceptable, or empty when it is fine. The secret itself is never part of the text. */
    public static Optional<String> problem(String secret) {
        if (secret == null || secret.isBlank()) {
            return Optional.of("no secret is set");
        }
        if (!secret.equals(secret.strip())) {
            return Optional.of("the secret starts or ends with a space (check the quotes in config.yml)");
        }
        if (secret.length() < MIN_LENGTH) {
            return Optional.of("the secret is only " + secret.length() + " characters long, " + MIN_LENGTH + " are needed");
        }
        String lower = secret.toLowerCase(Locale.ROOT);
        for (String word : PLACEHOLDERS) {
            if (lower.equals(word) || lower.replace(word, "").length() < MIN_LENGTH / 2) {
                return Optional.of("the secret looks like a placeholder");
            }
        }
        Set<Character> distinct = new HashSet<>();
        for (char c : secret.toCharArray()) {
            distinct.add(c);
        }
        if (distinct.size() < MIN_DISTINCT) {
            return Optional.of("the secret has too few different characters");
        }
        return Optional.empty();
    }

    /** A random secret in the accepted shape, for the admin to copy into every server's config. */
    public static String generate() {
        byte[] bytes = new byte[32];
        new java.security.SecureRandom().nextBytes(bytes);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
