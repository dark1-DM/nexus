package dev.nexus.party;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.teleport.TeleportRequest;
import dev.nexus.core.teleport.TeleportResult;
import dev.nexus.party.event.PartyCreatedEvent;
import dev.nexus.party.event.PartyDisbandedEvent;
import dev.nexus.party.event.PartyMemberJoinedEvent;
import dev.nexus.party.event.PartyMemberLeftEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * All party logic. Everything here runs on the main thread. Parties are kept in memory; only per-player
 * preferences (invites off) are stored, in NexusCore's player data.
 */
public final class PartyService implements Listener {

    /** A pending invitation. */
    public record Invite(UUID partyId, UUID from, String fromName, long expiresAt) {
    }

    private static final String NS = "party";
    private static final String TP_COOLDOWN = "party-tp";

    private final Plugin plugin;
    private final NexusAPI nexus;
    private volatile MessageBundle messages;
    private volatile PartySettings settings;

    private final Map<UUID, Party> byId = new HashMap<>();
    private final Map<UUID, Party> byPlayer = new HashMap<>();
    private final Map<UUID, List<Invite>> invites = new HashMap<>();
    private final Set<UUID> chatMode = ConcurrentHashMap.newKeySet();
    private final Set<UUID> invitesOff = ConcurrentHashMap.newKeySet();

    public PartyService(Plugin plugin, NexusAPI nexus, PartySettings settings, MessageBundle messages) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.settings = settings;
        this.messages = messages;
    }

    public void update(PartySettings settings, MessageBundle messages) {
        this.settings = settings;
        this.messages = messages;
    }

    public PartySettings settings() {
        return settings;
    }

    // ------------------------------------------------------------------ queries

    public Optional<Party> partyOf(UUID player) {
        return Optional.ofNullable(byPlayer.get(player));
    }

    public boolean sameParty(UUID a, UUID b) {
        Party p = byPlayer.get(a);
        return p != null && p == byPlayer.get(b);
    }

    public Collection<Party> parties() {
        return List.copyOf(byId.values());
    }

    public List<Invite> invitesOf(UUID player) {
        pruneInvites(player);
        return List.copyOf(invites.getOrDefault(player, List.of()));
    }

    public boolean invitesDisabled(UUID player) {
        return invitesOff.contains(player);
    }

    public boolean chatModeOn(UUID player) {
        return chatMode.contains(player);
    }

    /** Largest party this leader may run: permission {@code nexusparty.size.<n>} or the default, capped. */
    public int maxSize(Player leader) {
        int limit = nexus.permissions().getLimit(leader, "nexusparty.size.", "nexusparty-size", settings.defaultMaxSize());
        return Math.min(settings.maxSizeCap(), Math.max(settings.defaultMaxSize(), limit == Integer.MAX_VALUE ? settings.maxSizeCap() : limit));
    }

    public int maxSize(Party party) {
        Player leader = plugin.getServer().getPlayer(party.leader());
        return leader != null ? maxSize(leader) : settings.defaultMaxSize();
    }

    // ------------------------------------------------------------------ actions

    public PartyResult create(Player player, String name) {
        if (byPlayer.containsKey(player.getUniqueId())) {
            return PartyResult.ALREADY_IN_PARTY;
        }
        String finalName = name == null || name.isBlank() ? player.getName() + "'s party" : name;
        if (name != null && !name.isBlank() && !settings.namePattern().matcher(name).matches()) {
            return PartyResult.INVALID_NAME;
        }
        Party party = new Party(finalName, player.getUniqueId(), player.getName(), settings.defaultFriendlyFire());
        byId.put(party.id(), party);
        byPlayer.put(player.getUniqueId(), party);
        invites.remove(player.getUniqueId());
        plugin.getServer().getPluginManager().callEvent(new PartyCreatedEvent(party));
        messages.send(player, "party.created", Placeholders.of("party", party.name()));
        return PartyResult.OK;
    }

    public PartyResult invite(Player sender, Player target) {
        Party party = byPlayer.get(sender.getUniqueId());
        if (party == null) {
            return PartyResult.NOT_IN_PARTY;
        }
        if (!party.isLeader(sender.getUniqueId())) {
            return PartyResult.NOT_LEADER;
        }
        if (sender.getUniqueId().equals(target.getUniqueId())) {
            return PartyResult.SELF;
        }
        if (byPlayer.containsKey(target.getUniqueId())) {
            return PartyResult.TARGET_IN_PARTY;
        }
        if (invitesOff.contains(target.getUniqueId()) && !nexus.permissions().has(sender, "nexusparty.bypass.invites-off")) {
            return PartyResult.INVITES_OFF;
        }
        if (party.size() >= maxSize(sender)) {
            return PartyResult.PARTY_FULL;
        }
        if (settings.inviteRange() > 0 && (!sender.getWorld().equals(target.getWorld())
                || sender.getLocation().distance(target.getLocation()) > settings.inviteRange())
                && !nexus.permissions().has(sender, "nexusparty.bypass.invite-range")) {
            return PartyResult.TARGET_OFFLINE;
        }
        pruneInvites(target.getUniqueId());
        List<Invite> list = invites.computeIfAbsent(target.getUniqueId(), k -> new ArrayList<>());
        for (Invite existing : list) {
            if (existing.partyId().equals(party.id())) {
                return PartyResult.ALREADY_INVITED;
            }
        }
        list.add(new Invite(party.id(), sender.getUniqueId(), sender.getName(),
                System.currentTimeMillis() + settings.inviteExpireSeconds() * 1000L));
        Placeholders ph = Placeholders.create().add("player", sender.getName()).add("target", target.getName())
                .add("party", party.name()).add("seconds", settings.inviteExpireSeconds());
        messages.send(sender, "party.invite-sent", ph);
        messages.send(target, "party.invite-received", ph);
        nexus.sounds().play(target, "notification");
        return PartyResult.OK;
    }

    /** Accepts the invite from {@code fromName} (or the newest one when null). */
    public PartyResult accept(Player player, String fromName) {
        if (byPlayer.containsKey(player.getUniqueId())) {
            return PartyResult.ALREADY_IN_PARTY;
        }
        pruneInvites(player.getUniqueId());
        List<Invite> list = invites.getOrDefault(player.getUniqueId(), List.of());
        Invite chosen = null;
        for (int i = list.size() - 1; i >= 0; i--) {
            Invite candidate = list.get(i);
            if (fromName == null || candidate.fromName().equalsIgnoreCase(fromName)) {
                chosen = candidate;
                break;
            }
        }
        if (chosen == null) {
            return PartyResult.NO_INVITE;
        }
        Party party = byId.get(chosen.partyId());
        if (party == null) {
            invites.get(player.getUniqueId()).remove(chosen);
            return PartyResult.NO_INVITE;
        }
        return join(player, party);
    }

    public PartyResult deny(Player player, String fromName) {
        pruneInvites(player.getUniqueId());
        List<Invite> list = invites.get(player.getUniqueId());
        if (list == null || list.isEmpty()) {
            return PartyResult.NO_INVITE;
        }
        Invite chosen = null;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (fromName == null || list.get(i).fromName().equalsIgnoreCase(fromName)) {
                chosen = list.get(i);
                break;
            }
        }
        if (chosen == null) {
            return PartyResult.NO_INVITE;
        }
        list.remove(chosen);
        Player from = plugin.getServer().getPlayer(chosen.from());
        messages.send(player, "party.invite-denied-self", Placeholders.of("player", chosen.fromName()));
        if (from != null) {
            messages.send(from, "party.invite-denied", Placeholders.of("player", player.getName()));
        }
        return PartyResult.OK;
    }

    /** Joins an open party by the leader's name. */
    public PartyResult joinOpen(Player player, String leaderName) {
        for (Party party : byId.values()) {
            if (party.leaderName().equalsIgnoreCase(leaderName) || party.name().equalsIgnoreCase(leaderName)) {
                if (!party.open() && !nexus.permissions().has(player, "nexusparty.bypass.closed")) {
                    return PartyResult.NOT_OPEN;
                }
                return join(player, party);
            }
        }
        return PartyResult.NOT_FOUND;
    }

    private PartyResult join(Player player, Party party) {
        if (byPlayer.containsKey(player.getUniqueId())) {
            return PartyResult.ALREADY_IN_PARTY;
        }
        if (party.size() >= maxSize(party)) {
            return PartyResult.PARTY_FULL;
        }
        party.add(player.getUniqueId(), player.getName());
        byPlayer.put(player.getUniqueId(), party);
        invites.remove(player.getUniqueId());
        plugin.getServer().getPluginManager().callEvent(new PartyMemberJoinedEvent(party, player.getUniqueId()));
        broadcast(party, "party.joined", Placeholders.of("player", player.getName(), "party", party.name()));
        return PartyResult.OK;
    }

    public PartyResult leave(Player player) {
        Party party = byPlayer.get(player.getUniqueId());
        if (party == null) {
            return PartyResult.NOT_IN_PARTY;
        }
        removeMember(party, player.getUniqueId(), "party.left");
        messages.send(player, "party.left-self", Placeholders.of("party", party.name()));
        return PartyResult.OK;
    }

    public PartyResult kick(Player leader, UUID target, String targetName) {
        Party party = byPlayer.get(leader.getUniqueId());
        if (party == null) {
            return PartyResult.NOT_IN_PARTY;
        }
        if (!party.isLeader(leader.getUniqueId())) {
            return PartyResult.NOT_LEADER;
        }
        if (target.equals(leader.getUniqueId())) {
            return PartyResult.SELF;
        }
        if (!party.has(target)) {
            return PartyResult.NOT_MEMBER;
        }
        removeMember(party, target, "party.kicked");
        Player kicked = plugin.getServer().getPlayer(target);
        if (kicked != null) {
            messages.send(kicked, "party.kicked-self", Placeholders.of("party", party.name(), "player", leader.getName()));
        }
        return PartyResult.OK;
    }

    public PartyResult promote(Player leader, UUID target) {
        Party party = byPlayer.get(leader.getUniqueId());
        if (party == null) {
            return PartyResult.NOT_IN_PARTY;
        }
        if (!party.isLeader(leader.getUniqueId())) {
            return PartyResult.NOT_LEADER;
        }
        if (target.equals(leader.getUniqueId())) {
            return PartyResult.SELF;
        }
        if (!party.has(target)) {
            return PartyResult.NOT_MEMBER;
        }
        party.leader(target);
        broadcast(party, "party.promoted", Placeholders.of("player", party.member(target).name(), "party", party.name()));
        return PartyResult.OK;
    }

    public PartyResult disband(Player leader) {
        Party party = byPlayer.get(leader.getUniqueId());
        if (party == null) {
            return PartyResult.NOT_IN_PARTY;
        }
        if (!party.isLeader(leader.getUniqueId())) {
            return PartyResult.NOT_LEADER;
        }
        disband(party, "party.disbanded");
        return PartyResult.OK;
    }

    /** Staff disband of any party. */
    public void forceDisband(Party party) {
        disband(party, "party.disbanded-staff");
    }

    public PartyResult rename(Player leader, String name) {
        Party party = byPlayer.get(leader.getUniqueId());
        if (party == null) {
            return PartyResult.NOT_IN_PARTY;
        }
        if (!party.isLeader(leader.getUniqueId())) {
            return PartyResult.NOT_LEADER;
        }
        if (!settings.namePattern().matcher(name).matches()) {
            return PartyResult.INVALID_NAME;
        }
        party.name(name);
        broadcast(party, "party.renamed", Placeholders.of("party", name, "player", leader.getName()));
        return PartyResult.OK;
    }

    public PartyResult setOpen(Player leader, boolean open) {
        Party party = byPlayer.get(leader.getUniqueId());
        if (party == null) {
            return PartyResult.NOT_IN_PARTY;
        }
        if (!party.isLeader(leader.getUniqueId())) {
            return PartyResult.NOT_LEADER;
        }
        if (open && !settings.allowOpenParties()) {
            return PartyResult.DISABLED;
        }
        party.open(open);
        broadcast(party, open ? "party.now-open" : "party.now-closed", Placeholders.of("player", leader.getName()));
        return PartyResult.OK;
    }

    public PartyResult setFriendlyFire(Player leader, boolean enabled) {
        Party party = byPlayer.get(leader.getUniqueId());
        if (party == null) {
            return PartyResult.NOT_IN_PARTY;
        }
        if (!party.isLeader(leader.getUniqueId())) {
            return PartyResult.NOT_LEADER;
        }
        if (!settings.allowFriendlyFireToggle()) {
            return PartyResult.FRIENDLY_FIRE_LOCKED;
        }
        party.friendlyFire(enabled);
        broadcast(party, enabled ? "party.ff-on" : "party.ff-off", Placeholders.of("player", leader.getName()));
        return PartyResult.OK;
    }

    /** Turns "receive party invites" on or off for a player (stored in NexusCore player data). */
    public void setInvitesDisabled(UUID player, boolean disabled) {
        if (disabled) {
            invitesOff.add(player);
            invites.remove(player);
        } else {
            invitesOff.remove(player);
        }
        nexus.players().setData(player, NS, "invites-off", disabled ? "true" : "false");
    }

    /** Marks a player as not wanting invites without writing the preference again (used after a reload). */
    void setInvitesDisabledQuietly(UUID player) {
        invitesOff.add(player);
    }

    /** Switches chat mode so normal chat goes to the party. */
    public PartyResult toggleChat(Player player) {
        if (!byPlayer.containsKey(player.getUniqueId())) {
            return PartyResult.NOT_IN_PARTY;
        }
        if (!chatMode.remove(player.getUniqueId())) {
            chatMode.add(player.getUniqueId());
            messages.send(player, "chat.mode-on");
        } else {
            messages.send(player, "chat.mode-off");
        }
        return PartyResult.OK;
    }

    public PartyResult chat(Player sender, String text) {
        Party party = byPlayer.get(sender.getUniqueId());
        if (party == null) {
            return PartyResult.NOT_IN_PARTY;
        }
        Placeholders ph = Placeholders.create().add("party", party.name()).add("player", sender.getName())
                .add("message", text);
        for (Party.Member m : party.members()) {
            Player p = plugin.getServer().getPlayer(m.id());
            if (p != null) {
                messages.send(p, "chat.format", ph);
            }
        }
        for (Player spy : plugin.getServer().getOnlinePlayers()) {
            if (!party.has(spy.getUniqueId()) && spyEnabled.contains(spy.getUniqueId())
                    && nexus.permissions().has(spy, "nexusparty.admin.spy")) {
                messages.send(spy, "chat.spy-format", ph);
            }
        }
        return PartyResult.OK;
    }

    private final Set<UUID> spyEnabled = ConcurrentHashMap.newKeySet();

    public boolean toggleSpy(UUID staff) {
        if (!spyEnabled.remove(staff)) {
            spyEnabled.add(staff);
            return true;
        }
        return false;
    }

    /** Teleports {@code player} to another member of the same party. */
    public CompletableFuture<TeleportResult> teleportToMember(Player player, UUID memberId) {
        if (!settings.teleportEnabled()) {
            messages.send(player, "error.disabled");
            return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
        }
        if (!sameParty(player.getUniqueId(), memberId) || player.getUniqueId().equals(memberId)) {
            messages.send(player, "error.not-member");
            return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
        }
        Player target = plugin.getServer().getPlayer(memberId);
        if (target == null) {
            messages.send(player, "error.target-offline");
            return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
        }
        long remaining = nexus.cooldowns().remaining(player.getUniqueId(), TP_COOLDOWN);
        if (remaining > 0 && !nexus.permissions().has(player, "nexusparty.bypass.cooldown")) {
            nexus.coreMessages().send(player, "general.on-cooldown", Placeholders.of("time", nexus.time().formatMillis(remaining)));
            return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
        }
        Location destination = target.getLocation();
        TeleportRequest defaults = nexus.teleports().defaults();
        int delay = nexus.permissions().has(player, "nexusparty.bypass.delay") ? 0
                : settings.teleportDelay() >= 0 ? settings.teleportDelay() : defaults.delaySeconds();
        TeleportRequest request = new TeleportRequest(delay, defaults.cancelOnMove(), defaults.cancelOnDamage(),
                defaults.checkSafe(), defaults.bypassPermission(), "party");
        return nexus.teleports().teleport(player, destination, request).thenApply(result -> {
            if (result == TeleportResult.SUCCESS) {
                messages.send(player, "party.teleported", Placeholders.of("player", target.getName()));
                if (settings.teleportCooldown() > 0) {
                    nexus.cooldowns().set(player.getUniqueId(), TP_COOLDOWN, settings.teleportCooldown() * 1000L);
                }
            }
            return result;
        });
    }

    // ------------------------------------------------------------------ internals

    private void removeMember(Party party, UUID id, String broadcastKey) {
        Party.Member member = party.remove(id);
        byPlayer.remove(id);
        chatMode.remove(id);
        if (member == null) {
            return;
        }
        plugin.getServer().getPluginManager().callEvent(new PartyMemberLeftEvent(party, id));
        broadcast(party, broadcastKey, Placeholders.of("player", member.name(), "party", party.name()));
        if (party.size() == 0 || (party.size() == 1 && settings.autoDisbandWhenAlone())) {
            disband(party, "party.disbanded-empty");
            return;
        }
        if (party.isLeader(id)) {
            Party.Member next = firstOnline(party);
            if (next == null) {
                next = party.members().get(0);
            }
            party.leader(next.id());
            broadcast(party, "party.new-leader", Placeholders.of("player", next.name(), "party", party.name()));
        }
    }

    private Party.Member firstOnline(Party party) {
        for (Party.Member m : party.members()) {
            if (m.offlineSince() == 0 && plugin.getServer().getPlayer(m.id()) != null) {
                return m;
            }
        }
        return null;
    }

    private void disband(Party party, String key) {
        List<Party.Member> members = party.members();
        broadcast(party, key, Placeholders.of("party", party.name()));
        for (Party.Member m : members) {
            byPlayer.remove(m.id());
            chatMode.remove(m.id());
        }
        byId.remove(party.id());
        invites.values().forEach(list -> list.removeIf(i -> i.partyId().equals(party.id())));
        plugin.getServer().getPluginManager().callEvent(new PartyDisbandedEvent(party));
    }

    private void broadcast(Party party, String key, Placeholders ph) {
        for (Party.Member m : party.members()) {
            Player p = plugin.getServer().getPlayer(m.id());
            if (p != null) {
                messages.send(p, key, ph);
            }
        }
    }

    private void pruneInvites(UUID player) {
        List<Invite> list = invites.get(player);
        if (list == null) {
            return;
        }
        long now = System.currentTimeMillis();
        list.removeIf(i -> i.expiresAt() < now || !byId.containsKey(i.partyId()));
        if (list.isEmpty()) {
            invites.remove(player);
        }
    }

    /** Periodic upkeep (every few seconds): expire invites, drop members that stayed offline too long. */
    public void tick() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<UUID, List<Invite>>> it = invites.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, List<Invite>> entry = it.next();
            entry.getValue().removeIf(i -> i.expiresAt() < now || !byId.containsKey(i.partyId()));
            if (entry.getValue().isEmpty()) {
                it.remove();
            }
        }
        long timeout = settings.offlineTimeoutSeconds() * 1000L;
        for (Party party : new ArrayList<>(byId.values())) {
            for (Party.Member m : party.members()) {
                if (m.offlineSince() > 0 && now - m.offlineSince() >= timeout && byId.containsKey(party.id())) {
                    removeMember(party, m.id(), "party.timed-out");
                }
            }
        }
    }

    public void shutdown() {
        for (Party party : new ArrayList<>(byId.values())) {
            disband(party, "party.disbanded-shutdown");
        }
    }

    // ------------------------------------------------------------------ events

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Party party = byPlayer.get(player.getUniqueId());
        if (party != null) {
            Party.Member m = party.member(player.getUniqueId());
            m.offlineSince(0);
            m.name(player.getName());
            broadcast(party, "party.member-online", Placeholders.of("player", player.getName()));
        }
        nexus.players().getData(player.getUniqueId(), NS, "invites-off").thenAccept(value -> {
            if (value.isPresent() && value.get().equals("true")) {
                invitesOff.add(player.getUniqueId());
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        invitesOff.remove(id);
        chatMode.remove(id);
        spyEnabled.remove(id);
        invites.remove(id);
        Party party = byPlayer.get(id);
        if (party == null) {
            return;
        }
        party.member(id).offlineSince(System.currentTimeMillis());
        broadcast(party, "party.member-offline", Placeholders.of("player", event.getPlayer().getName()));
        if (party.isLeader(id) && settings.passLeaderWhenOffline()) {
            for (Party.Member m : party.members()) {
                if (!m.id().equals(id) && m.offlineSince() == 0 && plugin.getServer().getPlayer(m.id()) != null) {
                    party.leader(m.id());
                    broadcast(party, "party.new-leader", Placeholders.of("player", m.name(), "party", party.name()));
                    break;
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!settings.chatEnabled()) {
            return;
        }
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        if (!chatMode.contains(player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        plugin.getServer().getScheduler().runTask(plugin, () -> chat(player, text));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        Player victim = event.getEntity() instanceof Player p ? p : null;
        if (victim == null) {
            return;
        }
        Entity damager = event.getDamager();
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
            damager = shooter;
        }
        if (!(damager instanceof Player attacker) || attacker.equals(victim)) {
            return;
        }
        Party party = byPlayer.get(victim.getUniqueId());
        if (party != null && party == byPlayer.get(attacker.getUniqueId()) && !party.friendlyFire()) {
            event.setCancelled(true);
            messages.send(attacker, "party.no-friendly-fire", Placeholders.of("player", victim.getName()));
        }
    }

    public List<Player> onlineMembers(Party party) {
        List<Player> out = new ArrayList<>();
        for (Party.Member m : party.members()) {
            Player p = plugin.getServer().getPlayer(m.id());
            if (p != null) {
                out.add(p);
            }
        }
        return out;
    }
}
