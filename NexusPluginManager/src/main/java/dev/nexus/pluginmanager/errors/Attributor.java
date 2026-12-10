package dev.nexus.pluginmanager.errors;

import dev.nexus.pluginmanager.PluginInfo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides which plugin a log entry belongs to. It is built from an immutable list of plugins and is safe to use from
 * any thread. Stack-trace attribution compares class names with the package of each plugin's main class; where two
 * plugins share the first segments of a package (as the Multiverse plugins do) the prefix is extended until it is
 * unique. It is a heuristic: a library bundled inside a plugin under another package is not recognised.
 */
public final class Attributor {

    private static final int MIN_SEGMENTS = 3;

    private final Map<String, String> packagePrefixes = new HashMap<>();
    private final Map<String, String> loggerNames = new HashMap<>();
    private final List<Pattern> versionMentions = new ArrayList<>();
    private final List<String> pluginNames = new ArrayList<>();

    public Attributor(List<PluginInfo> plugins) {
        Map<String, List<String>> segments = new HashMap<>();
        for (PluginInfo plugin : plugins) {
            pluginNames.add(plugin.name());
            loggerNames.put(plugin.name().toLowerCase(Locale.ROOT), plugin.name());
            if (!plugin.mainClass().isBlank()) {
                loggerNames.put(plugin.mainClass().toLowerCase(Locale.ROOT), plugin.name());
                int dot = plugin.mainClass().lastIndexOf('.');
                if (dot > 0) {
                    segments.put(plugin.name(), List.of(plugin.mainClass().substring(0, dot).split("\\.")));
                }
            }
            versionMentions.add(Pattern.compile("(?<![A-Za-z0-9_-])" + Pattern.quote(plugin.name()) + " v\\d"));
        }
        for (Map.Entry<String, List<String>> entry : segments.entrySet()) {
            List<String> own = entry.getValue();
            int depth = Math.min(MIN_SEGMENTS, own.size());
            while (depth < own.size() && collides(entry.getKey(), own, depth, segments)) {
                depth++;
            }
            packagePrefixes.put(String.join(".", own.subList(0, depth)) + ".", entry.getKey());
        }
    }

    private static boolean collides(String plugin, List<String> own, int depth, Map<String, List<String>> all) {
        String prefix = String.join(".", own.subList(0, depth));
        for (Map.Entry<String, List<String>> other : all.entrySet()) {
            if (other.getKey().equals(plugin)) {
                continue;
            }
            List<String> o = other.getValue();
            if (o.size() >= depth && String.join(".", o.subList(0, depth)).equals(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** Which plugin owns this class name, if its package is a plugin's package. */
    public String ownerOfClass(String className) {
        String best = null;
        int bestLength = -1;
        for (Map.Entry<String, String> entry : packagePrefixes.entrySet()) {
            if (className.startsWith(entry.getKey()) && entry.getKey().length() > bestLength) {
                best = entry.getValue();
                bestLength = entry.getKey().length();
            }
        }
        return best;
    }

    /** Attribution from a logger name, message and optional throwable (the throwable's causes are searched too). */
    public Attribution attribute(String loggerName, String message, Throwable thrown) {
        for (Throwable t = thrown; t != null; t = t.getCause() == t ? null : t.getCause()) {
            for (StackTraceElement frame : t.getStackTrace()) {
                String owner = ownerOfClass(frame.getClassName());
                if (owner != null) {
                    return new Attribution(owner, Attribution.Method.STACK_TRACE);
                }
            }
        }
        if (loggerName != null) {
            String owner = loggerNames.get(loggerName.toLowerCase(Locale.ROOT));
            if (owner != null) {
                return new Attribution(owner, Attribution.Method.LOGGER);
            }
        }
        if (message != null) {
            if (message.startsWith("[")) {
                int end = message.indexOf(']');
                if (end > 1) {
                    String owner = loggerNames.get(message.substring(1, end).toLowerCase(Locale.ROOT));
                    if (owner != null) {
                        return new Attribution(owner, Attribution.Method.LOGGER);
                    }
                }
            }
            for (int i = 0; i < versionMentions.size(); i++) {
                Matcher m = versionMentions.get(i).matcher(message);
                if (m.find()) {
                    return new Attribution(pluginNames.get(i), Attribution.Method.MESSAGE);
                }
            }
        }
        return Attribution.NONE;
    }
}
