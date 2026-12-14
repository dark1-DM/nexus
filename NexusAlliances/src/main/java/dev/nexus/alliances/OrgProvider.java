package dev.nexus.alliances;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** How Alliances sees one kind of organisation. Guilds and Towns each register one. */
public interface OrgProvider {

    /** Short id such as {@code guild} or {@code town}. */
    String kind();

    /** The organisation the player belongs to, or null. */
    Org ofPlayer(UUID player);

    Org byId(String id);

    List<Org> all();

    /** May this player make diplomacy decisions for the organisation (leader, mayor, officer)? */
    boolean canManage(UUID player, Org org);

    /** Everyone who belongs to the organisation (online or not), used for notices and friendly-fire checks. */
    Collection<UUID> members(Org org);
}
