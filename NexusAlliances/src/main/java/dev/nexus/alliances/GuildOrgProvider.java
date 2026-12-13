package dev.nexus.alliances;

import dev.nexus.guilds.Guild;
import dev.nexus.guilds.GuildRank;
import dev.nexus.guilds.GuildService;
import dev.nexus.guilds.event.GuildDisbandedEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Guilds as organisations. Leaders and officers decide. Only loaded when NexusGuilds is running. */
public final class GuildOrgProvider implements OrgProvider, Listener {

    private final GuildService guilds;
    private final AllianceService service;

    public GuildOrgProvider(GuildService guilds, AllianceService service) {
        this.guilds = guilds;
        this.service = service;
    }

    private static Org org(Guild g) {
        return new Org("guild", g.id().toString(), g.name());
    }

    @Override
    public String kind() {
        return "guild";
    }

    @Override
    public Org ofPlayer(UUID player) {
        return guilds.guildOf(player).map(GuildOrgProvider::org).orElse(null);
    }

    @Override
    public Org byId(String id) {
        for (Guild g : guilds.guilds()) {
            if (g.id().toString().equals(id)) {
                return org(g);
            }
        }
        return null;
    }

    @Override
    public List<Org> all() {
        return guilds.guilds().stream().map(GuildOrgProvider::org).toList();
    }

    @Override
    public boolean canManage(UUID player, Org org) {
        Guild g = guilds.guildOf(player).orElse(null);
        if (g == null || !g.id().toString().equals(org.id())) {
            return false;
        }
        Guild.Member m = g.member(player);
        return m != null && m.rank().atLeast(GuildRank.OFFICER);
    }

    @Override
    public Collection<UUID> members(Org org) {
        for (Guild g : guilds.guilds()) {
            if (g.id().toString().equals(org.id())) {
                return g.members().stream().map(Guild.Member::id).toList();
            }
        }
        return List.of();
    }

    @EventHandler
    public void onDisband(GuildDisbandedEvent e) {
        service.orgRemoved(org(e.guild()));
    }
}
