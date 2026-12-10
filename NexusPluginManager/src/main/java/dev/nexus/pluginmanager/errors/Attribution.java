package dev.nexus.pluginmanager.errors;

/**
 * Which plugin a log entry most likely belongs to, and how that was decided. Attribution from a stack trace or a
 * message is a best guess and is always labelled with its method.
 *
 * @param plugin plugin name, or an empty string when unknown
 * @param method how it was decided
 */
public record Attribution(String plugin, Method method) {

    public enum Method {
        /** A class in the stack trace belongs to the plugin's own package. */
        STACK_TRACE,
        /** The logger name or a {@code [Plugin]} prefix names the plugin. */
        LOGGER,
        /** The message mentions the plugin as "Plugin v1.0", as the server does when a plugin fails. */
        MESSAGE,
        /** Nothing identified a plugin. */
        UNKNOWN
    }

    public static final Attribution NONE = new Attribution("", Method.UNKNOWN);
}
