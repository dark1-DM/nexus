package dev.nexus.core.ability;

import dev.nexus.core.api.Nexus;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.SmallFireball;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * One active ability: what it does and its settings, parsed from YAML and run for a player.
 * <p>
 * Movement uses normal velocity and teleports (which anti-cheat plugins expect from plugins); damage goes through
 * Bukkit's damage events, so claims, combat rules and PvP protection still apply.
 *
 * @param params numbers as Double, {@code effects} as a list of maps (effect, amplifier, seconds), {@code commands}
 *               as a list of strings, other text as String
 */
public record AbilityAction(AbilityType type, Map<String, Object> params) {

    public double number(String key, double def) {
        Object v = params.get(key);
        return v instanceof Number n ? n.doubleValue() : def;
    }

    public String text(String key, String def) {
        Object v = params.get(key);
        return v instanceof String s ? s : def;
    }

    /** Parses the {@code type} and settings of an ability section; logs and returns null when it is not usable. */
    public static AbilityAction parse(ConfigurationSection a, Logger log, String where) {
        AbilityType type;
        try {
            type = AbilityType.valueOf(a.getString("type", "").trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warning(where + ": unknown ability type '" + a.getString("type") + "'; skipped.");
            return null;
        }
        Map<String, Object> params = new LinkedHashMap<>();
        for (String k : a.getKeys(false)) {
            Object v = a.get(k);
            if (v instanceof Number n) {
                params.put(k, n.doubleValue());
            } else if (v instanceof String s && !k.equals("type")) {
                params.put(k, s);
            }
        }
        if (type == AbilityType.EFFECTS || type == AbilityType.TARGET_EFFECTS) {
            List<Map<String, Object>> effects = new ArrayList<>();
            for (Map<?, ?> m : a.getMapList("effects")) {
                PotionEffectType t = effect(String.valueOf(m.get("effect")));
                if (t == null) {
                    log.warning(where + ".effects: unknown effect '" + m.get("effect") + "'; skipped.");
                    continue;
                }
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("effect", t);
                e.put("amplifier", m.get("amplifier") instanceof Number n ? n.intValue() : 0);
                e.put("seconds", m.get("seconds") instanceof Number n ? n.intValue() : 10);
                effects.add(e);
            }
            if (effects.isEmpty()) {
                log.warning(where + ": an " + type + " ability needs at least one valid effect; skipped.");
                return null;
            }
            params.put("effects", List.copyOf(effects));
        }
        if (type == AbilityType.COMMAND) {
            List<String> commands = a.getStringList("commands");
            if (commands.isEmpty()) {
                log.warning(where + ": a COMMAND ability needs 'commands'; skipped.");
                return null;
            }
            params.put("commands", List.copyOf(commands));
        }
        if (type == AbilityType.MYTHIC_SKILL && a.getString("skill", "").isBlank()) {
            log.warning(where + ": a MYTHIC_SKILL ability needs 'skill' (the MythicMobs skill id); skipped.");
            return null;
        }
        return new AbilityAction(type, Map.copyOf(params));
    }

    /** A potion effect by its Minecraft name ("speed", "minecraft:night_vision", "Night Vision"); null if unknown. */
    public static PotionEffectType effect(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(name.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_'));
        return key == null ? null : Registry.MOB_EFFECT.get(key);
    }

    /** True when the ability needs a plugin that is not there (it is then shown as unavailable). */
    public boolean unavailable() {
        return type == AbilityType.MYTHIC_SKILL && (!Nexus.isAvailable() || !Nexus.api().integrations().isActive("MythicMobs"));
    }

    /**
     * Runs the ability.
     *
     * @param target the entity that was hit, or null (abilities that need a target then use what the player looks at)
     * @return false when it could not do anything (no target, no safe blink spot, ...), so no cooldown should start
     */
    public boolean run(Player player, LivingEntity target) {
        return switch (type) {
            case DASH -> {
                Vector dir = player.getLocation().getDirection().normalize().multiply(number("strength", 1.6));
                dir.setY(Math.max(dir.getY(), number("lift", 0.3)));
                player.setVelocity(dir);
                yield true;
            }
            case LEAP -> {
                Vector v = player.getLocation().getDirection().setY(0);
                if (v.lengthSquared() > 0) {
                    v.normalize().multiply(number("forward", 0.4));
                }
                v.setY(number("strength", 1.2));
                player.setVelocity(v);
                yield true;
            }
            case HEAL -> {
                var attr = player.getAttribute(Attribute.MAX_HEALTH);
                double max = attr == null ? 20 : attr.getValue();
                if (player.getHealth() >= max) {
                    yield false;
                }
                player.setHealth(Math.min(max, player.getHealth() + number("amount", 6)));
                yield true;
            }
            case EFFECTS -> {
                giveEffects(player);
                yield true;
            }
            case FIREBALL -> {
                SmallFireball ball = player.launchProjectile(SmallFireball.class,
                        player.getLocation().getDirection().multiply(number("speed", 1.2)));
                ball.setShooter(player);
                ball.setIsIncendiary(number("incendiary", 0) > 0);
                yield true;
            }
            case BLINK -> blink(player, number("distance", 8));
            case SHOCKWAVE -> shockwave(player);
            case LIGHTNING -> {
                LivingEntity t = target(player, target);
                if (t == null) {
                    yield false;
                }
                t.getWorld().strikeLightningEffect(t.getLocation());
                double damage = number("damage", 4);
                if (damage > 0) {
                    double before = t.getHealth();
                    t.damage(damage, player);
                    yield t.getHealth() < before || t.isDead();
                }
                yield true;
            }
            case TARGET_EFFECTS -> {
                LivingEntity t = target(player, target);
                if (t == null) {
                    yield false;
                }
                giveEffects(t);
                yield true;
            }
            case COMMAND -> {
                LivingEntity t = target;
                boolean console = !"player".equalsIgnoreCase(text("as", "console"));
                @SuppressWarnings("unchecked")
                List<String> commands = (List<String>) params.get("commands");
                for (String raw : commands) {
                    String cmd = raw.replace("{player}", player.getName())
                            .replace("{target}", t == null ? "" : t.getName());
                    cmd = cmd.startsWith("/") ? cmd.substring(1) : cmd;
                    Bukkit.dispatchCommand(console ? Bukkit.getConsoleSender() : player, cmd);
                }
                yield true;
            }
            case MYTHIC_SKILL -> castMythicSkill(player, text("skill", ""));
        };
    }

    private void giveEffects(LivingEntity entity) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> effects = (List<Map<String, Object>>) params.get("effects");
        for (Map<String, Object> e : effects) {
            entity.addPotionEffect(new PotionEffect((PotionEffectType) e.get("effect"), ((Integer) e.get("seconds")) * 20,
                    (Integer) e.get("amplifier"), false, true, true));
        }
    }

    private LivingEntity target(Player player, LivingEntity given) {
        if (given != null) {
            return given;
        }
        double range = number("range", 16);
        RayTraceResult hit = player.getWorld().rayTraceEntities(player.getEyeLocation(), player.getEyeLocation().getDirection(),
                range, 0.3, e -> e instanceof LivingEntity && !e.equals(player));
        if (hit == null || !(hit.getHitEntity() instanceof LivingEntity t)) {
            return null;
        }
        RayTraceResult wall = player.getWorld().rayTraceBlocks(player.getEyeLocation(), player.getEyeLocation().getDirection(),
                player.getEyeLocation().distance(t.getEyeLocation()));
        return wall == null ? t : null; // no hitting through walls
    }

    private boolean shockwave(Player player) {
        double radius = number("radius", 4);
        double damage = number("damage", 4);
        double knockback = number("knockback", 1.0);
        int hit = 0;
        for (Entity e : player.getNearbyEntities(radius, radius, radius)) {
            if (!(e instanceof LivingEntity target) || e.equals(player) || target.isDead()) {
                continue;
            }
            if (target instanceof Player && damage <= 0) {
                continue; // knockback alone would skip PvP protection
            }
            double before = target.getHealth();
            if (damage > 0) {
                target.damage(damage, player);
                if (target.getHealth() >= before && !target.isDead()) {
                    continue; // damage was cancelled (protected area, PvP off, ...)
                }
            }
            Vector push = target.getLocation().toVector().subtract(player.getLocation().toVector());
            if (push.lengthSquared() < 1e-6) {
                push = new Vector(0, 0, 0);
            } else {
                push.normalize().multiply(knockback);
            }
            push.setY(0.35);
            target.setVelocity(push);
            hit++;
        }
        return hit > 0;
    }

    private static boolean blink(Player player, double distance) {
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        // The real eye height: origins and the scale attribute make players smaller or bigger than 1.62.
        double eyeHeight = eye.getY() - player.getLocation().getY();
        RayTraceResult hit = player.getWorld().rayTraceBlocks(eye, dir, distance);
        double reach = hit == null ? distance : Math.max(0, eye.toVector().distance(hit.getHitPosition()) - 1);
        for (double d = reach; d >= 1; d -= 0.5) {
            Location target = eye.clone().add(dir.clone().multiply(d));
            target.setY(target.getY() - eyeHeight);
            Block feet = target.getBlock();
            Block head = feet.getRelative(0, 1, 0);
            if (feet.isPassable() && head.isPassable() && !feet.isLiquid() && !head.isLiquid()) {
                Location to = feet.getLocation().add(0.5, 0, 0.5);
                to.setYaw(player.getLocation().getYaw());
                to.setPitch(player.getLocation().getPitch());
                player.setFallDistance(0);
                return player.teleport(to, PlayerTeleportEvent.TeleportCause.PLUGIN);
            }
        }
        return false;
    }

    /**
     * Casts a MythicMobs skill through its public API ({@code MythicBukkit.inst().getAPIHelper().castSkill(caster, id)}),
     * looked up at run time so MythicMobs is never needed to load Nexus.
     */
    private static boolean castMythicSkill(Player player, String skill) {
        if (!Nexus.isAvailable() || !Nexus.api().integrations().isActive("MythicMobs")) {
            return false;
        }
        try {
            Class<?> mythic = Class.forName("io.lumine.mythic.bukkit.MythicBukkit");
            Object inst = mythic.getMethod("inst").invoke(null);
            Object helper = inst.getClass().getMethod("getAPIHelper").invoke(inst);
            Method cast = helper.getClass().getMethod("castSkill", Entity.class, String.class);
            return Boolean.TRUE.equals(cast.invoke(helper, player, skill));
        } catch (ReflectiveOperationException | LinkageError e) {
            Logger.getLogger("NexusCore").warning("Could not cast MythicMobs skill '" + skill + "': " + e);
            return false;
        }
    }
}
