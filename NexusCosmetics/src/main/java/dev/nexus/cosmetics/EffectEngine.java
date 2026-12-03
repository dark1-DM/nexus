package dev.nexus.cosmetics;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * One repeating task draws every looping effect (particles, trails), runs one-shot animations (join, kill, victory),
 * previews and moves pets. Particles are sent per viewer, so players who hide other players' cosmetics don't get them,
 * and a server-wide budget per update keeps big crowds cheap.
 */
public final class EffectEngine {

    /** A running one-shot animation, at a fixed place. {@code onlyFor} limits it to one viewer (previews). */
    private static final class Animation {
        final UUID owner;
        final Location at;
        final float yaw;
        final EffectSpec spec;
        final Player onlyFor;
        int age;

        Animation(UUID owner, Location at, EffectSpec spec, Player onlyFor) {
            this.owner = owner;
            this.at = at;
            this.yaw = at.getYaw();
            this.spec = spec;
            this.onlyFor = onlyFor;
        }
    }

    /** A preview of a looping cosmetic around the viewer, seen only by them. */
    private record Preview(Player viewer, Cosmetic cosmetic, long endTick) {
    }

    private final NexusCosmetics plugin;
    private final NamespacedKey fireworkKey;
    private final List<Animation> animations = new ArrayList<>();
    private final List<Preview> previews = new ArrayList<>();
    private BukkitTask task;
    private long tick;
    private int interval = 2;
    private int lastParticles;
    private int lastLooping;

    EffectEngine(NexusCosmetics plugin) {
        this.plugin = plugin;
        this.fireworkKey = new NamespacedKey(plugin, "firework");
    }

    void start() {
        stop();
        interval = Math.max(1, plugin.settingsFile().getInt("engine.tick-interval", 2));
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::update, interval, interval);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        animations.clear();
        previews.clear();
    }

    NamespacedKey fireworkKey() {
        return fireworkKey;
    }

    /** One engine update. Public for tests. */
    public void update() {
        tick += interval;
        CosmeticService service = plugin.cosmetics();
        int budget = Math.max(1, plugin.settingsFile().getInt("engine.max-particles-per-tick", 4000));
        double view = plugin.settingsFile().getDouble("engine.view-distance", 32);
        double viewSq = view * view;
        double minMove = plugin.settingsFile().getDouble("trail.min-move", 0.08);
        long afkMillis = plugin.settingsFile().getLong("engine.pause-when-afk-seconds", 0) * 1000L;
        int sent = 0;
        int looping = 0;
        long now = System.currentTimeMillis();
        for (Player owner : plugin.getServer().getOnlinePlayers()) {
            PlayerState state = service.state(owner.getUniqueId());
            if (state == null) {
                continue;
            }
            Location loc = owner.getLocation();
            Location previous = state.lastLocation;
            boolean moved = previous != null && previous.getWorld() == loc.getWorld() && previous.distanceSquared(loc) >= minMove * minMove;
            if (moved || previous == null || previous.getWorld() != loc.getWorld()) {
                if (moved) {
                    state.lastMoveMillis = now;
                }
                state.lastLocation = loc;
            }
            if (!service.showsCosmetics(owner)) {
                continue;
            }
            for (CosmeticType type : new CosmeticType[]{CosmeticType.PARTICLE, CosmeticType.TRAIL}) {
                Cosmetic c = service.active(owner, type);
                if (c == null) {
                    continue;
                }
                looping++;
                EffectSpec spec = c.effect();
                if ((tick / interval) % spec.interval() != 0 || sent >= budget) {
                    continue;
                }
                if (type == CosmeticType.TRAIL && !moved) {
                    continue;
                }
                if (type == CosmeticType.PARTICLE && afkMillis > 0 && now - state.lastMoveMillis > afkMillis) {
                    continue;
                }
                Location base = type == CosmeticType.TRAIL && previous != null ? previous : loc;
                List<Vector> offsets = type == CosmeticType.TRAIL
                        ? List.of(new Vector(0, 0.15, 0)) : spec.offsets(tick, 0, loc.getYaw());
                for (Player viewer : viewers(owner, viewSq)) {
                    sent += spec.draw(viewer, base, offsets);
                }
            }
        }
        sent += runPreviews();
        sent += runAnimations(viewSq);
        lastParticles = sent;
        lastLooping = looping;
        plugin.pets().tick();
    }

    /** Players who see {@code owner}'s cosmetics: the owner and nearby players who don't hide others' cosmetics. */
    List<Player> viewers(Player owner, double viewSq) {
        List<Player> out = new ArrayList<>();
        World world = owner.getWorld();
        Location at = owner.getLocation();
        for (Player p : world.getPlayers()) {
            if (p == owner) {
                out.add(p);
                continue;
            }
            PlayerState s = plugin.cosmetics().state(p.getUniqueId());
            if ((s == null || !s.hideOthers) && p.getLocation().distanceSquared(at) <= viewSq && p.canSee(owner)) {
                out.add(p);
            }
        }
        return out;
    }

    private int runPreviews() {
        int sent = 0;
        Iterator<Preview> it = previews.iterator();
        while (it.hasNext()) {
            Preview p = it.next();
            if (!p.viewer().isOnline() || tick > p.endTick()) {
                it.remove();
                continue;
            }
            EffectSpec spec = p.cosmetic().effect();
            if ((tick / interval) % spec.interval() != 0) {
                continue;
            }
            Location loc = p.viewer().getLocation();
            List<Vector> offsets = p.cosmetic().type() == CosmeticType.TRAIL
                    ? List.of(new Vector(0.6, 0.15, 0), new Vector(-0.6, 0.15, 0)) : spec.offsets(tick, 0, loc.getYaw());
            sent += spec.draw(p.viewer(), loc, offsets);
        }
        return sent;
    }

    private int runAnimations(double viewSq) {
        int sent = 0;
        Iterator<Animation> it = animations.iterator();
        while (it.hasNext()) {
            Animation a = it.next();
            if (a.at.getWorld() == null || (a.onlyFor != null && !a.onlyFor.isOnline())) {
                it.remove();
                continue;
            }
            double progress = Math.min(1.0, (double) a.age / a.spec.duration());
            List<Vector> offsets = a.spec.offsets(tick, progress, a.yaw);
            if (a.onlyFor != null) {
                sent += a.spec.draw(a.onlyFor, a.at, offsets);
            } else {
                for (Player viewer : a.at.getWorld().getPlayers()) {
                    PlayerState s = plugin.cosmetics().state(viewer.getUniqueId());
                    boolean own = viewer.getUniqueId().equals(a.owner);
                    if ((own || s == null || !s.hideOthers) && viewer.getLocation().distanceSquared(a.at) <= viewSq) {
                        sent += a.spec.draw(viewer, a.at, offsets);
                    }
                }
            }
            a.age += interval;
            if (a.age >= a.spec.duration()) {
                it.remove();
            }
        }
        return sent;
    }

    /**
     * Starts a one-shot effect at {@code at}: sound, firework and lightning straight away, particles over its duration.
     * With {@code onlyFor} set (previews) only that player sees and hears it, and there is no firework or lightning.
     */
    public void play(UUID owner, EffectSpec spec, Location at, Player onlyFor) {
        Location where = at.clone();
        animations.add(new Animation(owner, where, spec, onlyFor));
        World world = where.getWorld();
        if (world == null) {
            return;
        }
        if (spec.sound() != null) {
            if (onlyFor != null) {
                onlyFor.playSound(where, spec.sound(), spec.volume(), spec.pitch());
            } else {
                world.playSound(where, spec.sound(), spec.volume(), spec.pitch());
            }
        }
        if (onlyFor != null) {
            return;
        }
        if (spec.lightning()) {
            world.strikeLightningEffect(where);
        }
        if (spec.firework() != null) {
            Location up = where.clone().add(0, 1.5, 0);
            Firework fw = world.spawn(up, Firework.class, f -> {
                FireworkMeta meta = f.getFireworkMeta();
                meta.addEffect(spec.firework());
                meta.setPower(0);
                f.setFireworkMeta(meta);
                f.getPersistentDataContainer().set(fireworkKey, PersistentDataType.BYTE, (byte) 1);
                f.setPersistent(false);
            });
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (fw.isValid()) {
                    fw.detonate();
                }
            }, 2L);
        }
    }

    /** Shows a looping cosmetic around the viewer for {@code ticks}, only to them. */
    public void preview(Player viewer, Cosmetic cosmetic, int ticks) {
        previews.removeIf(p -> p.viewer().equals(viewer));
        previews.add(new Preview(viewer, cosmetic, tick + ticks));
    }

    boolean previewing(Player viewer) {
        return previews.stream().anyMatch(p -> p.viewer().equals(viewer) && tick <= p.endTick());
    }

    public int animationCount() {
        return animations.size();
    }

    public int lastParticles() {
        return lastParticles;
    }

    public int loopingCount() {
        return lastLooping;
    }

    public long tick() {
        return tick;
    }
}
