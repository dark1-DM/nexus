package dev.nexus.core.message;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts configuration text into Adventure components.
 * <p>
 * Supports, in the same string:
 * <ul>
 *     <li>MiniMessage tags: {@code <red>}, {@code <gradient:#ff0000:#00ff00>}, {@code <bold>}</li>
 *     <li>Hex colours: {@code &#RRGGBB}, {@code <#RRGGBB>} and Bukkit's {@code &x&R&R&G&G&B&B}</li>
 *     <li>Legacy codes: {@code &a}, {@code &l}, {@code &r} (also with the section sign)</li>
 * </ul>
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class TextFormatter {

    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private static final Pattern BUKKIT_HEX = Pattern.compile("[&§]x((?:[&§][0-9a-fA-F]){6})");
    private static final Pattern AMP_HEX = Pattern.compile("[&§]#([0-9a-fA-F]{6})");
    private static final Pattern LEGACY = Pattern.compile("[&§]([0-9a-fk-orA-FK-OR])");
    private static final Map<Character, String> LEGACY_TAGS = Map.ofEntries(
            Map.entry('0', "black"), Map.entry('1', "dark_blue"), Map.entry('2', "dark_green"),
            Map.entry('3', "dark_aqua"), Map.entry('4', "dark_red"), Map.entry('5', "dark_purple"),
            Map.entry('6', "gold"), Map.entry('7', "gray"), Map.entry('8', "dark_gray"),
            Map.entry('9', "blue"), Map.entry('a', "green"), Map.entry('b', "aqua"),
            Map.entry('c', "red"), Map.entry('d', "light_purple"), Map.entry('e', "yellow"),
            Map.entry('f', "white"), Map.entry('k', "obfuscated"), Map.entry('l', "bold"),
            Map.entry('m', "strikethrough"), Map.entry('n', "underlined"), Map.entry('o', "italic"),
            Map.entry('r', "reset"));

    private TextFormatter() {
    }

    /**
     * Rewrites legacy and hex colour codes into MiniMessage tags. Legacy semantics are kept:
     * a colour code clears any formatting codes opened before it.
     */
    public static String legacyToMiniMessage(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        if (input.indexOf('&') < 0 && input.indexOf('§') < 0) {
            return input;
        }
        String text = input;
        Matcher bukkitHex = BUKKIT_HEX.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (bukkitHex.find()) {
            String hex = bukkitHex.group(1).replaceAll("[&§]", "");
            bukkitHex.appendReplacement(sb, Matcher.quoteReplacement("&#" + hex));
        }
        bukkitHex.appendTail(sb);
        text = sb.toString();

        StringBuilder out = new StringBuilder(text.length() + 16);
        boolean decorationOpen = false;
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if ((c == '&' || c == '§') && i + 1 < text.length()) {
                Matcher hex = AMP_HEX.matcher(text);
                hex.region(i, text.length());
                if (hex.lookingAt()) {
                    if (decorationOpen) {
                        out.append("<reset>");
                        decorationOpen = false;
                    }
                    out.append("<#").append(hex.group(1).toLowerCase(Locale.ROOT)).append('>');
                    i = hex.end();
                    continue;
                }
                Matcher legacy = LEGACY.matcher(text);
                legacy.region(i, text.length());
                if (legacy.lookingAt()) {
                    char code = Character.toLowerCase(legacy.group(1).charAt(0));
                    String tag = LEGACY_TAGS.get(code);
                    boolean isColor = (code >= '0' && code <= '9') || (code >= 'a' && code <= 'f');
                    if (code == 'r') {
                        out.append("<reset>");
                        decorationOpen = false;
                    } else if (isColor) {
                        if (decorationOpen) {
                            out.append("<reset>");
                            decorationOpen = false;
                        }
                        out.append('<').append(tag).append('>');
                    } else {
                        out.append('<').append(tag).append('>');
                        decorationOpen = true;
                    }
                    i = legacy.end();
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    /** Parses text with legacy, hex and MiniMessage support. */
    public static Component parse(String input, TagResolver... resolvers) {
        if (input == null || input.isEmpty()) {
            return Component.empty();
        }
        return MINI.deserialize(legacyToMiniMessage(input), TagResolver.resolver(resolvers));
    }

    private static final int ITEM_CACHE_LIMIT = 8192;
    private static final java.util.concurrent.ConcurrentHashMap<String, Component> ITEM_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * {@link #parseItem(String, TagResolver...)} for text without placeholders, cached: menus render the same static
     * lore lines on every open, and parsing them was the largest Nexus cost in the 40-player load test.
     * Components are immutable, so the cached value is shared safely.
     */
    public static Component parseItemCached(String input) {
        if (input == null || input.isEmpty()) {
            return parseItem(input);
        }
        Component cached = ITEM_CACHE.get(input);
        if (cached != null) {
            return cached;
        }
        Component parsed = parseItem(input);
        if (ITEM_CACHE.size() >= ITEM_CACHE_LIMIT) {
            ITEM_CACHE.clear();
        }
        ITEM_CACHE.put(input, parsed);
        return parsed;
    }

    /** Drops cached item text (after a reload changes menu files). */
    public static void clearCache() {
        ITEM_CACHE.clear();
    }

    /** Parses text for item names and lore, disabling the default italic Minecraft applies. */
    public static Component parseItem(String input, TagResolver... resolvers) {
        return parse(input, resolvers).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public static List<Component> parseItemLines(List<String> lines, TagResolver... resolvers) {
        List<Component> result = new ArrayList<>(lines.size());
        for (String line : lines) {
            result.add(parseItem(line, resolvers));
        }
        return result;
    }

    /** Strips all formatting and returns plain text. */
    public static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    /** Serialises a component to a legacy section-sign string (for APIs that still need it). */
    public static String toLegacy(Component component) {
        return LegacyComponentSerializer.legacySection().serialize(component);
    }

    /** Legacy text without hex colours: every colour is rounded to the nearest of the 16 named ones. */
    private static final LegacyComponentSerializer BEDROCK = LegacyComponentSerializer.builder().character('§').build();

    /**
     * Serialises a component for Bedrock text that bypasses Geyser's translation (Floodgate forms). Bedrock has no hex
     * colours and reads a Java hex code ({@code §x§r§r§g§g§b§b}) as six single colours, so the text would take the
     * colour of the last digit (often black). Hex colours are rounded to the nearest named colour instead.
     */
    public static String toBedrock(Component component) {
        return BEDROCK.serialize(component);
    }

    /** Escapes MiniMessage tags in untrusted input such as player-supplied names. */
    public static String escape(String input) {
        return MINI.escapeTags(input);
    }
}
