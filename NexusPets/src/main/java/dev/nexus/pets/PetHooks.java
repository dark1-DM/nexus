package dev.nexus.pets;

import dev.nexus.combat.CombatService;

import java.util.UUID;

/** Optional integrations. Built only when the other plugin is running, so a missing plugin never causes a class load error. */
public final class PetHooks {

    private final Object combat;

    public PetHooks(Object combat) {
        this.combat = combat;
    }

    public static PetHooks create(org.bukkit.plugin.PluginManager pm) {
        if (pm.getPlugin("NexusCombat") instanceof dev.nexus.combat.NexusCombat nc && pm.isPluginEnabled("NexusCombat")) {
            return new PetHooks(nc.combat());
        }
        return new PetHooks(null);
    }

    public boolean tagged(UUID id) {
        return combat instanceof CombatService c && c.isTagged(id);
    }
}
