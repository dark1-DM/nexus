package dev.nexus.core.message;

import dev.nexus.core.config.ConfigFile;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

/**
 * A plugin's messages file.
 * <p>
 * Each key holds a string or a list of strings. Special prefixes change how a message is shown:
 * <ul>
 *     <li>{@code [actionbar] text} sends an action bar</li>
 *     <li>{@code [title] title | subtitle} sends a title</li>
 *     <li>{@code [sound] success} plays a named sound (see NexusCore {@code sounds}) or a raw sound key</li>
 *     <li>an empty string disables the message entirely</li>
 * </ul>
 * The {@code <prefix>} tag inserts the bundle's {@code prefix} key.
 * <p>
 * Translations: {@code lang/<file>_<code>.yml} next to the messages file (e.g. {@code lang/messages_de.yml}) overrides
 * individual keys for that language; see {@link LanguageSettings}.
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class MessageBundle {

    private static final String ACTIONBAR = "[actionbar]";
    private static final String TITLE = "[title]";
    private static final String SOUND = "[sound]";

    private final Plugin plugin;
    private final ConfigFile file;
    private final BiFunction<Player, String, String> externalPlaceholders;
    private final java.util.function.BiConsumer<Player, String> soundPlayer;
    private final Set<String> warnedMissing = ConcurrentHashMap.newKeySet();
    private volatile String prefix = "";
    private final LanguageSettings language;
    private volatile Map<String, YamlConfiguration> translations = Map.of();

    public MessageBundle(Plugin plugin, ConfigFile file, BiFunction<Player, String, String> externalPlaceholders,
                         java.util.function.BiConsumer<Player, String> soundPlayer) {
        this(plugin, file, externalPlaceholders, soundPlayer, new LanguageSettings());
    }

    public MessageBundle(Plugin plugin, ConfigFile file, BiFunction<Player, String, String> externalPlaceholders,
                         java.util.function.BiConsumer<Player, String> soundPlayer, LanguageSettings language) {
        this.plugin = plugin;
        this.file = file;
        this.externalPlaceholders = externalPlaceholders;
        this.soundPlayer = soundPlayer;
        this.language = language;
        refreshPrefix();
        loadTranslations();
    }

    public void reload() {
        file.reload();
        warnedMissing.clear();
        refreshPrefix();
        loadTranslations();
    }

    private void refreshPrefix() {
        prefix = file.getString("prefix", "");
    }

    /** Loads {@code lang/<base>_<code>.yml} files next to this bundle's file. */
    private void loadTranslations() {
        File source = file.file();
        String base = source.getName().endsWith(".yml") ? source.getName().substring(0, source.getName().length() - 4) : source.getName();
        File dir = new File(source.getParentFile(), "lang");
        File[] files = dir.listFiles((d, name) -> name.startsWith(base + "_") && name.endsWith(".yml"));
        if (files == null || files.length == 0) {
            translations = Map.of();
            return;
        }
        Map<String, YamlConfiguration> loaded = new HashMap<>();
        for (File f : files) {
            String code = LanguageSettings.normalize(f.getName().substring(base.length() + 1, f.getName().length() - 4));
            YamlConfiguration yaml = new YamlConfiguration();
            try {
                yaml.load(f);
                loaded.put(code, yaml);
            } catch (IOException | InvalidConfigurationException e) {
                plugin.getLogger().warning("Invalid translation file " + f.getName() + " (ignored): " + e.getMessage());
            }
        }
        translations = Map.copyOf(loaded);
    }

    /** Language codes with a translation file for this bundle. */
    public java.util.Set<String> languages() {
        return translations.keySet();
    }

    /** The translation that defines {@code key} for this viewer, or null to use the main file. */
    private YamlConfiguration translationFor(String key, Player viewer) {
        Map<String, YamlConfiguration> t = translations;
        if (t.isEmpty()) {
            return null;
        }
        for (String code : language.candidates(viewer)) {
            YamlConfiguration yaml = t.get(code);
            if (yaml != null && yaml.contains(key)) {
                return yaml;
            }
        }
        return null;
    }

    /**
     * Raw value (a String or a List of Strings) of {@code key} from the viewer's language file, or null when no
     * language file for that viewer defines it. Used for menu texts (API 8).
     */
    public Object translatedValue(String key, Player viewer) {
        YamlConfiguration translated = translationFor(key, viewer);
        if (translated == null) {
            return null;
        }
        return translated.isList(key) ? translated.getStringList(key) : translated.getString(key);
    }

    /** Raw value (a String or a List of Strings) of {@code key} in the main messages file, or null (API 8). */
    public Object mainValue(String key) {
        if (file.raw().isList(key)) {
            return file.raw().getStringList(key);
        }
        return file.raw().isString(key) ? file.raw().getString(key) : null;
    }

    public ConfigFile file() {
        return file;
    }

    public boolean exists(String key) {
        return file.raw().contains(key);
    }

    /** Returns the raw template lines for a key (empty list if disabled), in the server language. */
    public List<String> raw(String key) {
        return raw(key, null);
    }

    /** Returns the raw template lines for a key in the viewer's language (server language when viewer is null). */
    public List<String> raw(String key, Player viewer) {
        YamlConfiguration translated = translationFor(key, viewer);
        if (translated != null) {
            if (translated.isList(key)) {
                return translated.getStringList(key);
            }
            String value = translated.getString(key, "");
            return value.isEmpty() ? Collections.emptyList() : List.of(value);
        }
        if (file.raw().isList(key)) {
            return file.raw().getStringList(key);
        }
        String value = file.raw().getString(key);
        if (value == null) {
            if (warnedMissing.add(key)) {
                plugin.getLogger().warning("Missing message key '" + key + "' in " + file.file().getName());
            }
            return List.of("<red>Missing message: " + key);
        }
        if (value.isEmpty()) {
            return Collections.emptyList();
        }
        return List.of(value);
    }

    /**
     * A message as MiniMessage text in the viewer's language with this bundle's {@code <prefix>} filled in, for
     * places that take text rather than a component (chat prompts). {@code fallback} is used when the key is absent.
     */
    public String text(String key, String fallback, Player viewer) {
        List<String> lines;
        if (translationFor(key, viewer) != null || file.raw().contains(key)) {
            lines = raw(key, viewer);
        } else {
            lines = fallback == null || fallback.isEmpty() ? List.of() : List.of(fallback);
        }
        List<String> kept = new ArrayList<>();
        for (String line : lines) {
            if (!startsWithIgnoreCase(line.stripLeading(), SOUND)) {
                kept.add(stripType(line));
            }
        }
        return String.join("\n", kept).replace("<prefix>", prefix);
    }

    /** Builds the message as a single component (lists are joined with new lines). */
    public Component get(String key, Placeholders placeholders) {
        return get(key, placeholders, null);
    }

    public Component get(String key) {
        return get(key, null, null);
    }

    public Component get(String key, Placeholders placeholders, Player viewer) {
        List<Component> lines = lines(key, placeholders, viewer);
        if (lines.isEmpty()) {
            return Component.empty();
        }
        return Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), lines);
    }

    /** Builds each line of a message as its own component. */
    public List<Component> lines(String key, Placeholders placeholders, Player viewer) {
        List<String> raw = raw(key, viewer);
        List<Component> out = new ArrayList<>(raw.size());
        for (String line : raw) {
            if (startsWithIgnoreCase(line.stripLeading(), SOUND)) {
                continue;
            }
            out.add(format(stripType(line), placeholders, viewer));
        }
        return out;
    }

    /** Formats an arbitrary template with this bundle's prefix and the given placeholders. */
    public Component format(String template, Placeholders placeholders, Player viewer) {
        String text = template;
        if (placeholders != null) {
            text = placeholders.applyBraces(text);
        }
        if (viewer != null && externalPlaceholders != null) {
            text = externalPlaceholders.apply(viewer, text);
        }
        List<TagResolver> resolvers = new ArrayList<>();
        resolvers.add(Placeholder.component("prefix", TextFormatter.parse(prefix)));
        if (placeholders != null) {
            resolvers.addAll(placeholders.list());
        }
        return TextFormatter.parse(text, resolvers.toArray(new TagResolver[0]));
    }

    public void send(CommandSender sender, String key) {
        send(sender, key, null);
    }

    /**
     * Sends a message, honouring the {@code [actionbar]} and {@code [title]} prefixes. A result message (one starting
     * {@code <prefix>} in the success or danger colour) without its own {@code [sound]} line also plays the
     * {@code message-success} or {@code message-error} sound.
     */
    public void send(CommandSender sender, String key, Placeholders placeholders) {
        Player viewer = sender instanceof Player p ? p : null;
        List<String> lines = raw(key, viewer);
        for (String line : lines) {
            deliver(sender, line, placeholders, viewer);
        }
        String sound = feedbackSound(lines);
        if (sound != null && viewer != null && soundPlayer != null) {
            soundPlayer.accept(viewer, sound);
        }
    }

    private static String feedbackSound(List<String> lines) {
        String found = null;
        for (String line : lines) {
            String trimmed = line.stripLeading();
            if (startsWithIgnoreCase(trimmed, SOUND)) {
                return null;
            }
            String text = stripType(trimmed);
            if (found == null && startsWithIgnoreCase(text, "<prefix><#5CE1A0>")) {
                found = "message-success";
            } else if (found == null && startsWithIgnoreCase(text, "<prefix><#FF5C7A>")) {
                found = "message-error";
            }
        }
        return found;
    }

    /** Sends a message to every online player and the console. */
    public void broadcast(String key, Placeholders placeholders) {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            // no result sound: an announcement is not the outcome of something this player did
            for (String line : raw(key, player)) {
                deliver(player, line, placeholders, player);
            }
        }
        send(plugin.getServer().getConsoleSender(), key, placeholders);
    }

    private void deliver(Audience audience, String line, Placeholders placeholders, Player viewer) {
        String trimmed = line.stripLeading();
        if (startsWithIgnoreCase(trimmed, SOUND)) {
            if (viewer != null && soundPlayer != null) {
                soundPlayer.accept(viewer, trimmed.substring(SOUND.length()).strip());
            }
        } else if (startsWithIgnoreCase(trimmed, ACTIONBAR)) {
            audience.sendActionBar(format(trimmed.substring(ACTIONBAR.length()).stripLeading(), placeholders, viewer));
        } else if (startsWithIgnoreCase(trimmed, TITLE)) {
            String body = trimmed.substring(TITLE.length()).stripLeading();
            String[] parts = body.split("\\|", 2);
            Component title = format(parts[0].strip(), placeholders, viewer);
            Component subtitle = parts.length > 1 ? format(parts[1].strip(), placeholders, viewer) : Component.empty();
            audience.showTitle(Title.title(title, subtitle,
                    Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(2), Duration.ofMillis(500))));
        } else {
            audience.sendMessage(format(line, placeholders, viewer));
        }
    }

    private static String stripType(String line) {
        String trimmed = line.stripLeading();
        if (startsWithIgnoreCase(trimmed, ACTIONBAR)) {
            return trimmed.substring(ACTIONBAR.length()).stripLeading();
        }
        if (startsWithIgnoreCase(trimmed, TITLE)) {
            return trimmed.substring(TITLE.length()).stripLeading().replace("|", " ");
        }
        return line;
    }

    private static boolean startsWithIgnoreCase(String text, String prefix) {
        return text.regionMatches(true, 0, prefix, 0, prefix.length());
    }
}
