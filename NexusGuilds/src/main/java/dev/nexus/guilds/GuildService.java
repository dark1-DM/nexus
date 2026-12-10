package dev.nexus.guilds;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.teleport.TeleportRequest;
import dev.nexus.core.teleport.TeleportResult;
import dev.nexus.core.util.StoredLocation;
import dev.nexus.guilds.event.GuildCreatedEvent;
import dev.nexus.guilds.event.GuildDisbandedEvent;
import dev.nexus.guilds.event.GuildMemberJoinedEvent;
import dev.nexus.guilds.event.GuildMemberLeftEvent;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * All guild logic. Guilds are cached in memory (loaded at start-up) and written through to the database; this class
 * runs on the main thread. The bank always goes through the database first, so two servers sharing one database
 * can't spend the same money twice, but the in-memory copy of other guilds is only refreshed on restart.
 */
public final class GuildService implements Listener {

    /** A pending invitation. */
    public record Invite(UUID guildId, String guildName, UUID from, String fromName, long expiresAt) {
    }

    /** Sort order of the guild ranking. */
    public enum TopOrder { MEMBERS, BANK, LEVEL }

    private static final String TP_COOLDOWN = "guild-home";

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final GuildRepository repo;
    private volatile MessageBundle messages;
    private volatile GuildSettings settings;

    private final Map<UUID, Guild> byId = new HashMap<>();
    private final Map<String, Guild> byKey = new HashMap<>();
    private final Map<UUID, Guild> byPlayer = new HashMap<>();
    private final Map<UUID, List<Invite>> invites = new HashMap<>();
    private final Set<UUID> chatMode = ConcurrentHashMap.newKeySet();
    private final Set<UUID> spies = ConcurrentHashMap.newKeySet();
    private final Set<UUID> upgrading = ConcurrentHashMap.newKeySet();

    public GuildService(Plugin plugin, NexusAPI nexus, GuildRepository repo, GuildSettings settings, MessageBundle messages) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repo = repo;
        this.settings = settings;
        this.messages = messages;
    }

    public void update(GuildSettings settings, MessageBundle messages) {
        this.settings = settings;
        this.messages = messages;
    }

    public GuildSettings settings() {
        return settings;
    }

    public GuildRepository repository() {
        return repo;
    }

    /** Replaces the cached guilds with fresh data (after another server changed something). Main thread. */
    public void refreshFrom(List<Guild> fresh) {
        byId.clear();
        byKey.clear();
        byPlayer.clear();
        for (Guild g : fresh) {
            index(g);
        }
    }

    private volatile java.util.function.BiConsumer<Guild, String> chatRelay;

    /** Receives every guild chat line sent on this server, to pass it to other servers. */
    public void chatRelay(java.util.function.BiConsumer<Guild, String> relay) {
        this.chatRelay = relay;
    }

    /** Shows a chat line that came from another server to the members online here. */
    public void deliverRemoteChat(UUID guildId, String player, String rank, String text) {
        Guild guild = byId.get(guildId);
        if (guild == null) {
            return;
        }
        Placeholders ph = Placeholders.create().add("guild", guild.name()).add("tag", guild.tag())
                .add("player", player).add("rank", rank).add("message", text);
        for (Guild.Member m : guild.members()) {
            Player p = plugin.getServer().getPlayer(m.id());
            if (p != null) {
                messages.send(p, "chat.format", ph);
            }
        }
    }

    /** Loads all guilds from the database (blocking). */
    public void load() throws java.sql.SQLException {
        for (Guild g : repo.loadAll()) {
            index(g);
        }
    }

    private void index(Guild g) {
        byId.put(g.id(), g);
        byKey.put(g.key(), g);
        for (Guild.Member m : g.members()) {
            byPlayer.put(m.id(), g);
        }
    }

    // ------------------------------------------------------------------ queries

    public Optional<Guild> guildOf(UUID player) {
        return Optional.ofNullable(byPlayer.get(player));
    }

    public Optional<Guild> byName(String name) {
        return Optional.ofNullable(byKey.get(Guild.key(name)));
    }

    public Collection<Guild> guilds() {
        return List.copyOf(byId.values());
    }

    public boolean sameGuild(UUID a, UUID b) {
        Guild g = byPlayer.get(a);
        return g != null && g == byPlayer.get(b);
    }

    public boolean can(Guild guild, UUID player, GuildAction action) {
        Guild.Member m = guild.member(player);
        return m != null && (m.rank() == GuildRank.LEADER || m.rank().atLeast(settings.minimum(action)));
    }

    public int maxMembers(Guild guild) {
        return settings.level(guild.level()).maxMembers();
    }

    public List<Guild> top(TopOrder order) {
        Comparator<Guild> cmp = switch (order) {
            case MEMBERS -> Comparator.comparingInt((Guild g) -> g.size());
            case BANK -> Comparator.comparingDouble((Guild g) -> g.bank());
            case LEVEL -> Comparator.comparingInt((Guild g) -> g.level()).thenComparingInt(g -> g.size());
        };
        List<Guild> list = new ArrayList<>(byId.values());
        list.sort(cmp.reversed().thenComparing((Guild g) -> g.name()));
        return list.size() > settings.topSize() ? new ArrayList<>(list.subList(0, settings.topSize())) : list;
    }

    public List<Invite> invitesOf(UUID player) {
        prune(player);
        return List.copyOf(invites.getOrDefault(player, List.of()));
    }

    public boolean chatModeOn(UUID player) {
        return chatMode.contains(player);
    }

    public String formatMoney(double amount) {
        return nexus.economy().isAvailable() ? nexus.economy().format(amount) : String.format(Locale.ROOT, "%,.2f", amount);
    }

    // ------------------------------------------------------------------ guild lifecycle

    public CompletableFuture<GuildResult> create(Player player, String name, String tag) {
        if (byPlayer.containsKey(player.getUniqueId())) {
            return done(GuildResult.ALREADY_IN_GUILD);
        }
        if (!settings.namePattern().matcher(name).matches() || name.length() < settings.minNameLength()
                || settings.blockedNames().contains(name.toLowerCase(Locale.ROOT))) {
            return done(GuildResult.INVALID_NAME);
        }
        if (!settings.tagPattern().matcher(tag).matches()) {
            return done(GuildResult.INVALID_TAG);
        }
        if (byKey.containsKey(Guild.key(name))) {
            return done(GuildResult.NAME_TAKEN);
        }
        double cost = settings.createCost();
        GuildResult charged = charge(player, cost);
        if (charged != GuildResult.OK) {
            return done(charged);
        }
        Guild guild = new Guild(UUID.randomUUID(), name, tag, "", "", 1, 0, false, settings.defaultFriendlyFire(), null,
                System.currentTimeMillis());
        Guild.Member leader = new Guild.Member(player.getUniqueId(), player.getName(), GuildRank.LEADER, System.currentTimeMillis(), 0);
        guild.put(leader);
        index(guild);
        invites.remove(player.getUniqueId());
        return onMain(repo.insert(guild, leader)).handle((v, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "Could not save guild " + name + "; undoing it.", error);
                unindex(guild);
                refund(player, cost, true);
                return GuildResult.FAILED;
            }
            plugin.getServer().getPluginManager().callEvent(new GuildCreatedEvent(guild));
            messages.send(player, "guild.created", Placeholders.of("guild", guild.name(), "tag", guild.tag()));
            log(guild, player.getName(), "created the guild");
            return GuildResult.OK;
        });
    }

    private void unindex(Guild g) {
        byId.remove(g.id());
        byKey.remove(g.key());
        for (Guild.Member m : g.members()) {
            byPlayer.remove(m.id());
        }
    }

    public GuildResult invite(Player sender, Player target) {
        Guild guild = byPlayer.get(sender.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (!can(guild, sender.getUniqueId(), GuildAction.INVITE)) {
            return GuildResult.NO_PERMISSION;
        }
        if (sender.getUniqueId().equals(target.getUniqueId())) {
            return GuildResult.SELF;
        }
        if (byPlayer.containsKey(target.getUniqueId())) {
            return GuildResult.TARGET_IN_GUILD;
        }
        if (guild.size() >= maxMembers(guild)) {
            return GuildResult.GUILD_FULL;
        }
        prune(target.getUniqueId());
        List<Invite> list = invites.computeIfAbsent(target.getUniqueId(), k -> new ArrayList<>());
        if (list.stream().anyMatch(i -> i.guildId().equals(guild.id()))) {
            return GuildResult.ALREADY_INVITED;
        }
        list.add(new Invite(guild.id(), guild.name(), sender.getUniqueId(), sender.getName(),
                System.currentTimeMillis() + settings.inviteExpireSeconds() * 1000L));
        Placeholders ph = Placeholders.create().add("player", sender.getName()).add("target", target.getName())
                .add("guild", guild.name()).add("seconds", settings.inviteExpireSeconds());
        messages.send(sender, "guild.invite-sent", ph);
        messages.send(target, "guild.invite-received", ph);
        nexus.sounds().play(target, "notification");
        return GuildResult.OK;
    }

    public GuildResult accept(Player player, String guildName) {
        if (byPlayer.containsKey(player.getUniqueId())) {
            return GuildResult.ALREADY_IN_GUILD;
        }
        prune(player.getUniqueId());
        List<Invite> list = invites.getOrDefault(player.getUniqueId(), List.of());
        Invite chosen = null;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (guildName == null || list.get(i).guildName().equalsIgnoreCase(guildName)) {
                chosen = list.get(i);
                break;
            }
        }
        if (chosen == null) {
            return GuildResult.NO_INVITE;
        }
        Guild guild = byId.get(chosen.guildId());
        return guild == null ? GuildResult.NO_INVITE : join(player, guild);
    }

    public GuildResult deny(Player player, String guildName) {
        prune(player.getUniqueId());
        List<Invite> list = invites.get(player.getUniqueId());
        if (list == null || list.isEmpty()) {
            return GuildResult.NO_INVITE;
        }
        for (int i = list.size() - 1; i >= 0; i--) {
            Invite invite = list.get(i);
            if (guildName == null || invite.guildName().equalsIgnoreCase(guildName)) {
                list.remove(i);
                messages.send(player, "guild.invite-denied-self", Placeholders.of("guild", invite.guildName()));
                Player from = plugin.getServer().getPlayer(invite.from());
                if (from != null) {
                    messages.send(from, "guild.invite-denied", Placeholders.of("player", player.getName()));
                }
                return GuildResult.OK;
            }
        }
        return GuildResult.NO_INVITE;
    }

    public GuildResult joinOpen(Player player, String guildName) {
        Guild guild = byKey.get(Guild.key(guildName));
        if (guild == null) {
            return GuildResult.NOT_FOUND;
        }
        if (!guild.open() && !nexus.permissions().has(player, "nexusguilds.bypass.closed")) {
            return GuildResult.NOT_OPEN;
        }
        return join(player, guild);
    }

    private GuildResult join(Player player, Guild guild) {
        if (byPlayer.containsKey(player.getUniqueId())) {
            return GuildResult.ALREADY_IN_GUILD;
        }
        if (guild.size() >= maxMembers(guild)) {
            return GuildResult.GUILD_FULL;
        }
        Guild.Member m = new Guild.Member(player.getUniqueId(), player.getName(), GuildRank.MEMBER, System.currentTimeMillis(), 0);
        guild.put(m);
        byPlayer.put(player.getUniqueId(), guild);
        invites.remove(player.getUniqueId());
        async(repo.addMember(guild.id(), m), "save member");
        plugin.getServer().getPluginManager().callEvent(new GuildMemberJoinedEvent(guild, player.getUniqueId()));
        broadcast(guild, "guild.joined", Placeholders.of("player", player.getName(), "guild", guild.name()));
        showMotd(player, guild);
        return GuildResult.OK;
    }

    public GuildResult leave(Player player) {
        Guild guild = byPlayer.get(player.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (guild.member(player.getUniqueId()).rank() == GuildRank.LEADER) {
            return GuildResult.LEADER_CANNOT_LEAVE;
        }
        removeMember(guild, player.getUniqueId());
        broadcast(guild, "guild.left", Placeholders.of("player", player.getName(), "guild", guild.name()));
        messages.send(player, "guild.left-self", Placeholders.of("guild", guild.name()));
        return GuildResult.OK;
    }

    public GuildResult kick(Player actor, UUID target) {
        Guild guild = byPlayer.get(actor.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (!can(guild, actor.getUniqueId(), GuildAction.KICK)) {
            return GuildResult.NO_PERMISSION;
        }
        if (target.equals(actor.getUniqueId())) {
            return GuildResult.SELF;
        }
        Guild.Member victim = guild.member(target);
        if (victim == null) {
            return GuildResult.NOT_MEMBER;
        }
        GuildRank mine = guild.member(actor.getUniqueId()).rank();
        if (victim.rank().atLeast(mine)) {
            return GuildResult.TARGET_TOO_HIGH;
        }
        removeMember(guild, target);
        broadcast(guild, "guild.kicked", Placeholders.of("player", victim.name(), "actor", actor.getName(), "guild", guild.name()));
        Player online = plugin.getServer().getPlayer(target);
        if (online != null) {
            messages.send(online, "guild.kicked-self", Placeholders.of("guild", guild.name(), "actor", actor.getName()));
        }
        log(guild, actor.getName(), "removed " + victim.name());
        return GuildResult.OK;
    }

    private void removeMember(Guild guild, UUID id) {
        guild.remove(id);
        byPlayer.remove(id);
        chatMode.remove(id);
        async(repo.removeMember(id), "remove member");
        plugin.getServer().getPluginManager().callEvent(new GuildMemberLeftEvent(guild, id));
    }

    /** Promote (member to officer) or demote (officer to member). */
    public GuildResult setRank(Player actor, UUID target, GuildRank rank) {
        Guild guild = byPlayer.get(actor.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (!can(guild, actor.getUniqueId(), GuildAction.PROMOTE)) {
            return GuildResult.NO_PERMISSION;
        }
        Guild.Member m = guild.member(target);
        if (m == null) {
            return GuildResult.NOT_MEMBER;
        }
        if (target.equals(actor.getUniqueId()) || m.rank() == GuildRank.LEADER || rank == GuildRank.LEADER) {
            return GuildResult.SELF;
        }
        if (m.rank() == rank) {
            return GuildResult.ALREADY_RANK;
        }
        m.rank(rank);
        async(repo.setRank(target, rank), "save rank");
        broadcast(guild, rank == GuildRank.OFFICER ? "guild.promoted" : "guild.demoted",
                Placeholders.of("player", m.name(), "rank", rank.id(), "actor", actor.getName()));
        log(guild, actor.getName(), (rank == GuildRank.OFFICER ? "promoted " : "demoted ") + m.name());
        return GuildResult.OK;
    }

    public GuildResult transfer(Player actor, UUID target) {
        Guild guild = byPlayer.get(actor.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (guild.member(actor.getUniqueId()).rank() != GuildRank.LEADER) {
            return GuildResult.NO_PERMISSION;
        }
        Guild.Member m = guild.member(target);
        if (m == null) {
            return GuildResult.NOT_MEMBER;
        }
        if (target.equals(actor.getUniqueId())) {
            return GuildResult.SELF;
        }
        guild.member(actor.getUniqueId()).rank(GuildRank.OFFICER);
        m.rank(GuildRank.LEADER);
        async(repo.setRank(actor.getUniqueId(), GuildRank.OFFICER), "save rank");
        async(repo.setRank(target, GuildRank.LEADER), "save rank");
        broadcast(guild, "guild.transferred", Placeholders.of("player", m.name(), "actor", actor.getName(), "guild", guild.name()));
        log(guild, actor.getName(), "handed the guild to " + m.name());
        return GuildResult.OK;
    }

    public GuildResult disband(Player actor) {
        Guild guild = byPlayer.get(actor.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (guild.member(actor.getUniqueId()).rank() != GuildRank.LEADER) {
            return GuildResult.NO_PERMISSION;
        }
        disband(guild, "guild.disbanded", actor);
        return GuildResult.OK;
    }

    /** Staff disband of any guild (the bank is refunded to the leader as for a normal disband). */
    public void forceDisband(Guild guild) {
        disband(guild, "guild.disbanded-staff", null);
    }

    private void disband(Guild guild, String key, Player actor) {
        double bank = guild.bank();
        UUID leader = guild.leader() == null ? null : guild.leader().id();
        broadcast(guild, key, Placeholders.of("guild", guild.name()));
        List<Guild.Member> members = guild.members();
        unindex(guild);
        members.forEach(m -> chatMode.remove(m.id()));
        invites.values().forEach(l -> l.removeIf(i -> i.guildId().equals(guild.id())));
        async(repo.deleteGuild(guild.id()), "delete guild");
        if (bank > 0 && leader != null && settings.bankEnabled() && nexus.economy().isAvailable()) {
            OfflinePlayer owner = plugin.getServer().getOfflinePlayer(leader);
            nexus.economy().deposit(owner, bank);
            Player online = plugin.getServer().getPlayer(leader);
            if (online != null) {
                messages.send(online, "guild.bank-refunded", Placeholders.of("amount", formatMoney(bank)));
            }
        }
        plugin.getServer().getPluginManager().callEvent(new GuildDisbandedEvent(guild));
    }

    // ------------------------------------------------------------------ text, flags, home

    public GuildResult rename(Player actor, String name) {
        Guild guild = byPlayer.get(actor.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (!can(guild, actor.getUniqueId(), GuildAction.RENAME)) {
            return GuildResult.NO_PERMISSION;
        }
        if (!settings.namePattern().matcher(name).matches() || name.length() < settings.minNameLength()
                || settings.blockedNames().contains(name.toLowerCase(Locale.ROOT))) {
            return GuildResult.INVALID_NAME;
        }
        Guild other = byKey.get(Guild.key(name));
        if (other != null && other != guild) {
            return GuildResult.NAME_TAKEN;
        }
        GuildResult charged = charge(actor, settings.renameCost());
        if (charged != GuildResult.OK) {
            return charged;
        }
        byKey.remove(guild.key());
        guild.name(name);
        byKey.put(guild.key(), guild);
        async(repo.updateText(guild.id(), "name", name), "rename guild");
        broadcast(guild, "guild.renamed", Placeholders.of("guild", name, "actor", actor.getName()));
        return GuildResult.OK;
    }

    public GuildResult setTag(Player actor, String tag) {
        Guild guild = byPlayer.get(actor.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (!can(guild, actor.getUniqueId(), GuildAction.RENAME)) {
            return GuildResult.NO_PERMISSION;
        }
        if (!settings.tagPattern().matcher(tag).matches()) {
            return GuildResult.INVALID_TAG;
        }
        GuildResult charged = charge(actor, settings.setTagCost());
        if (charged != GuildResult.OK) {
            return charged;
        }
        guild.tag(tag);
        async(repo.updateText(guild.id(), "tag", tag), "save tag");
        broadcast(guild, "guild.tag-changed", Placeholders.of("tag", tag, "actor", actor.getName()));
        return GuildResult.OK;
    }

    public GuildResult setDescription(Player actor, String text) {
        return setText(actor, text, GuildAction.DESCRIPTION, "description", settings.maxDescriptionLength(), "guild.description-changed");
    }

    public GuildResult setMotd(Player actor, String text) {
        return setText(actor, text, GuildAction.MOTD, "motd", settings.maxMotdLength(), "guild.motd-changed");
    }

    private GuildResult setText(Player actor, String text, GuildAction action, String column, int max, String message) {
        Guild guild = byPlayer.get(actor.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (!can(guild, actor.getUniqueId(), action)) {
            return GuildResult.NO_PERMISSION;
        }
        String value = text == null ? "" : text.strip();
        if (value.length() > max) {
            return GuildResult.TEXT_TOO_LONG;
        }
        if (column.equals("motd")) {
            guild.motd(value);
        } else {
            guild.description(value);
        }
        async(repo.updateText(guild.id(), column, value), "save " + column);
        broadcast(guild, message, Placeholders.of("actor", actor.getName(), "text", value));
        return GuildResult.OK;
    }

    public GuildResult setOpen(Player actor, boolean open) {
        Guild guild = byPlayer.get(actor.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (!can(guild, actor.getUniqueId(), GuildAction.SETTINGS)) {
            return GuildResult.NO_PERMISSION;
        }
        if (open && !settings.allowOpenGuilds()) {
            return GuildResult.DISABLED;
        }
        guild.open(open);
        async(repo.setFlags(guild.id(), guild.open(), guild.friendlyFire()), "save flags");
        broadcast(guild, open ? "guild.now-open" : "guild.now-closed", Placeholders.of("actor", actor.getName()));
        return GuildResult.OK;
    }

    public GuildResult setFriendlyFire(Player actor, boolean on) {
        Guild guild = byPlayer.get(actor.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (!can(guild, actor.getUniqueId(), GuildAction.SETTINGS)) {
            return GuildResult.NO_PERMISSION;
        }
        if (!settings.friendlyFireToggle()) {
            return GuildResult.DISABLED;
        }
        guild.friendlyFire(on);
        async(repo.setFlags(guild.id(), guild.open(), guild.friendlyFire()), "save flags");
        broadcast(guild, on ? "guild.ff-on" : "guild.ff-off", Placeholders.of("actor", actor.getName()));
        return GuildResult.OK;
    }

    public GuildResult setHome(Player actor) {
        Guild guild = byPlayer.get(actor.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (!can(guild, actor.getUniqueId(), GuildAction.SET_HOME)) {
            return GuildResult.NO_PERMISSION;
        }
        Location l = actor.getLocation();
        StoredLocation stored = new StoredLocation(l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
        guild.home(stored);
        async(repo.setHome(guild.id(), stored), "save home");
        broadcast(guild, "guild.home-set", Placeholders.of("actor", actor.getName()));
        return GuildResult.OK;
    }

    public CompletableFuture<GuildResult> teleportHome(Player player) {
        Guild guild = byPlayer.get(player.getUniqueId());
        if (guild == null) {
            return done(GuildResult.NOT_IN_GUILD);
        }
        if (!can(guild, player.getUniqueId(), GuildAction.HOME)) {
            return done(GuildResult.NO_PERMISSION);
        }
        if (guild.home() == null) {
            return done(GuildResult.NO_HOME);
        }
        Location target = guild.home().toLocation();
        if (target == null) {
            return done(GuildResult.HOME_WORLD_MISSING);
        }
        long remaining = nexus.cooldowns().remaining(player.getUniqueId(), TP_COOLDOWN);
        if (remaining > 0 && !nexus.permissions().has(player, "nexusguilds.bypass.cooldown")) {
            nexus.coreMessages().send(player, "general.on-cooldown", Placeholders.of("time", nexus.time().formatMillis(remaining)));
            return done(GuildResult.FAILED);
        }
        TeleportRequest defaults = nexus.teleports().defaults();
        int delay = nexus.permissions().has(player, "nexusguilds.bypass.delay") ? 0
                : settings.teleportDelay() >= 0 ? settings.teleportDelay() : defaults.delaySeconds();
        TeleportRequest request = new TeleportRequest(delay, defaults.cancelOnMove(), defaults.cancelOnDamage(),
                defaults.checkSafe(), defaults.bypassPermission(), "guild-home");
        return nexus.teleports().teleport(player, target, request).thenApply(result -> {
            if (result == TeleportResult.SUCCESS) {
                messages.send(player, "guild.teleported", Placeholders.of("guild", guild.name()));
                if (settings.teleportCooldown() > 0) {
                    nexus.cooldowns().set(player.getUniqueId(), TP_COOLDOWN, settings.teleportCooldown() * 1000L);
                }
                return GuildResult.OK;
            }
            return GuildResult.FAILED;
        });
    }

    // ------------------------------------------------------------------ bank and levels

    public CompletableFuture<GuildResult> deposit(Player player, double amount) {
        Guild guild = byPlayer.get(player.getUniqueId());
        if (guild == null) {
            return done(GuildResult.NOT_IN_GUILD);
        }
        if (!settings.bankEnabled()) {
            return done(GuildResult.BANK_DISABLED);
        }
        if (!can(guild, player.getUniqueId(), GuildAction.BANK_DEPOSIT)) {
            return done(GuildResult.NO_PERMISSION);
        }
        if (!(amount > 0) || Double.isNaN(amount) || Double.isInfinite(amount)) {
            return done(GuildResult.INVALID_AMOUNT);
        }
        amount = Math.floor(amount * 100) / 100.0;
        if (amount <= 0) {
            return done(GuildResult.INVALID_AMOUNT);
        }
        if (settings.maxBankBalance() > 0 && guild.bank() + amount > settings.maxBankBalance()) {
            return done(GuildResult.BANK_FULL);
        }
        GuildResult charged = charge(player, amount, false);
        if (charged != GuildResult.OK) {
            return done(charged);
        }
        final double paid = amount;
        return onMain(repo.bankDelta(guild.id(), paid, settings.maxBankBalance())).handle((rows, error) -> {
            if (error != null || rows == null || rows == 0) {
                refund(player, paid, false);
                return error != null ? GuildResult.FAILED : GuildResult.BANK_FULL;
            }
            guild.bank(guild.bank() + paid);
            Guild.Member m = guild.member(player.getUniqueId());
            if (m != null) {
                m.addContribution(paid);
            }
            async(repo.addContribution(player.getUniqueId(), paid), "save contribution");
            messages.send(player, "bank.deposited", Placeholders.of("amount", formatMoney(paid), "balance", formatMoney(guild.bank())));
            log(guild, player.getName(), "deposited " + formatMoney(paid));
            return GuildResult.OK;
        });
    }

    public CompletableFuture<GuildResult> withdraw(Player player, double amount) {
        Guild guild = byPlayer.get(player.getUniqueId());
        if (guild == null) {
            return done(GuildResult.NOT_IN_GUILD);
        }
        if (!settings.bankEnabled()) {
            return done(GuildResult.BANK_DISABLED);
        }
        if (!can(guild, player.getUniqueId(), GuildAction.BANK_WITHDRAW)) {
            return done(GuildResult.NO_PERMISSION);
        }
        if (!(amount > 0) || Double.isNaN(amount) || Double.isInfinite(amount)) {
            return done(GuildResult.INVALID_AMOUNT);
        }
        amount = Math.floor(amount * 100) / 100.0;
        if (amount <= 0) {
            return done(GuildResult.INVALID_AMOUNT);
        }
        if (!nexus.economy().isAvailable()) {
            return done(GuildResult.NO_ECONOMY);
        }
        final double take = amount;
        return onMain(repo.bankDelta(guild.id(), -take, 0)).handle((rows, error) -> {
            if (error != null) {
                return GuildResult.FAILED;
            }
            if (rows == null || rows == 0) {
                return GuildResult.BANK_EMPTY;
            }
            guild.bank(Math.max(0, guild.bank() - take));
            EconomyResult paid = nexus.economy().deposit(player, take);
            if (!paid.success()) {
                async(repo.bankDelta(guild.id(), take, 0), "undo withdraw");
                guild.bank(guild.bank() + take);
                return GuildResult.FAILED;
            }
            messages.send(player, "bank.withdrawn", Placeholders.of("amount", formatMoney(take), "balance", formatMoney(guild.bank())));
            log(guild, player.getName(), "withdrew " + formatMoney(take));
            return GuildResult.OK;
        });
    }

    public CompletableFuture<GuildResult> upgrade(Player player) {
        Guild guild = byPlayer.get(player.getUniqueId());
        if (guild == null) {
            return done(GuildResult.NOT_IN_GUILD);
        }
        if (!can(guild, player.getUniqueId(), GuildAction.UPGRADE)) {
            return done(GuildResult.NO_PERMISSION);
        }
        GuildSettings.Level next = settings.nextLevel(guild.level());
        if (next == null) {
            return done(GuildResult.MAX_LEVEL);
        }
        if (!upgrading.add(guild.id())) {
            return done(GuildResult.FAILED); // an upgrade of this guild is still being paid
        }
        int expected = guild.level();
        CompletableFuture<Boolean> paid;
        if (next.cost() <= 0) {
            paid = CompletableFuture.completedFuture(true);
        } else if (settings.bankEnabled()) {
            paid = repo.bankDelta(guild.id(), -next.cost(), 0).thenApply(rows -> rows != null && rows > 0);
        } else {
            paid = CompletableFuture.completedFuture(charge(player, next.cost()) == GuildResult.OK);
        }
        return onMain(paid).handle((ok, error) -> {
            upgrading.remove(guild.id());
            if (error != null || ok == null) {
                return GuildResult.FAILED;
            }
            if (!ok) {
                return settings.bankEnabled() ? GuildResult.BANK_EMPTY : GuildResult.CANNOT_AFFORD;
            }
            if (settings.bankEnabled() && next.cost() > 0) {
                guild.bank(Math.max(0, guild.bank() - next.cost()));
            }
            if (guild.level() != expected) {
                return GuildResult.FAILED;
            }
            guild.level(next.level());
            async(repo.setLevel(guild.id(), next.level()), "save level");
            broadcast(guild, "guild.upgraded", Placeholders.of("level", next.level(), "max", next.maxMembers(), "actor", player.getName()));
            log(guild, player.getName(), "upgraded the guild to level " + next.level());
            return GuildResult.OK;
        });
    }

    // ------------------------------------------------------------------ chat

    public GuildResult toggleChat(Player player) {
        if (!byPlayer.containsKey(player.getUniqueId())) {
            return GuildResult.NOT_IN_GUILD;
        }
        if (!chatMode.remove(player.getUniqueId())) {
            chatMode.add(player.getUniqueId());
            messages.send(player, "chat.mode-on");
        } else {
            messages.send(player, "chat.mode-off");
        }
        return GuildResult.OK;
    }

    public GuildResult chat(Player sender, String text) {
        Guild guild = byPlayer.get(sender.getUniqueId());
        if (guild == null) {
            return GuildResult.NOT_IN_GUILD;
        }
        Guild.Member me = guild.member(sender.getUniqueId());
        Placeholders ph = Placeholders.create().add("guild", guild.name()).add("tag", guild.tag())
                .add("player", sender.getName()).add("rank", me.rank().id()).add("message", text);
        for (Guild.Member m : guild.members()) {
            Player p = plugin.getServer().getPlayer(m.id());
            if (p != null) {
                messages.send(p, "chat.format", ph);
            }
        }
        var relay = chatRelay;
        if (relay != null) {
            relay.accept(guild, sender.getName() + "\u0001" + me.rank().id() + "\u0001" + text);
        }
        for (UUID spyId : spies) {
            Player spy = plugin.getServer().getPlayer(spyId);
            if (spy != null && !guild.has(spyId) && nexus.permissions().has(spy, "nexusguilds.admin.spy")) {
                messages.send(spy, "chat.spy-format", ph);
            }
        }
        return GuildResult.OK;
    }

    public boolean toggleSpy(UUID staff) {
        if (!spies.remove(staff)) {
            spies.add(staff);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ helpers

    /** A future that completes on the main thread (at once when already there), so cached data is only touched there. */
    private <T> CompletableFuture<T> onMain(CompletableFuture<T> source) {
        CompletableFuture<T> out = new CompletableFuture<>();
        source.whenComplete((value, error) -> {
            Runnable finish = () -> {
                if (error != null) {
                    out.completeExceptionally(error);
                } else {
                    out.complete(value);
                }
            };
            if (plugin.getServer().isPrimaryThread()) {
                finish.run();
            } else if (plugin.isEnabled()) {
                plugin.getServer().getScheduler().runTask(plugin, finish);
            } else {
                finish.run();
            }
        });
        return out;
    }

    private static CompletableFuture<GuildResult> done(GuildResult r) {
        return CompletableFuture.completedFuture(r);
    }

    private void async(CompletableFuture<?> future, String what) {
        future.exceptionally(error -> {
            plugin.getLogger().log(Level.WARNING, "Guild database error (" + what + ")", error);
            return null;
        });
    }

    /** Writes a line to the guild's history. */
    public void log(Guild guild, String actor, String text) {
        async(repo.log(guild.id(), actor, text, settings.logSize()), "write log");
    }

    private GuildResult charge(Player player, double cost) {
        return charge(player, cost, true);
    }

    /** Takes {@code cost} from the player's wallet. Only fees may be bypassed; money that goes into a bank never is. */
    private GuildResult charge(Player player, double cost, boolean bypassable) {
        if (cost <= 0 || (bypassable && nexus.permissions().has(player, "nexusguilds.bypass.cost"))) {
            return GuildResult.OK;
        }
        if (!nexus.economy().isAvailable()) {
            return GuildResult.NO_ECONOMY;
        }
        if (!nexus.economy().has(player, cost)) {
            return GuildResult.CANNOT_AFFORD;
        }
        return nexus.economy().withdraw(player, cost).success() ? GuildResult.OK : GuildResult.CANNOT_AFFORD;
    }

    private void refund(Player player, double amount, boolean bypassable) {
        if (amount > 0 && nexus.economy().isAvailable() && !(bypassable && nexus.permissions().has(player, "nexusguilds.bypass.cost"))) {
            nexus.economy().deposit(player, amount);
        }
    }

    private void prune(UUID player) {
        List<Invite> list = invites.get(player);
        if (list == null) {
            return;
        }
        long now = System.currentTimeMillis();
        list.removeIf(i -> i.expiresAt() < now || !byId.containsKey(i.guildId()));
        if (list.isEmpty()) {
            invites.remove(player);
        }
    }

    public void tick() {
        for (UUID id : new ArrayList<>(invites.keySet())) {
            prune(id);
        }
    }

    private void broadcast(Guild guild, String key, Placeholders ph) {
        Placeholders full = Placeholders.create().addAll(ph);
        if (!full.has("guild")) {
            full.add("guild", guild.name());
        }
        for (Guild.Member m : guild.members()) {
            Player p = plugin.getServer().getPlayer(m.id());
            if (p != null) {
                messages.send(p, key, full);
            }
        }
    }

    private void showMotd(Player player, Guild guild) {
        if (!guild.motd().isBlank()) {
            messages.send(player, "guild.motd", Placeholders.of("guild", guild.name(), "text", guild.motd()));
        }
    }

    public List<Player> onlineMembers(Guild guild) {
        List<Player> out = new ArrayList<>();
        for (Guild.Member m : guild.members()) {
            Player p = plugin.getServer().getPlayer(m.id());
            if (p != null) {
                out.add(p);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ events

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Guild guild = byPlayer.get(player.getUniqueId());
        if (guild == null) {
            return;
        }
        Guild.Member m = guild.member(player.getUniqueId());
        if (!m.name().equals(player.getName())) {
            m.name(player.getName());
            async(repo.setMemberName(player.getUniqueId(), player.getName()), "save name");
        }
        showMotd(player, guild);
        for (Player other : onlineMembers(guild)) {
            if (!other.equals(player)) {
                messages.send(other, "guild.member-online", Placeholders.of("player", player.getName()));
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        chatMode.remove(id);
        spies.remove(id);
        invites.remove(id);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!settings.chatEnabled() || !chatMode.contains(player.getUniqueId())) {
            return;
        }
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        event.setCancelled(true);
        plugin.getServer().getScheduler().runTask(plugin, () -> chat(player, text));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        Entity damager = event.getDamager();
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
            damager = shooter;
        }
        if (!(damager instanceof Player attacker) || attacker.equals(victim)) {
            return;
        }
        Guild guild = byPlayer.get(victim.getUniqueId());
        if (guild != null && guild == byPlayer.get(attacker.getUniqueId()) && !guild.friendlyFire()) {
            event.setCancelled(true);
            messages.send(attacker, "guild.no-friendly-fire", Placeholders.of("player", victim.getName()));
        }
    }
}
