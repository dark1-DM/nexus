package dev.nexus.pluginmanager.updates;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compares plugin version strings by their leading dotted number only ({@code v5.5.71-bukkit} and
 * {@code 7.4.6+7648-00664b0} become 5.5.71 and 7.4.6). Anything after it (build numbers, suffixes such as
 * {@code -SNAPSHOT}) is ignored, so a newer build of the same number is not detected. That limit is shown to users.
 */
public final class VersionCompare {

    private static final Pattern NUMBER = Pattern.compile("(\\d+(?:\\.\\d+)*)");

    private VersionCompare() {
    }

    /** The numeric parts of the first dotted number in the text, or empty when there is none. */
    public static List<Integer> parts(String version) {
        List<Integer> out = new ArrayList<>();
        if (version == null) {
            return out;
        }
        Matcher m = NUMBER.matcher(version);
        if (!m.find()) {
            return out;
        }
        for (String part : m.group(1).split("\\.")) {
            try {
                out.add(Integer.parseInt(part));
            } catch (NumberFormatException e) {
                return new ArrayList<>();
            }
        }
        return out;
    }

    /** Negative when {@code installed} is older, 0 when the numbers are equal, positive when it is newer; empty if either has no number. */
    public static OptionalInt compare(String installed, String latest) {
        List<Integer> a = parts(installed);
        List<Integer> b = parts(latest);
        if (a.isEmpty() || b.isEmpty()) {
            return OptionalInt.empty();
        }
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
            int x = i < a.size() ? a.get(i) : 0;
            int y = i < b.size() ? b.get(i) : 0;
            if (x != y) {
                return OptionalInt.of(Integer.compare(x, y));
            }
        }
        return OptionalInt.of(0);
    }
}
