package dev.nexus.pluginmanager.errors;

/**
 * Repeated log problems that look the same, counted together.
 *
 * @param id          short identifier (first 8 characters of the fingerprint) used in commands
 * @param fingerprint stable hash of level, exception class, top stack frames and the message with numbers removed
 * @param plugin      attributed plugin, or an empty string
 * @param method      how the plugin was decided
 * @param level       {@code WARN} or {@code ERROR}
 * @param exception   exception class name, or an empty string when the entry had no exception
 * @param message     the first message seen, shortened
 * @param stack       the first stack trace seen, shortened to a few lines, or an empty string
 * @param count       occurrences since the group was created
 * @param firstSeen   epoch milliseconds
 * @param lastSeen    epoch milliseconds
 */
public record ErrorGroup(String id, String fingerprint, String plugin, Attribution.Method method, String level,
                         String exception, String message, String stack, long count, long firstSeen, long lastSeen) {
}
