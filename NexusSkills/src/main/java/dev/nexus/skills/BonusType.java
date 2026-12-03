package dev.nexus.skills;

/** Passive skill bonuses. Values are percent, except MAX_HEALTH (health points, 2 = one heart). */
public enum BonusType {
    /** Chance in percent that blocks broken (and fish caught) through this skill's sources drop twice. */
    DOUBLE_DROPS("double-drops"),
    /** Extra melee damage in percent. */
    MELEE_DAMAGE("melee-damage"),
    /** Extra bow and crossbow damage in percent. */
    BOW_DAMAGE("bow-damage"),
    /** Less damage taken from mobs and players, in percent. */
    DAMAGE_REDUCTION("damage-reduction"),
    /** Extra maximum health points. */
    MAX_HEALTH("max-health");

    private final String id;

    BonusType(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static BonusType byId(String id) {
        for (BonusType t : values()) {
            if (t.id.equalsIgnoreCase(id) || t.name().equalsIgnoreCase(id)) {
                return t;
            }
        }
        return null;
    }
}
