package dev.nexus.structures.hook;

import dev.nexus.mobs.MobService;
import dev.nexus.mobs.TrackedMob;
import org.bukkit.Bukkit;
import org.bukkit.Location;

public final class MobsHook implements MobSpawner {

    private final MobService mobs;

    public MobsHook() {
        this.mobs = Bukkit.getServicesManager().load(MobService.class);
    }

    public boolean available() {
        return mobs != null;
    }

    @Override
    public boolean has(String mobId) {
        return mobs != null && mobs.definition(mobId).isPresent();
    }

    @Override
    public boolean ensure(String mobId, Location at, String ownerKey) {
        if (mobs == null) {
            return false;
        }
        if (mobs.aliveOfSpawner(ownerKey) > 0) {
            return true;
        }
        return mobs.spawn(mobId, at, TrackedMob.Source.API, ownerKey).ok();
    }

    @Override
    public int removeOwned(String ownerPrefix) {
        if (mobs == null) {
            return 0;
        }
        return mobs.remove(t -> t.spawnerId() != null && t.spawnerId().startsWith(ownerPrefix));
    }
}
