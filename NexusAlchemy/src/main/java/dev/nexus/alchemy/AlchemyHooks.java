package dev.nexus.alchemy;

import dev.nexus.combat.CombatService;
import org.bukkit.plugin.PluginManager;

import java.util.UUID;

/** Optional NexusCombat link: a player in combat cannot drink. */
public final class AlchemyHooks {

    private final Object combat;

    private AlchemyHooks(Object combat) {
        this.combat = combat;
    }

    public static AlchemyHooks create(PluginManager pm) {
        if (pm.getPlugin("NexusCombat") instanceof dev.nexus.combat.NexusCombat nc && pm.isPluginEnabled("NexusCombat")) {
            return new AlchemyHooks(nc.combat());
        }
        return new AlchemyHooks(null);
    }

    public static AlchemyHooks none() {
        return new AlchemyHooks(null);
    }

    public boolean tagged(UUID id) {
        return combat instanceof CombatService c && c.isTagged(id);
    }
}
