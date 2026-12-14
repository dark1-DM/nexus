package dev.nexus.mounts;

import dev.nexus.combat.CombatService;

import java.util.UUID;

/** Optional integrations, built only when the other plugin runs. */
public final class MountHooks {

    private final Object combat;

    public MountHooks(Object combat) {
        this.combat = combat;
    }

    public static MountHooks create(org.bukkit.plugin.PluginManager pm) {
        if (pm.getPlugin("NexusCombat") instanceof dev.nexus.combat.NexusCombat nc && pm.isPluginEnabled("NexusCombat")) {
            return new MountHooks(nc.combat());
        }
        return new MountHooks(null);
    }

    public boolean tagged(UUID id) {
        return combat instanceof CombatService c && c.isTagged(id);
    }
}
