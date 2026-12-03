package net.citizensnpcs.api;

import org.bukkit.entity.Entity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Test stand-in for the Citizens API (only what Nexus calls by reflection). */
public final class CitizensAPI {

    public static final Registry REGISTRY = new Registry();

    private CitizensAPI() {
    }

    public static Registry getNPCRegistry() {
        return REGISTRY;
    }

    public static final class Registry {
        public final Map<UUID, Npc> npcs = new HashMap<>();

        public Npc getNPC(Entity entity) {
            return npcs.get(entity.getUniqueId());
        }
    }

    public static final class Npc {
        private final int id;

        public Npc(int id) {
            this.id = id;
        }

        public int getId() {
            return id;
        }
    }
}
