package dev.nexus.structures.generator;

import dev.nexus.structures.Template;
import org.bukkit.Material;

import java.util.List;

/**
 * A rule that builds a {@link Template} from a few settings. A generator is pure: it reads nothing from the world and holds no
 * state, so the same settings always give the same blocks and it can run off the main thread. Other plugins add their own with
 * {@link GeneratorRegistry#register}.
 */
public interface BuildingGenerator {

    /** Lower-case id used in commands and in saved template ids (letters, digits and dashes). */
    String id();

    String name();

    String description();

    Material icon();

    /** The settings of this generator, without the palette (the registry adds that). */
    List<Spec> specs();

    /** Width, height and depth of the result, from the checked settings; used to refuse a design before it is built. */
    int[] size(Params params);

    /** Offset of the template's ground row from the player's feet (-1 when the first row replaces the ground block). */
    default int groundOffset() {
        return -1;
    }

    /** Refuses combinations of settings that cannot be built, before any block is made. */
    default void check(Params params) throws GeneratorException {
    }

    Template build(Params params, Palette palette);

    /** A short readable name of one design, like {@code House 9x7, 2 floors}. */
    String title(Params params);
}
