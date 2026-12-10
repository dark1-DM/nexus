package dev.nexus.pluginmanager;

/**
 * One problem found by the dependency analyser.
 *
 * @param type     what is wrong
 * @param plugin   the plugin (or jar file name) that has the problem
 * @param other    the plugin it concerns (the missing or disabled dependency, or the cycle path), may be empty
 * @param detail   a short English description; the command layer shows its own translated text
 */
public record DependencyIssue(Type type, String plugin, String other, String detail) {

    public enum Type {
        /** A loaded plugin needs a plugin that is not installed. */
        MISSING_REQUIRED(true),
        /** A loaded plugin needs a plugin that is installed but not enabled. */
        DISABLED_REQUIRED(true),
        /** A plugin is installed but not enabled. */
        PLUGIN_DISABLED(true),
        /** A jar in the plugins folder was not loaded by the server. */
        JAR_NOT_LOADED(true),
        /** Required plugins depend on each other in a circle. */
        CYCLE(true),
        /** An optional (soft) dependency is not installed. Informational only. */
        SOFT_MISSING(false);

        private final boolean problem;

        Type(boolean problem) {
            this.problem = problem;
        }

        /** True for real problems, false for notes. */
        public boolean problem() {
            return problem;
        }
    }
}
