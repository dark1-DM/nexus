package dev.nexus.worlds;

import org.bukkit.Difficulty;
import org.bukkit.World;
import org.bukkit.WorldCreator;

import java.util.regex.Pattern;

/**
 * What a world is made from.
 *
 * @param seed {@code null} means the server picks one when the world is first created; after that the stored seed is the real one
 */
public record WorldSpec(String name, World.Environment environment, WorldKind kind, Long seed, Difficulty difficulty, boolean structures) {

    public static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9_-]{1,31}");

    public WorldCreator creator() {
        WorldCreator c = new WorldCreator(name).environment(environment).type(kind.bukkit()).generateStructures(structures);
        if (seed != null) {
            c.seed(seed);
        }
        return c;
    }

    public WorldSpec withSeed(Long newSeed) {
        return new WorldSpec(name, environment, kind, newSeed, difficulty, structures);
    }

    public WorldSpec withDifficulty(Difficulty d) {
        return new WorldSpec(name, environment, kind, seed, d, structures);
    }
}
