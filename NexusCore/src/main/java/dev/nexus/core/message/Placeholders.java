package dev.nexus.core.message;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small builder for message placeholders.
 * <p>
 * A placeholder {@code name} can be written in config as either {@code <name>} or {@code {name}}.
 * Values added with {@link #add(String, Object)} are inserted as plain text, so player-supplied
 * text can never inject formatting. Use {@link #parsed(String, String)} for trusted, formatted values.
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class Placeholders {

    private final Map<String, TagResolver> resolvers = new LinkedHashMap<>();

    private Placeholders() {
    }

    public static Placeholders create() {
        return new Placeholders();
    }

    public static Placeholders of(String key, Object value) {
        return create().add(key, value);
    }

    public static Placeholders of(String k1, Object v1, String k2, Object v2) {
        return create().add(k1, v1).add(k2, v2);
    }

    public static Placeholders of(String k1, Object v1, String k2, Object v2, String k3, Object v3) {
        return create().add(k1, v1).add(k2, v2).add(k3, v3);
    }

    /** Adds a plain-text value (formatting characters are not interpreted). */
    public Placeholders add(String key, Object value) {
        String k = normalise(key);
        if (value instanceof Component component) {
            resolvers.put(k, Placeholder.component(k, component));
        } else {
            resolvers.put(k, Placeholder.unparsed(k, String.valueOf(value)));
        }
        return this;
    }

    /** Adds a trusted value that may contain colour codes or MiniMessage tags. */
    public Placeholders parsed(String key, String value) {
        String k = normalise(key);
        resolvers.put(k, Placeholder.component(k, TextFormatter.parse(value)));
        return this;
    }

    public Placeholders addAll(Placeholders other) {
        if (other != null) {
            resolvers.putAll(other.resolvers);
        }
        return this;
    }

    public boolean has(String key) {
        return resolvers.containsKey(normalise(key));
    }

    public Iterable<String> keys() {
        return resolvers.keySet();
    }

    /**
     * True when {@code text} may refer to one of these placeholders (contains {@code <key}). False means the text
     * renders the same without them, so its parsed form can be cached.
     */
    public boolean usedIn(String text) {
        if (text == null || text.indexOf('<') < 0 || resolvers.isEmpty()) {
            return false;
        }
        for (String key : resolvers.keySet()) {
            if (text.contains("<" + key)) {
                return true;
            }
        }
        return false;
    }

    public TagResolver[] toResolvers() {
        return resolvers.values().toArray(new TagResolver[0]);
    }

    /** Converts {@code {key}} style placeholders for known keys into MiniMessage tags. */
    public String applyBraces(String template) {
        if (template == null || template.indexOf('{') < 0) {
            return template;
        }
        String result = template;
        for (String key : resolvers.keySet()) {
            result = result.replace("{" + key + "}", "<" + key + ">");
        }
        return result;
    }

    List<TagResolver> list() {
        return new ArrayList<>(resolvers.values());
    }

    private static String normalise(String key) {
        return key.toLowerCase(java.util.Locale.ROOT).replace('-', '_');
    }
}
