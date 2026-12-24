package dev.nexus.worlds;

import org.bukkit.Difficulty;
import org.bukkit.World;

import java.util.List;
import java.util.Locale;

/** Parses {@code <name> [type=flat] [env=nether] [seed=123] [difficulty=hard] [structures=false]}. */
public final class CreateArgs {

    /** @param error message key under {@code error.} when parsing failed, else null */
    public record Parsed(WorldSpec spec, String error, String detail) {
        public boolean ok() {
            return error == null;
        }
    }

    private CreateArgs() {
    }

    public static Parsed parse(List<String> args, Difficulty defaultDifficulty, boolean defaultStructures) {
        if (args.isEmpty()) {
            return bad("usage", "");
        }
        String name = args.getFirst().toLowerCase(Locale.ROOT);
        WorldKind kind = WorldKind.NORMAL;
        World.Environment env = World.Environment.NORMAL;
        Long seed = null;
        Difficulty difficulty = defaultDifficulty;
        boolean structures = defaultStructures;
        for (String raw : args.subList(1, args.size())) {
            int eq = raw.indexOf('=');
            if (eq < 1) {
                return bad("bad-option", raw);
            }
            String key = raw.substring(0, eq).toLowerCase(Locale.ROOT);
            String value = raw.substring(eq + 1);
            switch (key) {
                case "type", "kind" -> {
                    var k = WorldKind.parse(value);
                    if (k.isEmpty()) {
                        return bad("bad-type", value);
                    }
                    kind = k.get();
                }
                case "env", "environment", "dimension" -> {
                    var e = environment(value);
                    if (e == null) {
                        return bad("bad-environment", value);
                    }
                    env = e;
                }
                case "seed" -> {
                    if (value.equalsIgnoreCase("random")) {
                        seed = null;
                    } else {
                        seed = parseSeed(value);
                    }
                }
                case "difficulty" -> {
                    Difficulty d = difficulty(value);
                    if (d == null) {
                        return bad("bad-difficulty", value);
                    }
                    difficulty = d;
                }
                case "structures" -> {
                    if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) {
                        return bad("bad-option", raw);
                    }
                    structures = Boolean.parseBoolean(value);
                }
                default -> {
                    return bad("bad-option", raw);
                }
            }
        }
        return new Parsed(new WorldSpec(name, env, kind, seed, difficulty, structures), null, "");
    }

    /** Numbers are used as they are, any other text is hashed the way vanilla does. */
    public static Long parseSeed(String text) {
        String t = text.trim();
        try {
            return Long.parseLong(t);
        } catch (NumberFormatException e) {
            return (long) t.hashCode();
        }
    }

    public static World.Environment environment(String text) {
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "normal", "overworld" -> World.Environment.NORMAL;
            case "nether" -> World.Environment.NETHER;
            case "end", "the_end" -> World.Environment.THE_END;
            default -> null;
        };
    }

    public static Difficulty difficulty(String text) {
        try {
            return Difficulty.valueOf(text.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Parsed bad(String key, String detail) {
        return new Parsed(null, key, detail);
    }
}
