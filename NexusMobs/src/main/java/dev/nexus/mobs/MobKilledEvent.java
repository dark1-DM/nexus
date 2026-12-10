package dev.nexus.mobs;

import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A custom mob died. {@code participants} are the players who share the rewards. Fired after drops and loot were handled. */
public final class MobKilledEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final MobDefinition def;
    private final LivingEntity entity;
    private final Player killer;
    private final List<Player> participants;
    private final Map<UUID, Double> damage;

    public MobKilledEvent(MobDefinition def, LivingEntity entity, Player killer, List<Player> participants, Map<UUID, Double> damage) {
        this.def = def;
        this.entity = entity;
        this.killer = killer;
        this.participants = participants;
        this.damage = damage;
    }

    public MobDefinition definition() {
        return def;
    }

    public LivingEntity entity() {
        return entity;
    }

    public Player killer() {
        return killer;
    }

    public List<Player> participants() {
        return participants;
    }

    public Map<UUID, Double> damage() {
        return damage;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
