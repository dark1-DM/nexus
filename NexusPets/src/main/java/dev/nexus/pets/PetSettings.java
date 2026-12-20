package dev.nexus.pets;

import dev.nexus.core.config.ConfigFile;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public record PetSettings(int baseStable, int maxExtraSlots, double slotCost, int activeCap, int followDistance, int teleportDistance, int defendRadius,
                          int maxLevel, double xpBase, double xpGrowth, Map<String, Double> xpSources, int xpPerMinuteCap, double feedXp, int feedHappiness,
                          int feedCooldownSeconds, int startHappiness, int happinessDecayMinutes, int sulkBelow, int downedSeconds, boolean blockInCombat,
                          Set<String> disabledWorlds, int nameMin, int nameMax, List<String> blockedNames, Map<String, String> rarityColors,
                          boolean resummonOnJoin, double attackCooldownSeconds) {

    public static PetSettings from(ConfigFile c) {
        Map<String, Double> sources = new TreeMap<>();
        var s = c.getSection("xp.sources");
        if (s != null) {
            for (String k : s.getKeys(false)) {
                sources.put(k.toUpperCase(Locale.ROOT), s.getDouble(k));
            }
        }
        Map<String, String> colors = new TreeMap<>();
        var r = c.getSection("rarities");
        if (r != null) {
            for (String k : r.getKeys(false)) {
                colors.put(k, r.getString(k + ".color", "#AAAAAA"));
            }
        }
        List<String> blocked = c.getStringList("names.blocked").stream().map(x -> x.toLowerCase(Locale.ROOT)).toList();
        return new PetSettings(Math.max(1, c.getInt("stable.base", 5)), Math.max(0, c.getInt("stable.max-extra-slots", 10)), Math.max(0, c.getDouble("stable.slot-cost", 500)),
                Math.max(1, c.getInt("limits.active-total", 200)), Math.max(2, c.getInt("follow.distance", 4)), Math.max(8, c.getInt("follow.teleport-distance", 24)),
                Math.max(3, c.getInt("defend.radius", 10)), Math.max(1, c.getInt("xp.max-level", 30)), Math.max(1, c.getDouble("xp.base", 60)),
                Math.max(1.0, c.getDouble("xp.growth", 1.35)), sources, Math.max(1, c.getInt("xp.max-per-minute", 150)), Math.max(0, c.getDouble("feed.xp", 25)),
                Math.max(0, c.getInt("feed.happiness", 15)), Math.max(0, c.getInt("feed.cooldown-seconds", 20)), Math.max(0, Math.min(100, c.getInt("happiness.start", 70))),
                Math.max(1, c.getInt("happiness.decay-minutes", 5)), Math.max(0, c.getInt("happiness.sulk-below", 20)), Math.max(10, c.getInt("downed.seconds", 120)),
                c.getBoolean("summon.block-in-combat", true), new HashSet<>(c.getStringList("disabled-worlds")), Math.max(1, c.getInt("names.min", 2)),
                Math.max(4, c.getInt("names.max", 16)), blocked, colors, c.getBoolean("summon.resummon-on-join", true),
                Math.max(0.2, c.getDouble("defend.attack-cooldown-seconds", 1.0)));
    }

    /** Experience needed to go from {@code level} to the next one. */
    public long xpFor(int level) {
        return Math.round(xpBase * Math.pow(level, xpGrowth));
    }
}
