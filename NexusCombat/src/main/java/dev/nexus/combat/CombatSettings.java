package dev.nexus.combat;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemParser;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Values from NexusCombat's config.yml.
 *
 * @param mobTagSeconds       tag length after fighting monsters
 * @param blockedItems        items that can't be used while tagged (e.g. chorus fruit)
 * @param pearlCooldownSeconds ender pearl cooldown while tagged (0 = vanilla)
 * @param npcLogout           combat-log.npc.enabled: a stand-in body instead of killing at once
 * @param safeZones           safe-zones.enabled
 * @param safeBlockPvp        no PvP inside safe zones
 * @param safeBlockEntry      tagged players can't enter safe zones
 */
public record CombatSettings(int tagSeconds, boolean tagOnMobDamage, boolean tagOnProjectiles, boolean tagVictim,
                             boolean blockCommands, boolean commandWhitelist, List<String> commands,
                             boolean blockTeleports, boolean allowEnderPearls, boolean blockFlight, boolean blockElytra,
                             boolean punishLogout, boolean killOnLogout, boolean punishOnKick, List<String> logoutCommands,
                             boolean actionbar, boolean bossbar, boolean allowPvpToggle, int toggleCooldownSeconds,
                             int newbieProtectionMinutes, Set<String> disabledWorlds,
                             int mobTagSeconds, Set<Material> blockedItems, int pearlCooldownSeconds,
                             BossBar.Color bossbarColor, BossBar.Overlay bossbarOverlay,
                             boolean npcLogout, int npcSeconds, EntityType npcType,
                             boolean safeZones, boolean safeBlockPvp, boolean safeBlockEntry,
                             boolean worldGuard, boolean worldGuardPvpDeny, Set<String> worldGuardRegions) {

    public static CombatSettings from(ConfigFile c) {
        Set<String> worlds = new HashSet<>();
        c.getStringList("combat.disabled-worlds").forEach(w -> worlds.add(w.toLowerCase(Locale.ROOT)));
        int tag = Math.max(1, c.getInt("combat.tag-seconds", 15));
        Set<Material> blocked = new HashSet<>();
        for (String name : c.getStringList("while-tagged.blocked-items")) {
            Material m = ItemParser.parseMaterial(name);
            if (m != null) {
                blocked.add(m);
            }
        }
        Set<String> regions = new HashSet<>();
        c.getStringList("safe-zones.worldguard.regions").forEach(r -> regions.add(r.toLowerCase(Locale.ROOT)));
        EntityType npc = EntityType.VILLAGER;
        try {
            EntityType t = EntityType.valueOf(c.getString("combat-log.npc.entity", "VILLAGER").toUpperCase(Locale.ROOT));
            if (t.isAlive() && t.isSpawnable()) {
                npc = t;
            }
        } catch (IllegalArgumentException ignored) {
            // keep villager
        }
        return new CombatSettings(
                tag,
                c.getBoolean("combat.tag-on-mob-damage", false),
                c.getBoolean("combat.tag-on-projectiles", true),
                c.getBoolean("combat.tag-victim", true),
                c.getBoolean("while-tagged.block-commands", true),
                c.getString("while-tagged.command-mode", "blacklist").equalsIgnoreCase("whitelist"),
                c.getStringList("while-tagged.commands").stream()
                        .map(s -> s.toLowerCase(Locale.ROOT).replaceFirst("^/", "")).toList(),
                c.getBoolean("while-tagged.block-teleports", true),
                c.getBoolean("while-tagged.allow-ender-pearls", true),
                c.getBoolean("while-tagged.disable-flight", true),
                c.getBoolean("while-tagged.disable-elytra", false),
                c.getBoolean("combat-log.punish", true),
                c.getBoolean("combat-log.kill", true),
                c.getBoolean("combat-log.punish-when-kicked", false),
                c.getStringList("combat-log.commands"),
                c.getBoolean("display.actionbar", true),
                c.getBoolean("display.bossbar", false),
                c.getBoolean("pvp-toggle.enabled", true),
                Math.max(0, c.getInt("pvp-toggle.cooldown-seconds", 60)),
                Math.max(0, c.getInt("newbie-protection.minutes", 30)),
                worlds,
                c.getInt("combat.mob-tag-seconds", 0) > 0 ? c.getInt("combat.mob-tag-seconds", 0) : tag,
                Set.copyOf(blocked),
                Math.max(0, c.getInt("while-tagged.ender-pearl-cooldown-seconds", 0)),
                enumOr(BossBar.Color.class, c.getString("display.bossbar-color", "RED"), BossBar.Color.RED),
                enumOr(BossBar.Overlay.class, c.getString("display.bossbar-style", "PROGRESS"), BossBar.Overlay.PROGRESS),
                c.getBoolean("combat-log.npc.enabled", false),
                Math.max(5, c.getInt("combat-log.npc.seconds", 30)),
                npc,
                c.getBoolean("safe-zones.enabled", true),
                c.getBoolean("safe-zones.block-pvp", true),
                c.getBoolean("safe-zones.block-entry-while-tagged", true),
                c.getBoolean("safe-zones.worldguard.enabled", true),
                c.getBoolean("safe-zones.worldguard.pvp-deny-is-safe", true),
                Set.copyOf(regions));
    }

    private static <E extends Enum<E>> E enumOr(Class<E> type, String name, E def) {
        try {
            return Enum.valueOf(type, name.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_'));
        } catch (IllegalArgumentException | NullPointerException e) {
            return def;
        }
    }

    public boolean worldDisabled(String world) {
        return disabledWorlds.contains(world.toLowerCase(Locale.ROOT));
    }
}
