package dev.nexus.core.util;

import net.kyori.adventure.key.InvalidKeyException;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.entity.Player;

import java.util.Locale;

/**
 * Parses sounds written as {@code namespace:sound.key} or {@code sound.key}, optionally followed by
 * {@code |volume|pitch}, e.g. {@code entity.enderman.teleport|1.0|1.2}. Legacy enum-style names like
 * {@code ENTITY_ENDERMAN_TELEPORT} are accepted too. An empty string means "no sound".
 */
public final class SoundUtil {

    private SoundUtil() {
    }

    public static Sound parse(String text) {
        if (text == null || text.isBlank() || text.equalsIgnoreCase("none")) {
            return null;
        }
        String[] parts = text.trim().split("\\|");
        String id = parts[0].trim();
        if (id.indexOf('.') < 0 && id.indexOf(':') < 0) {
            id = id.toLowerCase(Locale.ROOT).replace('_', '.');
        }
        float volume = parts.length > 1 ? parseFloat(parts[1], 1f) : 1f;
        float pitch = parts.length > 2 ? parseFloat(parts[2], 1f) : 1f;
        try {
            return Sound.sound(Key.key(id.toLowerCase(Locale.ROOT)), Sound.Source.MASTER, volume, pitch);
        } catch (InvalidKeyException e) {
            return null;
        }
    }

    public static void play(Player player, Sound sound) {
        if (player != null && sound != null) {
            player.playSound(sound, Sound.Emitter.self());
        }
    }

    public static void play(Player player, String text) {
        play(player, parse(text));
    }

    private static float parseFloat(String s, float def) {
        try {
            return Float.parseFloat(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
