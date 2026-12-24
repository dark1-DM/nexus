package dev.nexus.menus.config;

import java.util.Locale;
import java.util.regex.Pattern;

/** Turns typed text into a value of a setting's type, or says what is wrong with it. */
public final class SettingParser {

    /** The outcome: a value, or a reason it was refused. */
    public record Parsed(Object value, String error) {
        public boolean ok() {
            return error == null;
        }

        static Parsed of(Object value) {
            return new Parsed(value, null);
        }

        static Parsed bad(String reason) {
            return new Parsed(null, reason);
        }
    }

    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    private SettingParser() {
    }

    public static Parsed parse(Setting setting, String raw) {
        String text = raw == null ? "" : raw.strip();
        switch (setting.type()) {
            case SWITCH -> {
                return switch (text.toLowerCase(Locale.ROOT)) {
                    case "true", "on", "yes", "enabled", "enable" -> Parsed.of(true);
                    case "false", "off", "no", "disabled", "disable" -> Parsed.of(false);
                    default -> Parsed.bad("use on or off");
                };
            }
            case WHOLE -> {
                long value;
                try {
                    value = Long.parseLong(text);
                } catch (NumberFormatException e) {
                    return Parsed.bad("that is not a whole number");
                }
                String range = checkRange(setting, value);
                if (range != null) {
                    return Parsed.bad(range);
                }
                if (value > Integer.MAX_VALUE || value < Integer.MIN_VALUE) {
                    return Parsed.bad("that number is too large");
                }
                return Parsed.of((int) value);
            }
            case DECIMAL -> {
                double value;
                try {
                    value = Double.parseDouble(text.replace(',', '.'));
                } catch (NumberFormatException e) {
                    return Parsed.bad("that is not a number");
                }
                if (Double.isNaN(value) || Double.isInfinite(value)) {
                    return Parsed.bad("that is not a usable number");
                }
                String range = checkRange(setting, value);
                return range != null ? Parsed.bad(range) : Parsed.of(value);
            }
            case CHOICE -> {
                for (String option : setting.options()) {
                    if (option.equalsIgnoreCase(text)) {
                        return Parsed.of(option);
                    }
                }
                return Parsed.bad("choose one of: " + String.join(", ", setting.options()));
            }
            case TEXT -> {
                if (text.isEmpty()) {
                    return Parsed.bad("the text can't be empty");
                }
                if (text.length() > setting.maxLength()) {
                    return Parsed.bad("at most " + setting.maxLength() + " characters");
                }
                if (CONTROL.matcher(text).find()) {
                    return Parsed.bad("line breaks and control characters are not allowed");
                }
                return Parsed.of(text);
            }
        }
        return Parsed.bad("unsupported setting type");
    }

    private static String checkRange(Setting setting, double value) {
        if (setting.min() != null && value < setting.min()) {
            return "the lowest allowed value is " + trim(setting.min());
        }
        if (setting.max() != null && value > setting.max()) {
            return "the highest allowed value is " + trim(setting.max());
        }
        return null;
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    /** How a stored value is shown to people. */
    public static String show(Setting setting, Object value) {
        if (value == null) {
            return "-";
        }
        if (setting.type() == Setting.Type.SWITCH) {
            return Boolean.TRUE.equals(value) ? "on" : "off";
        }
        return String.valueOf(value);
    }
}
