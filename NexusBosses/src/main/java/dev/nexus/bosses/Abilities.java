package dev.nexus.bosses;

import dev.nexus.mobs.MobDefinition;
import dev.nexus.mobs.MobService;
import dev.nexus.mobs.TrackedMob;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * What a boss does: every ability warns first (particles and a sound at the place it will hit), then lands after the windup, so a
 * player who moves away is not hit. Everything here runs on the main thread from the fight tick.
 */
final class Abilities {

    private final MobService mobs;
    private final Random random;
    private final int maxZones;

    Abilities(MobService mobs, Random random, int maxZones) {
        this.mobs = mobs;
        this.random = random;
        this.maxZones = maxZones;
    }

    private static double scaled(BossFight f, double base) {
        return base * f.damageScale * (f.enraged ? f.def.enrageScale() : 1.0);
    }

    /** Starts an ability. {@code present} are the players inside the arena. */
    void start(BossFight f, LivingEntity boss, BossDefinition.Ability a, List<Player> present, long now) {
        if (present.isEmpty() && a.type() != BossDefinition.AbilityType.HAZARD) {
            return;
        }
        switch (a.type()) {
            case SLAM -> slam(f, boss, a, now);
            case LIGHTNING -> lightning(f, boss, a, present, now);
            case SUMMON -> summon(f, boss, a);
            case CHARGE -> charge(f, boss, a, present, now);
            case PULL -> pull(boss, a, present);
            case HAZARD -> hazard(f, a, present, now);
            case HEAL_PULSE -> healPulse(f, boss, a);
        }
    }

    private static long windupMs(BossDefinition.Ability a) {
        return a.windupTicks() * 50L;
    }

    private static void ring(Location c, double radius, Particle particle) {
        World w = c.getWorld();
        int points = (int) Math.max(16, Math.min(64, radius * 8));
        for (int i = 0; i < points; i++) {
            double ang = 2 * Math.PI * i / points;
            w.spawnParticle(particle, c.getX() + Math.cos(ang) * radius, c.getY() + 0.15, c.getZ() + Math.sin(ang) * radius, 1, 0, 0, 0, 0);
        }
    }

    private static boolean inside(Location centre, Player p, double radius) {
        if (!p.getWorld().equals(centre.getWorld()) || p.isDead()) {
            return false;
        }
        Location l = p.getLocation();
        double dx = l.getX() - centre.getX();
        double dz = l.getZ() - centre.getZ();
        return dx * dx + dz * dz <= radius * radius && Math.abs(l.getY() - centre.getY()) <= 4;
    }

    private static void hurt(Player p, double amount, LivingEntity source) {
        if (p.getGameMode() == org.bukkit.GameMode.SPECTATOR || p.getGameMode() == org.bukkit.GameMode.CREATIVE || amount <= 0) {
            return;
        }
        p.damage(amount, source);
    }

    // ------------------------------------------------------------------ the abilities

    private void slam(BossFight f, LivingEntity boss, BossDefinition.Ability a, long now) {
        Location centre = boss.getLocation().clone();
        ring(centre, a.radius(), Particle.CRIT);
        centre.getWorld().playSound(centre, Sound.ENTITY_IRON_GOLEM_ATTACK, 1.5f, 0.6f);
        f.pending.add(new BossFight.Pending(now + windupMs(a), () -> {
            World w = centre.getWorld();
            w.spawnParticle(Particle.EXPLOSION, centre, 3, a.radius() / 4, 0.2, a.radius() / 4, 0);
            w.playSound(centre, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 0.8f);
            for (Player p : w.getPlayers()) {
                if (inside(centre, p, a.radius())) {
                    hurt(p, scaled(f, a.damage()), boss);
                    Vector away = p.getLocation().toVector().subtract(centre.toVector()).setY(0);
                    if (away.lengthSquared() > 0.0001) {
                        p.setVelocity(away.normalize().multiply(0.5 * a.strength()).setY(0.35 * a.strength()));
                    }
                }
            }
        }));
    }

    private void lightning(BossFight f, LivingEntity boss, BossDefinition.Ability a, List<Player> present, long now) {
        List<Player> pool = new ArrayList<>(present);
        Collections.shuffle(pool, random);
        for (Player target : pool.subList(0, Math.min(a.count(), pool.size()))) {
            Location spot = target.getLocation().clone();
            ring(spot, a.radius(), Particle.ELECTRIC_SPARK);
            spot.getWorld().playSound(spot, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.6f, 1.6f);
            f.pending.add(new BossFight.Pending(now + windupMs(a), () -> {
                World w = spot.getWorld();
                w.strikeLightningEffect(spot);
                for (Player p : w.getPlayers()) {
                    if (inside(spot, p, a.radius())) {
                        hurt(p, scaled(f, a.damage()), boss);
                    }
                }
            }));
        }
    }

    private void summon(BossFight f, LivingEntity boss, BossDefinition.Ability a) {
        MobDefinition add = f.def.addDefinition(a.add());
        if (add == null) {
            return;
        }
        f.adds.removeIf(id -> {
            var e = org.bukkit.Bukkit.getEntity(id);
            return e == null || !e.isValid();
        });
        int room = f.def.maxAdds() - f.adds.size();
        for (int i = 0; i < Math.min(a.count(), room); i++) {
            double ang = random.nextDouble() * 2 * Math.PI;
            Location at = boss.getLocation().clone().add(Math.cos(ang) * 3, 0.2, Math.sin(ang) * 3);
            var r = mobs.spawn(add, at, TrackedMob.Source.API, null);
            if (r.ok()) {
                f.adds.add(r.entity().getUniqueId());
                at.getWorld().spawnParticle(Particle.SOUL, at, 12, 0.3, 0.5, 0.3, 0.02);
            }
        }
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_EVOKER_PREPARE_SUMMON, 1.2f, 0.8f);
    }

    private void charge(BossFight f, LivingEntity boss, BossDefinition.Ability a, List<Player> present, long now) {
        List<Player> reachable = present.stream().filter(p -> p.getLocation().distanceSquared(boss.getLocation()) <= a.radius() * a.radius()).toList();
        if (reachable.isEmpty()) {
            return;
        }
        Player target = reachable.get(random.nextInt(reachable.size()));
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 1.2f, 1.0f);
        boss.getWorld().spawnParticle(Particle.ANGRY_VILLAGER, boss.getEyeLocation(), 6, 0.4, 0.3, 0.4, 0);
        f.pending.add(new BossFight.Pending(now + windupMs(a), () -> {
            if (!boss.isValid() || !target.isOnline() || !target.getWorld().equals(boss.getWorld())) {
                return;
            }
            Vector dir = target.getLocation().toVector().subtract(boss.getLocation().toVector()).setY(0);
            if (dir.lengthSquared() < 0.01) {
                return;
            }
            boss.setVelocity(dir.normalize().multiply(1.5).setY(0.25));
            f.pending.add(new BossFight.Pending(f.lastTick + 400, () -> {
                if (!boss.isValid()) {
                    return;
                }
                for (Player p : boss.getWorld().getPlayers()) {
                    if (!p.isDead() && p.getLocation().distanceSquared(boss.getLocation()) <= 3.5 * 3.5) {
                        hurt(p, scaled(f, a.damage()), boss);
                        p.setVelocity(p.getLocation().toVector().subtract(boss.getLocation().toVector()).setY(0.2).normalize().multiply(0.8));
                    }
                }
            }));
        }));
    }

    private void pull(LivingEntity boss, BossDefinition.Ability a, List<Player> present) {
        boss.getWorld().playSound(boss.getLocation(), Sound.ENTITY_ENDERMAN_STARE, 1.2f, 0.7f);
        for (Player p : present) {
            double d = p.getLocation().distance(boss.getLocation());
            if (d > a.radius() || d < 3) {
                continue;
            }
            Vector toward = boss.getLocation().toVector().subtract(p.getLocation().toVector()).normalize();
            p.setVelocity(toward.multiply(0.9 * a.strength()).setY(0.3));
            p.getWorld().spawnParticle(Particle.PORTAL, p.getLocation().add(0, 1, 0), 15, 0.3, 0.5, 0.3, 0.2);
        }
    }

    private void hazard(BossFight f, BossDefinition.Ability a, List<Player> present, long now) {
        List<Player> pool = new ArrayList<>(present);
        Collections.shuffle(pool, random);
        for (Player target : pool.subList(0, Math.min(a.count(), pool.size()))) {
            if (f.zones.size() >= maxZones) {
                return;
            }
            Location spot = target.getLocation().clone();
            spot.setY(Math.floor(spot.getY()));
            long armed = now + windupMs(a);
            f.zones.add(new BossFight.Zone(spot, a.radius(), scaled(f, a.damage()), armed, armed + a.seconds() * 1000L));
            ring(spot, a.radius(), Particle.SMOKE);
        }
    }

    private void healPulse(BossFight f, LivingEntity boss, BossDefinition.Ability a) {
        long alive = f.adds.stream().filter(id -> {
            var e = org.bukkit.Bukkit.getEntity(id);
            return e != null && e.isValid();
        }).count();
        if (alive == 0) {
            return;
        }
        double max = boss.getAttribute(Attribute.MAX_HEALTH).getValue();
        boss.setHealth(Math.min(max, boss.getHealth() + max * (a.damage() / 100.0) * alive));
        boss.getWorld().spawnParticle(Particle.HEART, boss.getEyeLocation(), 8, 0.5, 0.5, 0.5, 0);
    }

    /** Called every fight tick: draws and applies the ground zones. */
    void tickZones(BossFight f, LivingEntity boss, long now) {
        f.zones.removeIf(z -> now >= z.until);
        for (BossFight.Zone z : f.zones) {
            if (now < z.armedAt) {
                continue;
            }
            ring(z.centre, z.radius, Particle.FLAME);
            if (now >= z.nextHit) {
                z.nextHit = now + 1000;
                for (Player p : z.centre.getWorld().getPlayers()) {
                    if (inside(z.centre, p, z.radius)) {
                        hurt(p, z.damage, boss);
                    }
                }
            }
        }
    }

    void runPending(BossFight f, long now) {
        if (f.pending.isEmpty()) {
            return;
        }
        List<BossFight.Pending> due = new ArrayList<>();
        f.pending.removeIf(p -> {
            if (now >= p.at()) {
                due.add(p);
                return true;
            }
            return false;
        });
        due.forEach(p -> p.action().run());
    }

    /** Adds are removed when the fight ends. Returns how many were still alive. */
    int clearAdds(BossFight f) {
        int n = 0;
        for (java.util.UUID id : f.adds) {
            var e = org.bukkit.Bukkit.getEntity(id);
            if (e instanceof Mob m && m.isValid()) {
                m.remove();
                n++;
            }
        }
        f.adds.clear();
        return n;
    }
}
