package dev.nexus.profiles;

import java.util.regex.Pattern;

/** Bios are plain text: no MiniMessage tags, no colour codes, no control characters. */
public final class Bio {

    private static final Pattern TAGS = Pattern.compile("<[/!#a-zA-Z][^<>]{0,200}>");
    private static final Pattern CODES = Pattern.compile("[&§][0-9a-fk-orxA-FK-ORX]");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^ ]]");

    private Bio() {
    }

    public static String clean(String raw, int max) {
        if (raw == null) {
            return "";
        }
        String s = raw;
        s = TAGS.matcher(s).replaceAll("");
        s = CODES.matcher(s).replaceAll("");
        s = CONTROL.matcher(s).replaceAll("");
        s = s.replaceAll("\\s+", " ").trim();
        if (s.length() > max) {
            s = s.substring(0, max).trim();
        }
        return s;
    }
}
