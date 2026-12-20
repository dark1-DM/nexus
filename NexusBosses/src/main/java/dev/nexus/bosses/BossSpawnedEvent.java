package dev.nexus.bosses;

import org.bukkit.entity.LivingEntity;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** A boss appeared. {@code instanceKey} is null for world bosses. */
public final class BossSpawnedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final BossDefinition def;
    private final String key;
    private final String instanceKey;
    private final LivingEntity entity;

    public BossSpawnedEvent(BossDefinition def, String key, String instanceKey, LivingEntity entity) {
        this.def = def;
        this.key = key;
        this.instanceKey = instanceKey;
        this.entity = entity;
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

    public LivingEntity entity() {
        return entity;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
