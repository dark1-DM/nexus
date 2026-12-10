package dev.nexus.mobs;

import org.bukkit.entity.LivingEntity;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** A custom mob was created. */
public final class MobSpawnedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final MobDefinition def;
    private final LivingEntity entity;
    private final TrackedMob.Source source;

    public MobSpawnedEvent(MobDefinition def, LivingEntity entity, TrackedMob.Source source) {
        this.def = def;
        this.entity = entity;
        this.source = source;
    }

    public MobDefinition definition() {
        return def;
    }

    public LivingEntity entity() {
        return entity;
    }

    public TrackedMob.Source source() {
        return source;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
