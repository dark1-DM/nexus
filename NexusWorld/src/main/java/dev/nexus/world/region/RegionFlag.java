package dev.nexus.world.region;

import java.util.Locale;

/**
 * The allow/deny flags a region can set. {@code memberBypass} flags are always allowed for the region's members and
 * owners; {@code playerFlag} flags are skipped for players with {@code nexusworld.bypass} or
 * {@code nexusworld.bypass.<flag>}.
 */
public enum RegionFlag {
    BUILD("build", true, true, "BRICKS"),
    BREAK("break", true, true, "IRON_PICKAXE"),
    INTERACT("interact", true, true, "LEVER"),
    CONTAINERS("containers", true, true, "CHEST"),
    PVP("pvp", false, true, "IRON_SWORD"),
    DAMAGE("damage", false, true, "GOLDEN_APPLE"),
    HUNGER("hunger", false, true, "COOKED_BEEF"),
    MOB_SPAWNING("mob-spawning", false, false, "PIG_SPAWN_EGG"),
    HOSTILE_MOBS("hostile-mobs", false, false, "ZOMBIE_HEAD"),
    EXPLOSIONS("explosions", false, false, "TNT"),
    FIRE("fire", false, false, "FLINT_AND_STEEL"),
    ENTRY("entry", true, true, "OAK_DOOR"),
    EXIT("exit", true, true, "IRON_DOOR"),
    FLY("fly", false, true, "FEATHER");

    private final String key;
    private final boolean memberBypass;
    private final boolean playerFlag;
    private final String icon;

    RegionFlag(String key, boolean memberBypass, boolean playerFlag, String icon) {
        this.key = key;
        this.memberBypass = memberBypass;
        this.playerFlag = playerFlag;
        this.icon = icon;
    }

    public String key() {
        return key;
    }

    public boolean memberBypass() {
        return memberBypass;
    }

    public boolean playerFlag() {
        return playerFlag;
    }

    public String icon() {
        return icon;
    }

    /** The flag for a name such as {@code pvp} or {@code mob-spawning} (also accepts {@code MOB_SPAWNING}); null if unknown. */
    public static RegionFlag of(String name) {
        if (name == null) {
            return null;
        }
        String n = name.toLowerCase(Locale.ROOT).replace('_', '-');
        for (RegionFlag f : values()) {
            if (f.key.equals(n)) {
                return f;
            }
        }
        return switch (n) {
            case "block-break" -> BREAK;
            case "block-place" -> BUILD;
            case "use", "use-blocks" -> INTERACT;
            case "chest-access" -> CONTAINERS;
            case "tnt", "creeper-explosion", "other-explosion" -> EXPLOSIONS;
            case "fire-spread", "lighter" -> FIRE;
            case "invincible" -> DAMAGE;
            default -> null;
        };
    }
}
