package dev.nexus.menus.config;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Changes one scalar value inside YAML text and leaves every other character alone: comments, quoting, list style and
 * blank lines stay as the server owner wrote them. Re-serialising a whole file would reformat all of it.
 * <p>
 * Only a plain {@code key: value} line is handled. A key that is missing, a section, or a value that spans lines gives an
 * empty result and the caller decides what to do. The caller must still check the outcome by parsing it.
 */
final class YamlTextEdit {

    private static final Pattern KEY_LINE = Pattern.compile("^(\\s*)([A-Za-z0-9_][A-Za-z0-9_.\\-]*)\\s*:(\\s+(.*)|)$");
    private static final Pattern SAFE_PLAIN = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_./ \\-]*");

    private YamlTextEdit() {
    }

    static Optional<String> apply(String text, String path, Object value) {
        String[] keys = path.split("\\.");
        List<String> lines = new ArrayList<>(List.of(text.split("\n", -1)));
        // The path can contain dots inside a key, so match by walking indentation instead of splitting names.
        List<int[]> stack = new ArrayList<>(); // {indent, line index}
        List<String> names = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String raw = lines.get(i);
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("-")) {
                continue;
            }
            Matcher m = KEY_LINE.matcher(line);
            if (!m.matches()) {
                continue;
            }
            int indent = m.group(1).length();
            while (!stack.isEmpty() && stack.get(stack.size() - 1)[0] >= indent) {
                stack.remove(stack.size() - 1);
                names.remove(names.size() - 1);
            }
            stack.add(new int[]{indent, i});
            names.add(m.group(2));
            if (!String.join(".", names).equals(path)) {
                continue;
            }
            String rest = m.group(4) == null ? "" : m.group(4);
            if (rest.isEmpty() || rest.startsWith("#") || rest.startsWith("|") || rest.startsWith(">")
                    || rest.startsWith("[") || rest.startsWith("{") || rest.startsWith("&") || rest.startsWith("*")) {
                return Optional.empty();
            }
            String[] split = splitValue(rest);
            if (split == null) {
                return Optional.empty();
            }
            boolean quoted = split[0].startsWith("\"");
            String formatted = format(value, quoted);
            if (formatted == null) {
                return Optional.empty();
            }
            String cr = raw.endsWith("\r") ? "\r" : "";
            String head = line.substring(0, line.indexOf(m.group(2), indent) + m.group(2).length()) + ":";
            lines.set(i, head + " " + formatted + split[1] + cr);
            return Optional.of(String.join("\n", lines));
        }
        return Optional.empty();
    }

    /** Splits what follows {@code key:} into the value token and the comment (with its leading spaces), or null. */
    private static String[] splitValue(String rest) {
        if (rest.startsWith("\"") || rest.startsWith("'")) {
            char q = rest.charAt(0);
            int i = 1;
            while (i < rest.length()) {
                char c = rest.charAt(i);
                if (q == '"' && c == '\\') {
                    i += 2;
                    continue;
                }
                if (c == q) {
                    if (q == '\'' && i + 1 < rest.length() && rest.charAt(i + 1) == '\'') {
                        i += 2;
                        continue;
                    }
                    break;
                }
                i++;
            }
            if (i >= rest.length()) {
                return null;
            }
            String after = rest.substring(i + 1);
            if (!after.isBlank() && !after.strip().startsWith("#")) {
                return null;
            }
            return new String[]{rest.substring(0, i + 1), after.isBlank() ? "" : after.stripTrailing()};
        }
        int hash = rest.indexOf(" #");
        if (hash < 0) {
            return new String[]{rest.stripTrailing(), ""};
        }
        String value = rest.substring(0, hash).stripTrailing();
        return new String[]{value, rest.substring(value.length()).stripTrailing()};
    }

    private static String format(Object value, boolean keepDoubleQuotes) {
        if (value instanceof Boolean || value instanceof Integer || value instanceof Long) {
            return String.valueOf(value);
        }
        if (value instanceof Number n) {
            double d = n.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                return null;
            }
            String plain = new BigDecimal(String.valueOf(d)).stripTrailingZeros().toPlainString();
            return d == Math.rint(d) && !plain.contains(".") ? plain + ".0" : plain;
        }
        if (value instanceof String s) {
            if (s.isEmpty() || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
                return null;
            }
            boolean safe = SAFE_PLAIN.matcher(s).matches() && !s.endsWith(" ") && !isReserved(s);
            if (safe && !keepDoubleQuotes) {
                return s;
            }
            return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        }
        return null;
    }

    private static boolean isReserved(String s) {
        String l = s.toLowerCase(java.util.Locale.ROOT);
        if (l.equals("true") || l.equals("false") || l.equals("yes") || l.equals("no") || l.equals("on") || l.equals("off")
                || l.equals("null") || l.equals("~")) {
            return true;
        }
        try {
            Double.parseDouble(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
