package dev.nexus.bosses;

import org.bukkit.Location;
import org.bukkit.boss.BossBar;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The live state of one boss: who was near, who hit it, which phase it is in, what is about to happen. Main thread only. */
public final class BossFight {

    /** Something that happens a little later (the end of a warning). */
    record Pending(long at, Runnable action) {
    }

    /** A patch of ground that hurts once a second between {@code armedAt} and {@code until}. */
    static final class Zone {
        final Location centre;
        final double radius;
        final double damage;
        final long armedAt;
        final long until;
        long nextHit;

        Zone(Location centre, double radius, double damage, long armedAt, long until) {
            this.centre = centre;
            this.radius = radius;
            this.damage = damage;
            this.armedAt = armedAt;
            this.until = until;
            this.nextHit = armedAt;
        }
    }

    final BossDefinition def;
    final String key;
    final String instanceKey;
    final UUID entity;
    final long startedAt;
    final Location home;
    final double healthScale;
    final double damageScale;

    int phase;
    boolean enraged;
    boolean warnedLeash;
    long invulnerableUntil;
    long lastDamaged;
    long emptySince;
    long lastSaved;
    long lastTick;
    Location lastLocation;
    BossBar bar;

    final Map<UUID, Long> presenceMs = new LinkedHashMap<>();
    final Map<UUID, Long> lastHit = new HashMap<>();
    /** Damage dealt before a restart (loaded from the database); the NexusMobs ledger only knows what happened since. */
    final Map<UUID, Double> restored = new HashMap<>();
    final List<UUID> adds = new ArrayList<>();
    final Map<Integer, Long> nextAbility = new HashMap<>();
    final List<Pending> pending = new ArrayList<>();
    final List<Zone> zones = new ArrayList<>();

    BossFight(BossDefinition def, String key, String instanceKey, UUID entity, long startedAt, Location home, double healthScale, double damageScale) {
        this.def = def;
        this.key = key;
        this.instanceKey = instanceKey;
        this.entity = entity;
        this.startedAt = startedAt;
        this.home = home;
        this.healthScale = healthScale;
        this.damageScale = damageScale;
        this.lastDamaged = startedAt;
        this.lastTick = startedAt;
        this.lastLocation = home;
    }

    public BossDefinition definition() {
        return def;
    }

    public String key() {
        return key;
    }

    public String instanceKey() {
        return instanceKey;
    }

    public UUID entity() {
        return entity;
    }

    public long startedAt() {
        return startedAt;
    }

    public int phase() {
        return phase;
    }

    public String phaseName() {
        return def.phases().get(Math.min(phase, def.phases().size() - 1)).name();
    }

    public boolean enraged() {
        return enraged;
    }

    public Map<UUID, Long> presenceMs() {
        return presenceMs;
    }

    public int presenceSeconds(UUID player) {
        return (int) (presenceMs.getOrDefault(player, 0L) / 1000);
    }

    /** Serialised ledger for boss_state: {@code uuid:damage:presenceSeconds;...} */
    static String encode(Map<UUID, Double> damage, Map<UUID, Long> presence) {
        StringBuilder sb = new StringBuilder();
        java.util.Set<UUID> ids = new java.util.LinkedHashSet<>(damage.keySet());
        ids.addAll(presence.keySet());
        for (UUID id : ids) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(id).append(':').append(Math.round(damage.getOrDefault(id, 0.0) * 100) / 100.0).append(':').append(presence.getOrDefault(id, 0L) / 1000);
        }
        return sb.toString();
    }

    static void decode(String text, Map<UUID, Double> damage, Map<UUID, Long> presence) {
        if (text == null || text.isBlank()) {
            return;
        }
        for (String part : text.split(";")) {
            String[] f = part.split(":");
            if (f.length < 3) {
                continue;
            }
            try {
                UUID id = UUID.fromString(f[0]);
                damage.put(id, Double.parseDouble(f[1]));
                presence.put(id, Long.parseLong(f[2]) * 1000);
            } catch (IllegalArgumentException e) {
                // a damaged entry is skipped; the rest of the ledger is still good
            }
        }
    }
}
