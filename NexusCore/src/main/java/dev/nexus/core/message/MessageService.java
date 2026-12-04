package dev.nexus.core.message;

import dev.nexus.core.config.ConfigService;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

/**
 * Creates {@link MessageBundle}s for Nexus plugins.
 */
public final class MessageService {

    private final ConfigService configs;
    private final BiFunction<Player, String, String> externalPlaceholders;
    private final java.util.function.BiConsumer<Player, String> soundPlayer;
    private final Map<String, MessageBundle> bundles = new ConcurrentHashMap<>();
    private final LanguageSettings language = new LanguageSettings();

    public MessageService(ConfigService configs, BiFunction<Player, String, String> externalPlaceholders,
                          java.util.function.BiConsumer<Player, String> soundPlayer) {
        this.configs = configs;
        this.externalPlaceholders = externalPlaceholders;
        this.soundPlayer = soundPlayer;
    }

    /** Loads (or returns the cached) message bundle at {@code path} for a plugin. */
    public MessageBundle load(Plugin plugin, String path) {
        return bundles.computeIfAbsent(plugin.getName() + ":" + path,
                k -> new MessageBundle(plugin, configs.load(plugin, path), externalPlaceholders, soundPlayer, language));
    }

    /** The already-loaded bundle at {@code path} for a plugin, or null (does not create one). API 8. */
    public MessageBundle find(Plugin plugin, String path) {
        return plugin == null ? null : bundles.get(plugin.getName() + ":" + path);
    }

    /** Server language and per-player language switch (config.yml {@code language}, {@code per-player-language}). */
    public LanguageSettings language() {
        return language;
    }

    public void reloadAll(Plugin plugin) {
        String prefix = plugin.getName() + ":";
        bundles.forEach((key, bundle) -> {
            if (key.startsWith(prefix)) {
                bundle.reload();
            }
        });
    }

    public void unload(Plugin plugin) {
        String prefix = plugin.getName() + ":";
        bundles.keySet().removeIf(key -> key.startsWith(prefix));
    }
}
