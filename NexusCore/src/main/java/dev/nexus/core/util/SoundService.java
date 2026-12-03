package dev.nexus.core.util;

import net.kyori.adventure.sound.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Named sounds shared by all Nexus plugins, configured in NexusCore's config.yml under {@code sounds}.
 * <p>
 * Plugins play sounds by name ({@code success}, {@code error}, {@code menu-open}, {@code purchase}, ...) so a
 * server owner can change or silence every sound of one kind in one place. A value that is not a known name is
 * treated as a raw sound ({@code entity.player.levelup|1|1}).
 */
public final class SoundService {

    private final Map<String, Sound> named = new ConcurrentHashMap<>();
    private volatile boolean enabled = true;

    public void load(ConfigurationSection section) {
        named.clear();
        if (section == null) {
            return;
        }
        enabled = section.getBoolean("enabled", true);
        for (String key : section.getKeys(false)) {
            if (key.equals("enabled")) {
                continue;
            }
            Sound sound = SoundUtil.parse(section.getString(key, ""));
            if (sound != null) {
                named.put(key.toLowerCase(Locale.ROOT), sound);
            }
        }
    }

    /** Resolves a sound name or raw sound string; {@code null} if empty, disabled or invalid. */
    public Sound resolve(String nameOrSound) {
        if (!enabled || nameOrSound == null || nameOrSound.isBlank()) {
            return null;
        }
        String key = nameOrSound.trim().toLowerCase(Locale.ROOT);
        if (named.containsKey(key)) {
            return named.get(key);
        }
        // A configured name that exists but is empty means "silence".
        if (key.matches("[a-z0-9-]+") && !key.contains(".")) {
            return null;
        }
        return SoundUtil.parse(nameOrSound);
    }

    public void play(Player player, String nameOrSound) {
        SoundUtil.play(player, resolve(nameOrSound));
    }

    public boolean isEnabled() {
        return enabled;
    }
}
