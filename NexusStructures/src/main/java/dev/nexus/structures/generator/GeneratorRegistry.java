package dev.nexus.structures.generator;

import dev.nexus.structures.Template;
import dev.nexus.structures.TemplateLibrary;
import org.bukkit.Material;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The generators that are available, and the checks that turn typed settings into a design. Holds no server state, so it can be used in tests and off the main thread. */
public final class GeneratorRegistry {

    private static final Spec PALETTE = Spec.choice("palette", "Palette", Material.PAINTING, "oak", Palette.names());

    /** A request that passed every check: what will be built and under which template id. */
    public record Design(BuildingGenerator generator, Params params, int[] size, long volume, String templateId) {

        public String title() {
            return generator.title(params) + " (" + params.choice("palette") + ")";
        }
    }

    private final Map<String, BuildingGenerator> generators = new LinkedHashMap<>();

    public GeneratorRegistry() {
        register(new HouseGenerator());
        register(new TowerGenerator());
        register(new WallGenerator());
    }

    public synchronized void register(BuildingGenerator generator) {
        if (!TemplateLibrary.ID.matcher("gen_" + generator.id() + "_00000000").matches()) {
            throw new IllegalArgumentException("generator id " + generator.id() + " cannot be part of a template id");
        }
        generators.put(generator.id(), generator);
    }

    public synchronized boolean unregister(String id) {
        return generators.remove(id) != null;
    }

    public synchronized BuildingGenerator get(String id) {
        return id == null ? null : generators.get(id.toLowerCase(Locale.ROOT));
    }

    public synchronized List<BuildingGenerator> all() {
        return new ArrayList<>(generators.values());
    }

    /** The settings a generator takes: its own, then the palette. */
    public static List<Spec> specsOf(BuildingGenerator g) {
        List<Spec> out = new ArrayList<>(g.specs());
        out.add(PALETTE);
        return out;
    }

    public static Map<String, String> defaultsOf(BuildingGenerator g) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Spec s : specsOf(g)) {
            out.put(s.key(), s.defaultValue());
        }
        return out;
    }

    /**
     * Checks typed settings against a generator's specs. Missing settings take their default. Anything unknown, not a number,
     * outside its range or not in its list is refused, as is a design over {@code maxVolume} blocks.
     */
    public Design design(String type, Map<String, String> raw, long maxVolume) throws GeneratorException {
        BuildingGenerator g = get(type);
        if (g == null) {
            throw new GeneratorException("unknown-type", String.valueOf(type));
        }
        List<Spec> specs = specsOf(g);
        Map<String, String> values = defaultsOf(g);
        for (Map.Entry<String, String> e : raw.entrySet()) {
            String key = e.getKey().toLowerCase(Locale.ROOT);
            Spec spec = specs.stream().filter(s -> s.key().equals(key)).findFirst()
                    .orElseThrow(() -> new GeneratorException("unknown-parameter", key));
            String value = e.getValue().toLowerCase(Locale.ROOT).trim();
            if (spec.isNumber()) {
                int n;
                try {
                    n = Integer.parseInt(value);
                } catch (NumberFormatException ex) {
                    throw new GeneratorException("bad-number", key + "=" + value);
                }
                if (n < spec.min() || n > spec.max()) {
                    throw new GeneratorException("out-of-range", key + " " + spec.min() + " to " + spec.max());
                }
                value = String.valueOf(n);
            } else if (!spec.choices().contains(value)) {
                throw new GeneratorException("bad-choice", key + ": " + String.join(", ", spec.choices()));
            }
            values.put(key, value);
        }
        Params params = new Params(values);
        g.check(params);
        int[] size = g.size(params);
        long volume = (long) size[0] * size[1] * size[2];
        if (volume > maxVolume) {
            throw new GeneratorException("too-big", volume + " > " + maxVolume);
        }
        return new Design(g, params, size, volume, idOf(g, params));
    }

    /** Builds the blocks of a checked design. Pure computation: safe to call from any thread. */
    public Template build(Design design) {
        return design.generator().build(design.params(), Palette.named(design.params().choice("palette")));
    }

    static String idOf(BuildingGenerator g, Params params) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest((g.id() + ' ' + params.canonical()).getBytes(StandardCharsets.UTF_8));
            return "gen_" + g.id() + "_" + HexFormat.of().formatHex(hash, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
