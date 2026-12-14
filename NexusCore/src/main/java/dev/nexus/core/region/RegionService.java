package dev.nexus.core.region;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Optional;

/**
 * Holds the admin-region provider (NexusWorld) when one is installed. Every method is safe without one: no regions,
 * no flags, no overlaps. A provider that throws is switched off after logging once.
 *
 * @since API 8
 */
@dev.nexus.core.api.ApiStatus.Experimental
public final class RegionService {

    private final java.util.logging.Logger log;
    private volatile RegionProvider provider;

    public RegionService(java.util.logging.Logger log) {
        this.log = log;
    }

    public void setProvider(RegionProvider provider) {
        this.provider = provider;
    }

    /** Removes the provider if it is still the given one (call from the provider's onDisable). */
    public void clearProvider(RegionProvider expected) {
        if (provider == expected) {
            provider = null;
        }
    }

    public boolean available() {
        return provider != null;
    }

    public Optional<RegionProvider> provider() {
        return Optional.ofNullable(provider);
    }

    public List<RegionInfo> regionsAt(Location location) {
        RegionProvider p = provider;
        if (p == null || location == null) {
            return List.of();
        }
        try {
            return p.regionsAt(location);
        } catch (RuntimeException | LinkageError e) {
            fail(p, e);
            return List.of();
        }
    }

    public Optional<Boolean> state(Location location, String flag, Player player) {
        RegionProvider p = provider;
        if (p == null || location == null) {
            return Optional.empty();
        }
        try {
            return p.state(location, flag, player);
        } catch (RuntimeException | LinkageError e) {
            fail(p, e);
            return Optional.empty();
        }
    }

    /** True when a region there explicitly denies the flag for this player (or for everyone when player is null). */
    public boolean denies(Location location, String flag, Player player) {
        return state(location, flag, player).map(v -> !v).orElse(false);
    }

    public String overlap(World world, int minX, int minZ, int maxX, int maxZ) {
        RegionProvider p = provider;
        if (p == null || world == null) {
            return null;
        }
        try {
            return p.overlap(world, minX, minZ, maxX, maxZ);
        } catch (RuntimeException | LinkageError e) {
            fail(p, e);
            return null;
        }
    }

    public boolean define(RegionSpec spec) {
        RegionProvider p = provider;
        return p != null && p.define(spec);
    }

    public boolean exists(String world, String id) {
        RegionProvider p = provider;
        return p != null && p.exists(world, id);
    }

    /** Deletes a region by id (for plugins that define regions for their own content and take them away again). */
    public boolean remove(String world, String id) {
        RegionProvider p = provider;
        return p != null && p.remove(world, id);
    }

    private void fail(RegionProvider p, Throwable e) {
        if (provider == p) {
            provider = null;
            log.warning("Region provider " + p.name() + " switched off after an error: " + e);
        }
    }
}
