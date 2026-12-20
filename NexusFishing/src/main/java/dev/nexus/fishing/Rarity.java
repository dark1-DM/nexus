package dev.nexus.fishing;

import java.util.Locale;

/** How rare a catch is. Points score tournaments; luck only helps from RARE up. */
public enum Rarity {
    COMMON(1, "<gray>"), UNCOMMON(2, "<#5CE1A0>"), RARE(5, "<#4F8CFF>"), EPIC(10, "<#9d8cff>"), LEGENDARY(25, "<#FFB84D>");

    private final int points;
    private final String color;

    Rarity(int points, String color) {
        this.points = points;
        this.color = color;
    }

    public int points() {
        return points;
    }

    public String color() {
        return color;
    }

    public boolean luckApplies() {
        return ordinal() >= RARE.ordinal();
    }

    public String display() {
        return name().charAt(0) + name().substring(1).toLowerCase(Locale.ROOT);
    }

    public static Rarity parse(String s) {
        try {
            return valueOf(s.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return COMMON;
        }
    }
}
