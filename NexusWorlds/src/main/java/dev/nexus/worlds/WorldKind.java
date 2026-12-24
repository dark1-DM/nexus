package dev.nexus.worlds;

import org.bukkit.WorldType;

import java.util.Locale;
import java.util.Optional;

/** The terrain generators a world can be created with. */
public enum WorldKind {
    NORMAL(WorldType.NORMAL),
    FLAT(WorldType.FLAT),
    AMPLIFIED(WorldType.AMPLIFIED),
    LARGE_BIOMES(WorldType.LARGE_BIOMES);

    private final WorldType bukkit;

    WorldKind(WorldType bukkit) {
        this.bukkit = bukkit;
    }

    public WorldType bukkit() {
        return bukkit;
    }

    public static Optional<WorldKind> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String t = text.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        for (WorldKind k : values()) {
            if (k.name().equals(t)) {
                return Optional.of(k);
            }
        }
        return Optional.empty();
    }

    public WorldKind next() {
        return values()[(ordinal() + 1) % values().length];
    }
}
