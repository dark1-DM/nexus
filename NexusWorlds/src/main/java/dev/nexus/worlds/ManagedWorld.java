package dev.nexus.worlds;

import org.bukkit.Difficulty;

/** A world this plugin created and may change: its recipe plus the settings that are kept between restarts. */
public record ManagedWorld(WorldSpec spec, boolean autoload, boolean pvp, long createdAt, String createdBy) {

    public String name() {
        return spec.name();
    }

    public ManagedWorld with(WorldSpec s) {
        return new ManagedWorld(s, autoload, pvp, createdAt, createdBy);
    }

    public ManagedWorld autoload(boolean value) {
        return new ManagedWorld(spec, value, pvp, createdAt, createdBy);
    }

    public ManagedWorld pvp(boolean value) {
        return new ManagedWorld(spec, autoload, value, createdAt, createdBy);
    }

    public ManagedWorld difficulty(Difficulty d) {
        return with(spec.withDifficulty(d));
    }
}
