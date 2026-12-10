package dev.nexus.mobs;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.function.LongSupplier;

/**
 * Makes mobs with {@code chase: true} walk to the nearest player and hit them, and gives mobs with an aggro range a target.
 * It only uses the pathfinder and target API, so it works for any mob type without custom goals. Each call handles at most
 * {@code chase.max-active} mobs; the rest wait for the next call.
 */
public final class ChaseTask implements Runnable {

    private static final long ATTACK_COOLDOWN_MS = 1000;

    private final MobService mobs;
    private final LongSupplier clock;
    private int offset;

    public ChaseTask(MobService mobs, LongSupplier clock) {
        this.mobs = mobs;
        this.clock = clock;
    }

    @Override
    public void run() {
        List<TrackedMob> list = mobs.all().stream().filter(t -> t.def().aggroRange() > 0 || t.def().chase()).toList();
        if (list.isEmpty()) {
            return;
        }
        int max = mobs.settings().maxChasing();
        int n = Math.min(max, list.size());
        for (int i = 0; i < n; i++) {
            TrackedMob t = list.get((offset + i) % list.size());
            step(t);
        }
        offset = (offset + n) % Math.max(1, list.size());
    }

    void step(TrackedMob t) {
        Entity e = Bukkit.getEntity(t.entity());
        if (!(e instanceof Mob mob) || !mob.isValid()) {
            return;
        }
        double range = t.def().aggroRange() > 0 ? t.def().aggroRange() : 16;
        Player target = nearest(mob, range);
        if (target == null) {
            return;
        }
        mob.setTarget(target);
        if (!t.def().chase()) {
            return;
        }
        double dist = mob.getLocation().distance(target.getLocation());
        if (dist > 2.2) {
            mob.getPathfinder().moveTo(target, 1.0);
        } else {
            long now = clock.getAsLong();
            if (now - t.lastAttack() >= ATTACK_COOLDOWN_MS) {
                t.lastAttack(now);
                mob.attack(target);
            }
        }
    }

    private static Player nearest(Mob mob, double range) {
        Player best = null;
        double bestSq = range * range;
        for (Player p : mob.getWorld().getPlayers()) {
            if (p.isDead() || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) {
                continue;
            }
            double d = p.getLocation().distanceSquared(mob.getLocation());
            if (d <= bestSq) {
                bestSq = d;
                best = p;
            }
        }
        return best;
    }
}
