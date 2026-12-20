package dev.nexus.menus;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.placeholder.TextPlaceholders;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One rule from an item's {@code visible-if} list. The button is shown only when every rule holds for the viewer.
 * <ul>
 *   <li>{@code permission:<node>} and {@code !permission:<node>}</li>
 *   <li>{@code placeholder:<text> <op> <value>} where {@code <op>} is {@code ==}, {@code !=}, {@code >=}, {@code <=},
 *       {@code >} or {@code <}. The text may hold {@code %nexus_...%} or PlaceholderAPI placeholders. Numbers compare
 *       as numbers; anything else compares as text, ignoring case, and only {@code ==} and {@code !=} apply to text.</li>
 * </ul>
 */
public final class MenuCondition {

    private static final Pattern PERMISSION = Pattern.compile("(!?)permission:([A-Za-z0-9_.\\-*]{1,128})");
    private static final Pattern PLACEHOLDER = Pattern.compile("placeholder:(.{1,200}?)\\s*(==|!=|>=|<=|>|<)\\s*(.{1,100})");

    private final boolean negated;
    private final String permission;
    private final String left;
    private final String op;
    private final String right;

    private MenuCondition(boolean negated, String permission, String left, String op, String right) {
        this.negated = negated;
        this.permission = permission;
        this.left = left;
        this.op = op;
        this.right = right;
    }

    /** @throws IllegalArgumentException with a readable message when the rule is not understood */
    public static MenuCondition parse(String rule) {
        if (rule == null || rule.isBlank()) {
            throw new IllegalArgumentException("a condition is empty");
        }
        String text = rule.trim();
        Matcher p = PERMISSION.matcher(text);
        if (p.matches()) {
            return new MenuCondition(!p.group(1).isEmpty(), p.group(2), null, null, null);
        }
        Matcher h = PLACEHOLDER.matcher(text);
        if (h.matches()) {
            return new MenuCondition(false, null, h.group(1).trim(), h.group(2), h.group(3).trim());
        }
        throw new IllegalArgumentException("not a condition: " + text
                + " (use permission:<node>, !permission:<node> or placeholder:<text> <op> <value>)");
    }

    /** True when the viewer passes the rule. A viewer of null (the editor preview) passes every rule. */
    public boolean test(Player viewer) {
        if (viewer == null) {
            return true;
        }
        if (permission != null) {
            return viewer.hasPermission(permission) != negated;
        }
        String a = Nexus.isAvailable() ? TextPlaceholders.apply(Nexus.api(), viewer, left) : left;
        String b = Nexus.isAvailable() ? TextPlaceholders.apply(Nexus.api(), viewer, right) : right;
        return compare(a.trim(), op, b.trim());
    }

    static boolean compare(String a, String op, String b) {
        Double x = number(a);
        Double y = number(b);
        if (x != null && y != null) {
            return switch (op) {
                case "==" -> x.doubleValue() == y.doubleValue();
                case "!=" -> x.doubleValue() != y.doubleValue();
                case ">=" -> x >= y;
                case "<=" -> x <= y;
                case ">" -> x > y;
                default -> x < y;
            };
        }
        boolean same = a.toLowerCase(Locale.ROOT).equals(b.toLowerCase(Locale.ROOT));
        return switch (op) {
            case "==" -> same;
            case "!=" -> !same;
            default -> false;
        };
    }

    private static Double number(String s) {
        try {
            return Double.valueOf(s.replace(",", "."));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** True when every rule in {@code rules} passes; unreadable rules fail, so a typo hides a button instead of showing it. */
    public static boolean allPass(Iterable<String> rules, Player viewer) {
        for (String rule : rules) {
            try {
                if (!parse(rule).test(viewer)) {
                    return false;
                }
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        return true;
    }
}
