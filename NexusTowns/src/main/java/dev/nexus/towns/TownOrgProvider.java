package dev.nexus.towns;

import dev.nexus.alliances.Org;
import dev.nexus.alliances.OrgProvider;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Towns as organisations for NexusAlliances: the mayor and assistants decide. Only loaded when NexusAlliances is running. */
public final class TownOrgProvider implements OrgProvider {

    private final TownService towns;

    public TownOrgProvider(TownService towns) {
        this.towns = towns;
    }

    private static Org org(Town t) {
        return new Org("town", t.id().toString(), t.name());
    }

    @Override
    public String kind() {
        return "town";
    }

    @Override
    public Org ofPlayer(UUID player) {
        Town t = towns.town(player);
        return t == null ? null : org(t);
    }

    @Override
    public Org byId(String id) {
        try {
            Town t = towns.byId(UUID.fromString(id));
            return t == null ? null : org(t);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public List<Org> all() {
        return towns.all().stream().map(TownOrgProvider::org).toList();
    }

    @Override
    public boolean canManage(UUID player, Org org) {
        Town t = towns.town(player);
        return t != null && t.id().toString().equals(org.id()) && t.roleOf(player).atLeast(Town.Role.ASSISTANT);
    }

    @Override
    public Collection<UUID> members(Org org) {
        Town t = byId0(org.id());
        return t == null ? List.of() : List.copyOf(t.residents().keySet());
    }

    private Town byId0(String id) {
        try {
            return towns.byId(UUID.fromString(id));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
