package dev.nexus.pluginmanager.updates;

import java.util.Locale;
import java.util.Optional;

/**
 * Where to look for the newest release of a plugin: {@code modrinth:<project slug>} or {@code github:<owner>/<repo>}.
 *
 * @param type      the service
 * @param reference slug or owner/repo
 */
public record UpdateSource(Type type, String reference) {

    public enum Type { MODRINTH, GITHUB }

    /** Parses {@code modrinth:slug} or {@code github:owner/repo}; anything else (including {@code none}) is empty. */
    public static Optional<UpdateSource> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String value = text.strip();
        int colon = value.indexOf(':');
        if (colon < 1) {
            return Optional.empty();
        }
        String kind = value.substring(0, colon).toLowerCase(Locale.ROOT);
        String ref = value.substring(colon + 1).strip();
        if (kind.equals("modrinth") && ref.matches("[A-Za-z0-9._-]{1,64}")) {
            return Optional.of(new UpdateSource(Type.MODRINTH, ref));
        }
        if (kind.equals("github") && ref.matches("[A-Za-z0-9._-]{1,64}/[A-Za-z0-9._-]{1,100}")) {
            return Optional.of(new UpdateSource(Type.GITHUB, ref));
        }
        return Optional.empty();
    }

    @Override
    public String toString() {
        return type.name().toLowerCase(Locale.ROOT) + ":" + reference;
    }
}
