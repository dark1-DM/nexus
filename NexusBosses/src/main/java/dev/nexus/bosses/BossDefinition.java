package dev.nexus.bosses;

import dev.nexus.mobs.MobDefinition;
import org.bukkit.Material;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One boss from bosses.yml. */
public record BossDefinition(String id, String display, Material icon, MobDefinition mob, Map<String, MobDefinition> adds,
                             BarColor barColor, BarStyle barStyle, double arena, double leash, int evadeSeconds, int regenAfterSeconds,
                             int enrageAfterSeconds, double enrageScale, AntiLeech antiLeech, Rewards rewards, Spawn spawn,
                             String event, int maxAdds, List<Phase> phases) {

    /** The mob definition ids NexusMobs knows this boss and its adds under. */
    public static String mobId(String bossId, String name) {
        String id = "boss-" + bossId + (name == null ? "" : "-" + name);
        return id.length() <= 32 ? id : id.substring(0, 32);
    }

    public record AntiLeech(double minDamage, double minShare, int minPresenceSeconds, int activeWindowSeconds) {
        public static final AntiLeech OFF = new AntiLeech(0, 0, 0, 0);
    }

    public record Tier(int fromRank, int toRank, String table) {
        public boolean covers(int rank) {
            return rank >= fromRank && rank <= toRank;
        }
    }

    public record Rewards(List<Tier> tiers, String participation, boolean partyShare) {
        /** The table for a rank, or the participation table when no tier covers it. Empty string when there is none. */
        public String tableFor(int rank) {
            if (rank > 0) {
                for (Tier t : tiers) {
                    if (t.covers(rank)) {
                        return t.table();
                    }
                }
            }
            return participation;
        }
    }

    public record Spawn(boolean enabled, String world, double x, double y, double z, int respawnMinutes) {
        public static final Spawn NONE = new Spawn(false, "", 0, 0, 0, 0);
    }

    public enum AbilityType { SLAM, LIGHTNING, SUMMON, CHARGE, PULL, HAZARD, HEAL_PULSE }

    public record Ability(AbilityType type, int everySeconds, int windupTicks, double radius, double damage, int count, String add,
                          int seconds, double strength) {
    }

    /** A phase starts when the health is at or below {@code healthPercent} or {@code afterSeconds} have passed since the fight began. */
    public record Phase(String name, double healthPercent, int afterSeconds, String message, double healPercent, int invulnerableSeconds,
                        List<Ability> abilities) {
    }

    public MobDefinition addDefinition(String name) {
        return adds.get(name);
    }

    public static BossDefinition from(String rawId, ConfigurationSection s, List<String> errors) {
        String id = rawId.toLowerCase(Locale.ROOT);
        if (!id.matches("[a-z0-9_-]{1,20}")) {
            errors.add(rawId + ": the id may only use letters, digits, - and _ (up to 20 characters)");
            return null;
        }
        ConfigurationSection mobSection = s.getConfigurationSection("mob");
        if (mobSection == null) {
            errors.add(id + ": there is no 'mob' section");
            return null;
        }
        List<String> mobErrors = new ArrayList<>();
        MobDefinition mob = MobDefinition.from(mobId(id, null), mobSection, mobErrors);
        if (mob == null) {
            mobErrors.forEach(e -> errors.add(id + ": " + e));
            return null;
        }
        mobErrors.forEach(e -> errors.add(id + ": " + e));
        if (!mob.lootTable().isBlank()) {
            errors.add(id + ": the mob has a loot-table; it is ignored here, rewards come from the rewards section");
            mob = withoutLoot(mob);
        }
        Map<String, MobDefinition> adds = new LinkedHashMap<>();
        ConfigurationSection addSection = s.getConfigurationSection("adds");
        if (addSection != null) {
            for (String name : addSection.getKeys(false)) {
                ConfigurationSection a = addSection.getConfigurationSection(name);
                String key = name.toLowerCase(Locale.ROOT);
                if (a == null || !key.matches("[a-z0-9_]{1,12}")) {
                    errors.add(id + ": add '" + name + "' needs a short lower-case name and a section");
                    continue;
                }
                MobDefinition def = MobDefinition.from(mobId(id, key), a, mobErrors);
                if (def != null) {
                    adds.put(key, !def.lootTable().isBlank() ? withoutLoot(def) : def);
                }
            }
            mobErrors.forEach(e -> errors.add(id + ": " + e));
        }
        BarColor color = parseEnum(BarColor.class, s.getString("bar.color", "PURPLE"), BarColor.PURPLE);
        BarStyle style = parseEnum(BarStyle.class, s.getString("bar.style", "SEGMENTED_10"), BarStyle.SEGMENTED_10);
        AntiLeech leech = AntiLeech.OFF;
        ConfigurationSection al = s.getConfigurationSection("anti-leech");
        if (al != null) {
            leech = new AntiLeech(Math.max(0, al.getDouble("min-damage", 0)), Math.max(0, Math.min(1, al.getDouble("min-share", 0))),
                    Math.max(0, al.getInt("min-presence-seconds", 0)), Math.max(0, al.getInt("active-window-seconds", 0)));
        }
        List<Tier> tiers = new ArrayList<>();
        ConfigurationSection rw = s.getConfigurationSection("rewards");
        String participation = "";
        boolean partyShare = true;
        if (rw != null) {
            participation = rw.getString("participation", "");
            partyShare = rw.getBoolean("party-share", true);
            for (Map<?, ?> m : rw.getMapList("tiers")) {
                Tier t = tier(String.valueOf(m.get("ranks")), m.get("table") == null ? "" : String.valueOf(m.get("table")));
                if (t == null) {
                    errors.add(id + ": bad reward tier " + m);
                } else {
                    tiers.add(t);
                }
            }
        }
        Spawn spawn = Spawn.NONE;
        ConfigurationSection sp = s.getConfigurationSection("spawn");
        if (sp != null) {
            spawn = new Spawn(sp.getBoolean("enabled", false), sp.getString("world", "world"), sp.getDouble("x"), sp.getDouble("y", 64),
                    sp.getDouble("z"), Math.max(0, sp.getInt("respawn-minutes", 60)));
        }
        List<Phase> phases = new ArrayList<>();
        for (Map<?, ?> m : s.getMapList("phases")) {
            Phase p = phase(id, m, errors);
            if (p != null) {
                phases.add(p);
            }
        }
        if (phases.isEmpty()) {
            phases.add(new Phase("Fight", 100, 0, "", 0, 0, List.of()));
        }
        return new BossDefinition(id, s.getString("display", id), material(s.getString("icon", "WITHER_SKELETON_SKULL")), mob, Map.copyOf(adds),
                color, style, Math.max(8, s.getDouble("arena", 40)), Math.max(16, s.getDouble("leash", 60)),
                Math.max(0, s.getInt("evade-seconds", 45)), Math.max(0, s.getInt("regen-after-seconds", 0)),
                Math.max(0, s.getInt("enrage.after-seconds", 0)), Math.max(1, s.getDouble("enrage.damage-scale", 1.5)), leech,
                new Rewards(List.copyOf(tiers), participation, partyShare), spawn, s.getString("event", ""),
                Math.max(1, s.getInt("max-adds", 8)), List.copyOf(phases));
    }

    private static MobDefinition withoutLoot(MobDefinition d) {
        return new MobDefinition(d.id(), d.display(), d.type(), d.health(), d.damage(), d.speed(), d.armor(), d.followRange(),
                d.knockbackResistance(), d.scale(), d.equipment(), d.glowing(), d.nameVisible(), d.silent(), d.baby(), "", d.xp(),
                d.vanillaDrops(), d.onHit(), d.aggroRange(), d.chase(), d.maxAlive(), d.despawnMinutes(), d.spawn());
    }

    /** "1", "2-3" or "4+" (the last one is open ended). */
    static Tier tier(String ranks, String table) {
        if (table.isBlank()) {
            return null;
        }
        try {
            String r = ranks.trim();
            if (r.endsWith("+")) {
                return new Tier(Integer.parseInt(r.substring(0, r.length() - 1)), Integer.MAX_VALUE, table);
            }
            int dash = r.indexOf('-');
            if (dash > 0) {
                int a = Integer.parseInt(r.substring(0, dash).trim());
                int b = Integer.parseInt(r.substring(dash + 1).trim());
                return a >= 1 && b >= a ? new Tier(a, b, table) : null;
            }
            int n = Integer.parseInt(r);
            return n >= 1 ? new Tier(n, n, table) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Phase phase(String boss, Map<?, ?> m, List<String> errors) {
        int after = (int) number(m.get("after"), 0);
        // a phase that names only a time never starts by health
        double health = number(m.get("health"), after > 0 ? 0 : 100);
        List<Ability> abilities = new ArrayList<>();
        Object list = m.get("abilities");
        if (list instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map<?, ?> am) {
                    Ability a = ability(boss, am, errors);
                    if (a != null) {
                        abilities.add(a);
                    }
                }
            }
        }
        return new Phase(m.get("name") == null ? "Phase" : String.valueOf(m.get("name")), Math.max(0, Math.min(100, health)), Math.max(0, after),
                m.get("message") == null ? "" : String.valueOf(m.get("message")), Math.max(0, Math.min(100, number(m.get("heal"), 0))),
                Math.max(0, (int) number(m.get("invulnerable"), 0)), List.copyOf(abilities));
    }

    private static Ability ability(String boss, Map<?, ?> m, List<String> errors) {
        AbilityType type;
        try {
            type = AbilityType.valueOf(String.valueOf(m.get("type")).toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            errors.add(boss + ": unknown ability type '" + m.get("type") + "'");
            return null;
        }
        return new Ability(type, Math.max(1, (int) number(m.get("every"), 10)), Math.max(0, (int) number(m.get("windup"), 20)),
                Math.max(1, number(m.get("radius"), 5)), Math.max(0, number(m.get("damage"), 5)), Math.max(1, (int) number(m.get("count"), 1)),
                m.get("add") == null ? "" : String.valueOf(m.get("add")), Math.max(1, (int) number(m.get("seconds"), 5)),
                Math.max(0, number(m.get("strength"), 1)));
    }

    private static double number(Object o, double def) {
        return o instanceof Number n ? n.doubleValue() : def;
    }

    private static Material material(String name) {
        Material m = Material.matchMaterial(name);
        return m == null ? Material.WITHER_SKELETON_SKULL : m;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, E def) {
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return def;
        }
    }
}
