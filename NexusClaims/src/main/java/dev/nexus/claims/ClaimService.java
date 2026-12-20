package dev.nexus.claims;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.permission.PermissionService;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.regex.Pattern;

/**
 * All claims, kept in memory and indexed by chunk. Every change is written to the database asynchronously.
 * Methods are called on the main thread.
 */
public final class ClaimService {

    public static final String ADMIN_MANAGE = "nexusclaims.admin.manage";
    public static final String ADMIN_BYPASS = "nexusclaims.admin.bypass";
    public static final String ADMIN_SERVER = "nexusclaims.admin.server";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9 _\\-]+");

    private final NexusClaims plugin;
    private final NexusAPI nexus;
    private final ClaimRepository repository;
    private final ClaimMoney money;
    private ClaimSettings settings;
    private final Map<ChunkPos, Claim> index = new HashMap<>();
    private final Map<String, Claim> byId = new LinkedHashMap<>();
    private final Set<UUID> bypassing = new HashSet<>();
    /** Extra chunks of online players: {bonus from staff, bought}. */
    private final Map<UUID, int[]> extra = new java.util.concurrent.ConcurrentHashMap<>();
    private final List<ExternalProtection> protections = new java.util.concurrent.CopyOnWriteArrayList<>();
    private String lastOverlap;
    private java.util.function.ToLongFunction<Player> playtime;

    /** Tests: replaces NexusCore's playtime. */
    void setPlaytime(java.util.function.ToLongFunction<Player> playtime) {
        this.playtime = playtime;
    }

    public ClaimService(NexusClaims plugin, NexusAPI nexus, ClaimRepository repository, ClaimSettings settings) {
        this.playtime = p -> nexus.players().get(p).map(dev.nexus.core.player.NexusPlayer::playtimeSeconds).orElse(0L);
        this.plugin = plugin;
        this.nexus = nexus;
        this.repository = repository;
        this.settings = settings;
        this.money = new ClaimMoney(nexus, repository, plugin.getLogger());
    }

    ClaimMoney money() {
        return money;
    }

    /** Loads every claim from the database. Blocking; called once on enable. */
    public void loadAll() throws SQLException {
        int empty = repository.deleteEmptyClaims(); // left behind when a crash came between a refund and the claim row's removal
        if (empty > 0) {
            plugin.getLogger().info("Removed " + empty + " claim(s) without chunks.");
        }
        index.clear();
        byId.clear();
        for (Claim c : repository.loadAll(settings.defaultFlags())) {
            byId.put(c.id(), c);
            for (ChunkPos pos : c.chunks()) {
                Claim previous = index.put(pos, c);
                if (previous != null) {
                    plugin.getLogger().warning("Chunk " + pos + " is stored in two claims; keeping " + c.shortId());
                }
            }
        }
    }

    public void update(ClaimSettings settings) {
        this.settings = settings;
    }

    public ClaimSettings settings() {
        return settings;
    }

    // ------------------------------------------------------------------ lookups

    public Claim claimAt(ChunkPos pos) {
        return index.get(pos);
    }

    public Claim claimAt(Location location) {
        return location.getWorld() == null ? null : index.get(ChunkPos.of(location));
    }

    public Claim byId(String id) {
        Claim c = byId.get(id);
        if (c != null) {
            return c;
        }
        for (Claim claim : byId.values()) {
            if (claim.shortId().equalsIgnoreCase(id)) {
                return claim;
            }
        }
        return null;
    }

    public Collection<Claim> all() {
        return List.copyOf(byId.values());
    }

    /** Claims owned by a player (or the server claims when {@code owner} is null), oldest first. */
    public List<Claim> claimsOf(UUID owner) {
        List<Claim> list = new ArrayList<>();
        for (Claim c : byId.values()) {
            if (owner == null ? c.isServerClaim() : c.isOwnedBy(owner)) {
                list.add(c);
            }
        }
        list.sort(Comparator.comparingLong(Claim::createdAt));
        return list;
    }

    /** Claims where the player is trusted (not owned). */
    public List<Claim> trustedIn(UUID uuid) {
        return byId.values().stream().filter(c -> c.levelOf(uuid) != null).toList();
    }

    /** Finds one of the player's claims by name (case-insensitive) or id. */
    public Claim findOwned(UUID owner, String nameOrId) {
        for (Claim c : claimsOf(owner)) {
            if (c.name().equalsIgnoreCase(nameOrId) || c.shortId().equalsIgnoreCase(nameOrId)) {
                return c;
            }
        }
        return null;
    }

    public int chunkCount(UUID owner) {
        int n = 0;
        for (Claim c : claimsOf(owner)) {
            n += c.chunks().size();
        }
        return n;
    }

    /**
     * Chunks the player may claim: the base limit (permission, meta or default-chunk-limit) plus chunks earned by
     * playtime, chunks given by staff and chunks bought. Unlimited stays unlimited.
     */
    public int chunkLimit(Player player) {
        int base = baseChunkLimit(player);
        if (base == PermissionService.UNLIMITED) {
            return base;
        }
        int[] e = extra.getOrDefault(player.getUniqueId(), new int[]{0, 0});
        long total = (long) base + earnedChunks(player) + e[0] + e[1];
        return (int) Math.min(Integer.MAX_VALUE - 1, total);
    }

    public int baseChunkLimit(Player player) {
        return nexus.permissions().getLimit(player, "nexusclaims.chunks.", "nexusclaims-chunks", settings.defaultChunkLimit());
    }

    /** Chunks earned by playtime: claim-blocks.chunks-per-hour for every hour played, up to claim-blocks.max-earned. */
    public int earnedChunks(Player player) {
        double perHour = plugin.settingsFile().getDouble("claim-blocks.chunks-per-hour", 0);
        int max = plugin.settingsFile().getInt("claim-blocks.max-earned", 0);
        if (perHour <= 0 || max <= 0) {
            return 0;
        }
        long seconds = playtime.applyAsLong(player);
        return (int) Math.min(max, Math.floor(seconds / 3600.0 * perHour));
    }

    /** {bonus, bought} of an online player (0, 0 while loading). */
    public int[] extraChunks(UUID uuid) {
        return extra.getOrDefault(uuid, new int[]{0, 0}).clone();
    }

    public void loadPlayer(UUID uuid) {
        repository.loadPlayer(uuid).whenComplete((e, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().warning("Could not read claim blocks of " + uuid + ": " + error.getMessage());
            } else if (plugin.getServer().getPlayer(uuid) != null) {
                extra.put(uuid, e);
            }
        }));
    }

    /**
     * Adds (negative: takes) or sets staff-given bonus chunks, online or offline. Completes on the main thread with
     * {bonus, bought}.
     */
    public java.util.concurrent.CompletableFuture<int[]> changeBonus(UUID uuid, int amount, boolean set) {
        return changeExtra(uuid, false, amount, set);
    }

    private java.util.concurrent.CompletableFuture<int[]> changeExtra(UUID uuid, boolean bought, int amount, boolean set) {
        java.util.concurrent.CompletableFuture<int[]> out = new java.util.concurrent.CompletableFuture<>();
        repository.changeExtra(uuid, bought, amount, set).whenComplete((e, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                out.completeExceptionally(error);
                return;
            }
            if (plugin.getServer().getPlayer(uuid) != null) {
                extra.put(uuid, e);
            }
            out.complete(e);
        }));
        return out;
    }

    /** Result of buying chunks. */
    public enum BuyResult { BOUGHT, DISABLED, MAX_BOUGHT, NOT_ENOUGH_MONEY, ECONOMY_UNAVAILABLE, LOADING, ERROR }

    /** Buys chunks for claim-blocks.buy-price each, up to claim-blocks.max-bought in total. Completes on the main thread. */
    public java.util.concurrent.CompletableFuture<BuyResult> buyChunks(Player player, int amount) {
        double price = plugin.settingsFile().getDouble("claim-blocks.buy-price", 0);
        return buyChunks(player, amount, price * amount);
    }

    /** Buys {@code amount} chunks for {@code total} (claim blocks shop bundles, Stage 5). */
    public java.util.concurrent.CompletableFuture<BuyResult> buyChunks(Player player, int amount, double total) {
        double price = plugin.settingsFile().getDouble("claim-blocks.buy-price", 0);
        int maxBought = plugin.settingsFile().getInt("claim-blocks.max-bought", 0);
        if (price <= 0 || amount <= 0) {
            return java.util.concurrent.CompletableFuture.completedFuture(BuyResult.DISABLED);
        }
        int[] e = extra.get(player.getUniqueId());
        if (e == null) {
            return java.util.concurrent.CompletableFuture.completedFuture(BuyResult.LOADING);
        }
        if (maxBought > 0 && e[1] + amount > maxBought) {
            return java.util.concurrent.CompletableFuture.completedFuture(BuyResult.MAX_BOUGHT);
        }
        if (!nexus.economy().isAvailable()) {
            return java.util.concurrent.CompletableFuture.completedFuture(BuyResult.ECONOMY_UNAVAILABLE);
        }
        if (!nexus.economy().has(player, total)) {
            return java.util.concurrent.CompletableFuture.completedFuture(BuyResult.NOT_ENOUGH_MONEY);
        }
        UUID uuid = player.getUniqueId();
        java.util.concurrent.CompletableFuture<BuyResult> out = new java.util.concurrent.CompletableFuture<>();
        // payment and the saved blocks are one journal entry (durable transaction id); a crash in between is settled on the next start
        money.blocks(uuid, amount, total).whenComplete((error, failure) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (failure != null) {
                plugin.getLogger().warning("Could not buy chunks for " + player.getName() + ": " + failure.getMessage());
                out.complete(BuyResult.ERROR);
            } else if (error.isEmpty()) {
                int[] now = extra.get(uuid);
                if (now != null) {
                    now[1] += amount;
                }
                out.complete(BuyResult.BOUGHT);
            } else {
                out.complete(error.equals("Insufficient funds") ? BuyResult.NOT_ENOUGH_MONEY : BuyResult.ERROR);
            }
        }));
        return out;
    }

    // ------------------------------------------------------------------ other plugins' protected areas

    public void clearProtections() {
        protections.clear();
    }

    public void addProtection(ExternalProtection protection) {
        protections.add(protection);
    }

    public List<ExternalProtection> protections() {
        return List.copyOf(protections);
    }

    /** "WorldGuard region spawn" when another plugin protects part of the chunk, else null. */
    public String externalOverlap(ChunkPos pos) {
        org.bukkit.World world = plugin.getServer().getWorld(pos.world());
        if (world == null) {
            return null;
        }
        for (ExternalProtection p : protections) {
            try {
                String area = p.overlap(world, pos);
                if (area != null) {
                    return p.name() + " " + area;
                }
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().warning("Could not check " + p.name() + " areas: " + e);
            }
        }
        return null;
    }

    /** The area found by the last claim attempt that returned PROTECTED_AREA. */
    public String lastOverlap() {
        return lastOverlap;
    }

    public int claimLimit(Player player) {
        return nexus.permissions().getLimit(player, "nexusclaims.claims.", "nexusclaims-claims", settings.defaultClaimLimit());
    }

    public String limitText(int limit) {
        return limit == PermissionService.UNLIMITED
                ? plugin.messages().file().getString("format.unlimited", "unlimited") : String.valueOf(limit);
    }

    // ------------------------------------------------------------------ permissions

    public boolean isBypassing(Player player) {
        return bypassing.contains(player.getUniqueId()) && nexus.permissions().has(player, ADMIN_BYPASS);
    }

    /** Toggles admin bypass; returns the new state. */
    public boolean toggleBypass(Player player) {
        if (!bypassing.remove(player.getUniqueId())) {
            bypassing.add(player.getUniqueId());
            return true;
        }
        return false;
    }

    public void forget(UUID uuid) {
        bypassing.remove(uuid);
        extra.remove(uuid);
    }

    /** True when the player may do something that needs {@code level} at {@code location}. */
    public boolean canDo(Player player, Location location, TrustLevel level) {
        Claim c = claimAt(location);
        return c == null || canDo(player, c, level, location);
    }

    /**
     * {@link #canDo(Player, Claim, TrustLevel)} at a spot, so sub-claims count: a player trusted in the sub-claim at
     * {@code at} gets that trust there, and a restricted sub-claim shuts out the claim's members (except managers).
     */
    public boolean canDo(Player player, Claim claim, TrustLevel level, Location at) {
        SubClaim sub = at == null || claim.subclaims().isEmpty() ? null : claim.subclaimAt(at);
        if (sub == null) {
            if (at != null && !accessProviders.isEmpty()) {
                TrustLevel given = providedLevel(claim, player.getUniqueId(), ChunkPos.of(at));
                if (given != null && given.includes(level)) {
                    return true;
                }
            }
            return canDo(player, claim, level);
        }
        if (claim.isOwnedBy(player.getUniqueId()) || isBypassing(player)) {
            return true;
        }
        TrustLevel own = sub.levelOf(player.getUniqueId());
        if (own != null && own.includes(level)) {
            return true;
        }
        if (sub.restricted() && claim.levelOf(player.getUniqueId()) != TrustLevel.MANAGER) {
            return false;
        }
        return canDo(player, claim, level);
    }

    public boolean canDo(Player player, Claim claim, TrustLevel level) {
        if (claim.isOwnedBy(player.getUniqueId()) || isBypassing(player)) {
            return true;
        }
        TrustLevel has = claim.levelOf(player.getUniqueId());
        if (has != null && has.includes(level)) {
            return true;
        }
        TrustLevel given = providedLevel(claim, player.getUniqueId(), null);
        if (given != null && given.includes(level)) {
            return true;
        }
        return (level == TrustLevel.ACCESS && (claim.flag(ClaimFlag.PUBLIC_ACCESS) || claim.flag(ClaimFlag.PUBLIC_CONTAINERS)))
                || (level == TrustLevel.CONTAINER && claim.flag(ClaimFlag.PUBLIC_CONTAINERS));
    }

    /** Owner, admin with nexusclaims.admin.manage, or (for server claims) nexusclaims.admin.server. */
    public boolean isOwnerOrAdmin(Player player, Claim claim) {
        if (claim.isServerClaim()) {
            return nexus.permissions().has(player, ADMIN_SERVER) || nexus.permissions().has(player, ADMIN_MANAGE);
        }
        return claim.isOwnedBy(player.getUniqueId()) || nexus.permissions().has(player, ADMIN_MANAGE);
    }

    /** May change members and flags: owner, admin or a MANAGER member. */
    public boolean canManage(Player player, Claim claim) {
        return isOwnerOrAdmin(player, claim) || claim.levelOf(player.getUniqueId()) == TrustLevel.MANAGER
                || providedLevel(claim, player.getUniqueId(), null) == TrustLevel.MANAGER;
    }

    // ------------------------------------------------------------------ extension for other plugins (Towns)

    /**
     * Lets another plugin grant trust in claims it owns (a claim whose owner is a system id, not a player). {@code chunk}
     * is the chunk the action happens in, or null when only the claim is known (then answer with the level that holds
     * everywhere in the claim).
     */
    public interface AccessProvider {
        TrustLevel levelAt(Claim claim, UUID player, ChunkPos chunk);
    }

    private final java.util.concurrent.CopyOnWriteArrayList<AccessProvider> accessProviders = new java.util.concurrent.CopyOnWriteArrayList<>();

    public void addAccessProvider(AccessProvider provider) {
        accessProviders.addIfAbsent(provider);
    }

    public void removeAccessProvider(AccessProvider provider) {
        accessProviders.remove(provider);
    }

    /** The highest level any provider grants, or null. */
    public TrustLevel providedLevel(Claim claim, UUID player, ChunkPos chunk) {
        TrustLevel best = null;
        for (AccessProvider p : accessProviders) {
            TrustLevel l = p.levelAt(claim, player, chunk);
            if (l != null && (best == null || l.ordinal() > best.ordinal())) {
                best = l;
            }
        }
        return best;
    }

    /**
     * Claims a chunk for an owner that is not a player (a town). No player limits or cost; the chunk joins an adjacent
     * claim of the same owner. Runs on the main thread.
     */
    public ClaimResult claimFor(UUID owner, String ownerName, ChunkPos pos) {
        if (settings.isWorldDisabled(pos.world())) {
            return ClaimResult.WORLD_DISABLED;
        }
        Claim existing = index.get(pos);
        if (existing != null) {
            return existing.isOwnedBy(owner) ? ClaimResult.ALREADY_YOURS : ClaimResult.ALREADY_CLAIMED;
        }
        String overlap = externalOverlap(pos);
        if (overlap != null) {
            lastOverlap = overlap;
            return ClaimResult.PROTECTED_AREA;
        }
        Claim target = null;
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            Claim near = index.get(pos.offset(d[0], d[1]));
            if (near != null && near.isOwnedBy(owner)) {
                target = near;
                break;
            }
        }
        boolean created = target == null;
        if (created) {
            target = new Claim(UUID.randomUUID().toString(), owner, ownerName, ownerName, pos.world(), System.currentTimeMillis());
            target.parseFlags(null, settings.defaultFlags());
            byId.put(target.id(), target);
            save(target);
        }
        target.addChunk(pos);
        index.put(pos, target);
        Claim finalTarget = target;
        repository.addChunk(target, pos).exceptionally(e -> logError("save chunk of claim " + finalTarget.shortId(), e));
        return created ? ClaimResult.CLAIMED : ClaimResult.EXTENDED;
    }

    /** Releases one chunk of a non-player owner's claim. */
    public ClaimResult unclaimFor(UUID owner, ChunkPos pos) {
        Claim c = index.get(pos);
        if (c == null) {
            return ClaimResult.NOT_CLAIMED;
        }
        if (!c.isOwnedBy(owner)) {
            return ClaimResult.NO_PERMISSION;
        }
        c.removeChunk(pos);
        index.remove(pos);
        repository.removeChunk(pos).exceptionally(e -> logError("remove chunk " + pos, e));
        if (c.chunks().isEmpty()) {
            removeClaim(c);
            return ClaimResult.DELETED;
        }
        return ClaimResult.UNCLAIMED;
    }

    /** Deletes every claim of a non-player owner (a town that was disbanded). */
    public int deleteAllFor(UUID owner) {
        int n = 0;
        for (Claim c : List.copyOf(byId.values())) {
            if (c.isOwnedBy(owner)) {
                removeClaim(c);
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ claiming

    /** Claims the chunk for the player, joining an adjacent claim of theirs or starting a new one. */
    public ClaimResult claim(Player player, ChunkPos pos) {
        return claim(player, pos, false);
    }

    /** Claims the chunk as a server claim (no owner, no limits, no cost). */
    public ClaimResult claimForServer(Player player, ChunkPos pos) {
        return claim(player, pos, true);
    }

    private ClaimResult claim(Player player, ChunkPos pos, boolean server) {
        return claim(player, pos, server, false);
    }

    private ClaimResult claim(Player player, ChunkPos pos, boolean server, boolean prepaid) {
        return claim(player, pos, server, prepaid, null);
    }

    /**
     * @param collect when not null (claiming an area) the new chunks are collected here and stored by the caller together with
     *                the payment; when null a paid chunk is stored by its own purchase transaction
     */
    private ClaimResult claim(Player player, ChunkPos pos, boolean server, boolean prepaid, List<ClaimMoney.Added> collect) {
        if (!server && settings.isWorldDisabled(pos.world())) {
            return ClaimResult.WORLD_DISABLED;
        }
        UUID owner = server ? null : player.getUniqueId();
        Claim existing = index.get(pos);
        if (existing != null) {
            boolean mine = server ? existing.isServerClaim() : existing.isOwnedBy(owner);
            return mine ? ClaimResult.ALREADY_YOURS : ClaimResult.ALREADY_CLAIMED;
        }
        if (!server && !nexus.permissions().has(player, ADMIN_MANAGE) && tooClose(owner, pos)) {
            return ClaimResult.TOO_CLOSE;
        }
        if (!isBypassing(player)) {
            String overlap = externalOverlap(pos);
            if (overlap != null) {
                lastOverlap = overlap;
                return ClaimResult.PROTECTED_AREA;
            }
        }
        Claim target = null;
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            Claim near = index.get(pos.offset(d[0], d[1]));
            if (near != null && (server ? near.isServerClaim() : near.isOwnedBy(owner))) {
                target = near;
                break;
            }
        }
        double cost = server || prepaid ? 0 : settings.costPerChunk();
        if (!server) {
            int chunkLimit = chunkLimit(player);
            if (chunkLimit != PermissionService.UNLIMITED && chunkCount(owner) >= chunkLimit) {
                return ClaimResult.CHUNK_LIMIT;
            }
            if (target == null) {
                int claimLimit = claimLimit(player);
                if (claimLimit != PermissionService.UNLIMITED && claimsOf(owner).size() >= claimLimit) {
                    return ClaimResult.CLAIM_LIMIT;
                }
            }
            if (cost > 0) {
                if (!nexus.economy().isAvailable()) {
                    return ClaimResult.ECONOMY_UNAVAILABLE;
                }
                if (!nexus.economy().has(player, cost)) {
                    return ClaimResult.NOT_ENOUGH_MONEY;
                }
            }
        }
        boolean created = target == null;
        boolean journaled = cost > 0 || collect != null; // the purchase transaction writes the claim row and the chunk
        if (created) {
            String name = nextName(owner);
            target = new Claim(UUID.randomUUID().toString(), owner, server ? null : player.getName(), name,
                    pos.world(), System.currentTimeMillis());
            target.parseFlags(null, settings.defaultFlags());
            byId.put(target.id(), target);
            if (!journaled) {
                save(target);
            }
        } else if (!server && !player.getName().equals(target.ownerName())) {
            target.setOwner(owner, player.getName());
            save(target);
        }
        target.addChunk(pos);
        index.put(pos, target);
        ClaimMoney.Added added = new ClaimMoney.Added(target, pos, created);
        if (collect != null) {
            collect.add(added);
        } else if (cost > 0) {
            String error = money.purchase(owner, cost, List.of(added));
            if (!error.isEmpty()) {
                revert(List.of(added));
                return error.equals("Insufficient funds") ? ClaimResult.NOT_ENOUGH_MONEY : ClaimResult.ECONOMY_UNAVAILABLE;
            }
        } else {
            Claim finalTarget = target;
            repository.addChunk(target, pos).exceptionally(e -> logError("save chunk of claim " + finalTarget.shortId(), e));
        }
        return created ? ClaimResult.CLAIMED : ClaimResult.EXTENDED;
    }

    /** Takes tentatively added chunks out of memory again (the purchase did not go through). */
    private void revert(List<ClaimMoney.Added> added) {
        for (int i = added.size() - 1; i >= 0; i--) {
            ClaimMoney.Added a = added.get(i);
            a.claim().removeChunk(a.pos());
            index.remove(a.pos());
            if (a.created()) {
                byId.remove(a.claim().id());
            }
        }
    }

    // ------------------------------------------------------------------ claiming an area (WorldEdit selection)

    /**
     * What claiming {@code chunks} would do: the chunks still to claim (in an order where each one touches the ones
     * before it), how many the player already owns, the total price, and the first problem that stops the whole area
     * (null when it can be claimed). Nothing is changed.
     */
    public record AreaCheck(List<ChunkPos> toClaim, int alreadyYours, double cost, ClaimResult problem, ChunkPos problemAt) {
    }

    public AreaCheck checkArea(Player player, List<ChunkPos> chunks) {
        UUID owner = player.getUniqueId();
        boolean admin = nexus.permissions().has(player, ADMIN_MANAGE);
        boolean bypass = isBypassing(player);
        java.util.LinkedHashSet<ChunkPos> free = new java.util.LinkedHashSet<>();
        int mine = 0;
        for (ChunkPos pos : chunks) {
            if (settings.isWorldDisabled(pos.world())) {
                return new AreaCheck(List.of(), 0, 0, ClaimResult.WORLD_DISABLED, pos);
            }
            Claim existing = index.get(pos);
            if (existing != null) {
                if (!existing.isOwnedBy(owner)) {
                    return new AreaCheck(List.of(), 0, 0, ClaimResult.ALREADY_CLAIMED, pos);
                }
                mine++;
                continue;
            }
            if (!admin && tooClose(owner, pos)) {
                return new AreaCheck(List.of(), 0, 0, ClaimResult.TOO_CLOSE, pos);
            }
            if (!bypass) {
                String overlap = externalOverlap(pos);
                if (overlap != null) {
                    lastOverlap = overlap;
                    return new AreaCheck(List.of(), 0, 0, ClaimResult.PROTECTED_AREA, pos);
                }
            }
            free.add(pos);
        }
        List<ChunkPos> order = connectedOrder(owner, free);
        double cost = settings.costPerChunk() * order.size();
        int chunkLimit = chunkLimit(player);
        if (chunkLimit != PermissionService.UNLIMITED && chunkCount(owner) + order.size() > chunkLimit) {
            return new AreaCheck(order, mine, cost, ClaimResult.CHUNK_LIMIT, null);
        }
        if (!order.isEmpty() && !touchesOwnClaim(owner, order.getFirst())) {
            int claimLimit = claimLimit(player);
            if (claimLimit != PermissionService.UNLIMITED && claimsOf(owner).size() >= claimLimit) {
                return new AreaCheck(order, mine, cost, ClaimResult.CLAIM_LIMIT, null);
            }
        }
        if (cost > 0) {
            if (!nexus.economy().isAvailable()) {
                return new AreaCheck(order, mine, cost, ClaimResult.ECONOMY_UNAVAILABLE, null);
            }
            if (!nexus.economy().has(player, cost)) {
                return new AreaCheck(order, mine, cost, ClaimResult.NOT_ENOUGH_MONEY, null);
            }
        }
        return new AreaCheck(order, mine, cost, null, null);
    }

    /**
     * Claims every free chunk of the area, or none: everything is checked first and the full price is paid once.
     * Returns the check that was used; {@code problem()} is set when nothing was claimed.
     */
    public AreaCheck claimArea(Player player, List<ChunkPos> chunks) {
        AreaCheck check = checkArea(player, chunks);
        if (check.problem() != null || check.toClaim().isEmpty()) {
            return check;
        }
        List<ClaimMoney.Added> added = new ArrayList<>();
        for (ChunkPos pos : check.toClaim()) {
            ClaimResult r = claim(player, pos, false, true, added);
            if (!r.success()) {
                // Can only happen if something changed between the check and now. Nothing has been paid yet: undo it all.
                revert(added);
                plugin.getLogger().warning("Claiming " + player.getName() + "'s selection stopped at " + pos + ": " + r);
                return new AreaCheck(check.toClaim(), check.alreadyYours(), check.cost(), r, pos);
            }
        }
        if (check.cost() > 0) {
            String error = money.purchase(player.getUniqueId(), check.cost(), added);
            if (!error.isEmpty()) {
                revert(added);
                return new AreaCheck(check.toClaim(), check.alreadyYours(), check.cost(),
                        error.equals("Insufficient funds") ? ClaimResult.NOT_ENOUGH_MONEY : ClaimResult.ECONOMY_UNAVAILABLE, null);
            }
        } else {
            for (ClaimMoney.Added a : added) {
                if (a.created()) {
                    save(a.claim());
                }
                repository.addChunk(a.claim(), a.pos()).exceptionally(e -> logError("save chunk of claim " + a.claim().shortId(), e));
            }
        }
        return check;
    }

    private boolean touchesOwnClaim(UUID owner, ChunkPos pos) {
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            Claim near = index.get(pos.offset(d[0], d[1]));
            if (near != null && near.isOwnedBy(owner)) {
                return true;
            }
        }
        return false;
    }

    /** Orders the chunks so each one touches an earlier one (starting next to an own claim when possible). */
    private List<ChunkPos> connectedOrder(UUID owner, java.util.Set<ChunkPos> chunks) {
        List<ChunkPos> out = new ArrayList<>();
        java.util.Set<ChunkPos> left = new java.util.LinkedHashSet<>(chunks);
        while (!left.isEmpty()) {
            ChunkPos start = left.stream().filter(p -> touchesOwnClaim(owner, p)).findFirst().orElse(left.iterator().next());
            java.util.ArrayDeque<ChunkPos> queue = new java.util.ArrayDeque<>();
            queue.add(start);
            left.remove(start);
            while (!queue.isEmpty()) {
                ChunkPos p = queue.poll();
                out.add(p);
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    ChunkPos n = p.offset(d[0], d[1]);
                    if (left.remove(n)) {
                        queue.add(n);
                    }
                }
            }
        }
        return out;
    }

    private boolean tooClose(UUID owner, ChunkPos pos) {
        int b = settings.bufferChunks();
        for (int dx = -b; dx <= b; dx++) {
            for (int dz = -b; dz <= b; dz++) {
                Claim c = index.get(pos.offset(dx, dz));
                if (c != null && !c.isOwnedBy(owner)) {
                    return true;
                }
            }
        }
        return false;
    }

    private String nextName(UUID owner) {
        String base = plugin.settingsFile().getString(owner == null ? "claims.server-name" : "claims.default-name",
                owner == null ? "Server claim" : "Claim");
        List<Claim> own = claimsOf(owner);
        for (int i = own.size() + 1; ; i++) {
            String candidate = base + " " + i;
            if (own.stream().noneMatch(c -> c.name().equalsIgnoreCase(candidate))) {
                return candidate;
            }
        }
    }

    /** Removes one chunk from its claim; the claim is deleted when its last chunk goes. */
    public ClaimResult unclaim(Player actor, ChunkPos pos) {
        Claim c = index.get(pos);
        if (c == null) {
            return ClaimResult.NOT_CLAIMED;
        }
        if (!isOwnerOrAdmin(actor, c)) {
            return ClaimResult.NO_PERMISSION;
        }
        c.removeChunk(pos);
        index.remove(pos);
        // Sub-claims reaching into the chunk no longer lie inside the claim.
        for (SubClaim sub : List.copyOf(c.subclaims())) {
            if (sub.minX() >> 4 <= pos.x() && sub.maxX() >> 4 >= pos.x()
                    && sub.minZ() >> 4 <= pos.z() && sub.maxZ() >> 4 >= pos.z()) {
                c.removeSubclaim(sub);
                repository.deleteSubclaim(sub).exceptionally(e -> logError("delete sub-claim " + sub.name(), e));
            }
        }
        settleRemoval(c, List.of(pos));
        if (c.chunks().isEmpty()) {
            removeClaim(c);
            return ClaimResult.DELETED;
        }
        return ClaimResult.UNCLAIMED;
    }

    /** Deletes a whole claim with all its chunks. */
    public ClaimResult delete(Player actor, Claim c) {
        if (!byId.containsKey(c.id())) {
            return ClaimResult.NOT_CLAIMED;
        }
        if (!isOwnerOrAdmin(actor, c)) {
            return ClaimResult.NO_PERMISSION;
        }
        settleRemoval(c, List.copyOf(c.chunks()));
        removeClaim(c);
        return ClaimResult.DELETED;
    }

    private void removeClaim(Claim c) {
        for (ChunkPos pos : List.copyOf(c.chunks())) {
            index.remove(pos);
            c.removeChunk(pos);
        }
        byId.remove(c.id());
        repository.deleteClaim(c).exceptionally(e -> logError("delete claim " + c.shortId(), e));
    }

    /**
     * Removes the chunk rows of {@code chunks} (already gone from memory) and pays the refund, as one durable transaction.
     * The refund is only paid when this call deleted the rows, so repeating it, or a crash and a retry, cannot pay twice.
     */
    private void settleRemoval(Claim c, List<ChunkPos> chunks) {
        if (chunks.isEmpty()) {
            return;
        }
        boolean refundable = !c.isServerClaim() && c.owner() != null && settings.costPerChunk() > 0 && settings.refundPercent() > 0
                && nexus.economy().isAvailable();
        if (refundable) {
            double amount = settings.costPerChunk() * chunks.size() * settings.refundPercent() / 100.0;
            ClaimMoney.Refund r = money.refund(c.owner(), amount, c, chunks);
            if (r != ClaimMoney.Refund.FAILED) {
                return; // paid, or the rows were already gone and so was the refund
            }
            plugin.getLogger().warning("Could not refund " + amount + " to " + c.ownerName() + "; the chunks are removed without a refund.");
        }
        for (ChunkPos pos : chunks) {
            repository.removeChunk(pos).exceptionally(e -> logError("remove chunk " + pos, e));
        }
    }

    public double refundFor(int chunks) {
        if (settings.costPerChunk() <= 0 || settings.refundPercent() <= 0) {
            return 0;
        }
        return settings.costPerChunk() * chunks * settings.refundPercent() / 100.0;
    }

    // ------------------------------------------------------------------ editing

    public ClaimResult rename(Player actor, Claim c, String name) {
        if (!isOwnerOrAdmin(actor, c)) {
            return ClaimResult.NO_PERMISSION;
        }
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty() || trimmed.length() > settings.maxNameLength() || !NAME.matcher(trimmed).matches()) {
            return ClaimResult.INVALID_NAME;
        }
        c.setName(trimmed);
        save(c);
        return ClaimResult.RENAMED;
    }

    /** Trusts (or changes the level of) a player. Managers may grant up to BUILD. */
    public ClaimResult trust(Player actor, Claim c, UUID target, String targetName, TrustLevel level) {
        if (!canManage(actor, c) || (level == TrustLevel.MANAGER && !isOwnerOrAdmin(actor, c))) {
            return ClaimResult.NO_PERMISSION;
        }
        if (c.isOwnedBy(target)) {
            return ClaimResult.CANNOT_TRUST_OWNER;
        }
        TrustLevel current = c.levelOf(target);
        if (current == TrustLevel.MANAGER && !isOwnerOrAdmin(actor, c)) {
            return ClaimResult.NO_PERMISSION;
        }
        Claim.Member m = new Claim.Member(target, targetName, level);
        c.putMember(m);
        repository.saveMember(c, m).exceptionally(e -> logError("save member of claim " + c.shortId(), e));
        return ClaimResult.TRUSTED;
    }

    public ClaimResult untrust(Player actor, Claim c, UUID target) {
        TrustLevel current = c.levelOf(target);
        if (current == null) {
            return ClaimResult.NOT_TRUSTED;
        }
        boolean self = actor.getUniqueId().equals(target);
        if (!self && (!canManage(actor, c) || (current == TrustLevel.MANAGER && !isOwnerOrAdmin(actor, c)))) {
            return ClaimResult.NO_PERMISSION;
        }
        c.removeMember(target);
        repository.removeMember(c, target).exceptionally(e -> logError("remove member of claim " + c.shortId(), e));
        return ClaimResult.UNTRUSTED;
    }

    // ------------------------------------------------------------------ sub-claims (Stage 5)

    /**
     * Creates a sub-claim from a box. It must lie inside the claim's chunks, not overlap another sub-claim, and stay
     * within {@code subclaims.max-per-claim}. Owner, managers and admins may create them.
     */
    public ClaimResult createSubclaim(Player actor, Claim c, String name, int x1, int y1, int z1, int x2, int y2, int z2) {
        if (!canManage(actor, c)) {
            return ClaimResult.NO_PERMISSION;
        }
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty() || trimmed.length() > settings.maxNameLength() || !NAME.matcher(trimmed).matches()) {
            return ClaimResult.INVALID_NAME;
        }
        if (c.subclaim(trimmed) != null) {
            return ClaimResult.SUB_EXISTS;
        }
        int max = plugin.settingsFile().getInt("subclaims.max-per-claim", 20);
        if (max >= 0 && c.subclaims().size() >= max) {
            return ClaimResult.SUB_LIMIT;
        }
        SubClaim sub = new SubClaim(UUID.randomUUID().toString(), c.id(), trimmed, x1, y1, z1, x2, y2, z2, false,
                System.currentTimeMillis());
        if (sub.volume() < Math.max(1, plugin.settingsFile().getInt("subclaims.min-volume", 1))) {
            return ClaimResult.SUB_TOO_SMALL;
        }
        // Every chunk the box touches must belong to this claim.
        for (int cx = sub.minX() >> 4; cx <= sub.maxX() >> 4; cx++) {
            for (int cz = sub.minZ() >> 4; cz <= sub.maxZ() >> 4; cz++) {
                if (claimAt(new ChunkPos(c.world(), cx, cz)) != c) {
                    return ClaimResult.SUB_OUTSIDE;
                }
            }
        }
        for (SubClaim other : c.subclaims()) {
            if (other.overlaps(sub)) {
                return ClaimResult.SUB_OVERLAP;
            }
        }
        c.addSubclaim(sub);
        repository.saveSubclaim(sub).exceptionally(e -> logError("save sub-claim of claim " + c.shortId(), e));
        return ClaimResult.SUB_CREATED;
    }

    public ClaimResult deleteSubclaim(Player actor, Claim c, SubClaim sub) {
        if (!canManage(actor, c)) {
            return ClaimResult.NO_PERMISSION;
        }
        c.removeSubclaim(sub);
        repository.deleteSubclaim(sub).exceptionally(e -> logError("delete sub-claim " + sub.name(), e));
        return ClaimResult.SUB_DELETED;
    }

    /** Trusts a player in a sub-claim only (any level below MANAGER). */
    public ClaimResult trustSubclaim(Player actor, Claim c, SubClaim sub, UUID target, String targetName, TrustLevel level) {
        if (!canManage(actor, c) || level == TrustLevel.MANAGER) {
            return ClaimResult.NO_PERMISSION;
        }
        if (c.isOwnedBy(target)) {
            return ClaimResult.CANNOT_TRUST_OWNER;
        }
        Claim.Member m = new Claim.Member(target, targetName, level);
        sub.putMember(m);
        repository.saveSubMember(sub, m).exceptionally(e -> logError("save sub-claim member", e));
        return ClaimResult.TRUSTED;
    }

    public ClaimResult untrustSubclaim(Player actor, Claim c, SubClaim sub, UUID target) {
        if (sub.levelOf(target) == null) {
            return ClaimResult.NOT_TRUSTED;
        }
        if (!actor.getUniqueId().equals(target) && !canManage(actor, c)) {
            return ClaimResult.NO_PERMISSION;
        }
        sub.removeMember(target);
        repository.removeSubMember(sub, target).exceptionally(e -> logError("remove sub-claim member", e));
        return ClaimResult.UNTRUSTED;
    }

    public ClaimResult setSubclaimRestricted(Player actor, Claim c, SubClaim sub, boolean restricted) {
        if (!canManage(actor, c)) {
            return ClaimResult.NO_PERMISSION;
        }
        sub.setRestricted(restricted);
        repository.saveSubclaim(sub).exceptionally(e -> logError("save sub-claim " + sub.name(), e));
        return ClaimResult.SUB_UPDATED;
    }

    /** Finds a member of the claim by name (case-insensitive). */
    public Claim.Member member(Claim c, String name) {
        for (Claim.Member m : c.members().values()) {
            if (m.name().equalsIgnoreCase(name)) {
                return m;
            }
        }
        return null;
    }

    public boolean canEditFlag(Player actor, Claim c, ClaimFlag flag) {
        if (!canManage(actor, c)) {
            return false;
        }
        return settings.playerFlags().contains(flag) || nexus.permissions().has(actor, ADMIN_MANAGE)
                || nexus.permissions().has(actor, "nexusclaims.flag." + flag.id());
    }

    public ClaimResult setFlag(Player actor, Claim c, ClaimFlag flag, boolean value) {
        if (!canManage(actor, c)) {
            return ClaimResult.NO_PERMISSION;
        }
        if (!canEditFlag(actor, c, flag)) {
            return ClaimResult.FLAG_LOCKED;
        }
        c.setFlag(flag, value);
        save(c);
        return ClaimResult.FLAG_SET;
    }

    // ------------------------------------------------------------------ transfer

    /**
     * Gives a claim to another player ({@code newOwner} null = make it a server claim). Owners can give claims to
     * online players who have room for the chunks; staff with nexusclaims.admin.manage to anyone, without limits.
     * The new owner stops being a member; the old owner keeps no access unless claims.transfer-keep-old-owner is set.
     */
    public ClaimResult transfer(Player actor, Claim c, UUID newOwner, String newName) {
        if (!byId.containsKey(c.id())) {
            return ClaimResult.NOT_CLAIMED;
        }
        boolean admin = nexus.permissions().has(actor, ADMIN_MANAGE);
        if (!isOwnerOrAdmin(actor, c) || (newOwner == null && !nexus.permissions().has(actor, ADMIN_SERVER))) {
            return ClaimResult.NO_PERMISSION;
        }
        if (newOwner == null ? c.isServerClaim() : c.isOwnedBy(newOwner)) {
            return ClaimResult.ALREADY_OWNER;
        }
        if (newOwner != null && !admin) {
            Player target = plugin.getServer().getPlayer(newOwner);
            if (target == null) {
                return ClaimResult.TARGET_OFFLINE;
            }
            int limit = chunkLimit(target);
            if (limit != PermissionService.UNLIMITED && chunkCount(newOwner) + c.chunks().size() > limit) {
                return ClaimResult.TARGET_LIMIT;
            }
            int claimLimit = claimLimit(target);
            if (claimLimit != PermissionService.UNLIMITED && claimsOf(newOwner).size() >= claimLimit) {
                return ClaimResult.TARGET_LIMIT;
            }
        }
        UUID oldOwner = c.owner();
        String oldName = c.ownerName();
        if (newOwner != null && c.removeMember(newOwner) != null) {
            repository.removeMember(c, newOwner).exceptionally(e -> logError("remove member of claim " + c.shortId(), e));
        }
        c.setOwner(newOwner, newName);
        save(c);
        if (oldOwner != null && plugin.settingsFile().getBoolean("claims.transfer-keep-old-owner", false)) {
            Claim.Member m = new Claim.Member(oldOwner, oldName == null ? "?" : oldName, TrustLevel.MANAGER);
            c.putMember(m);
            repository.saveMember(c, m).exceptionally(e -> logError("save member of claim " + c.shortId(), e));
        }
        nexus.audit().record(actor, plugin, "claims.transfer", c.shortId(),
                (oldName == null ? "server" : oldName) + " -> " + (newName == null ? "server" : newName));
        return ClaimResult.TRANSFERRED;
    }

    // ------------------------------------------------------------------ import

    /**
     * Creates a claim from another plugin's data (import). Chunks already claimed are skipped. Returns the claim, or
     * null when none of its chunks were free. Must run on the main thread.
     */
    public Claim importClaim(UUID owner, String ownerName, String name, String world, long createdAt,
                             java.util.Collection<ChunkPos> chunks, Map<UUID, Claim.Member> members,
                             Map<ClaimFlag, Boolean> flags) {
        List<ChunkPos> free = new java.util.ArrayList<>();
        for (ChunkPos pos : chunks) {
            if (!index.containsKey(pos)) {
                free.add(pos);
            }
        }
        if (free.isEmpty()) {
            return null;
        }
        Claim c = new Claim(UUID.randomUUID().toString(), owner, ownerName,
                name == null ? nextName(owner) : name, world, createdAt);
        c.parseFlags(null, settings.defaultFlags());
        flags.forEach(c::setFlag);
        members.values().forEach(m -> {
            if (owner == null || !owner.equals(m.uuid())) {
                c.putMember(m);
            }
        });
        byId.put(c.id(), c);
        save(c);
        for (ChunkPos pos : free) {
            c.addChunk(pos);
            index.put(pos, c);
            repository.addChunk(c, pos).exceptionally(e -> logError("save chunk of claim " + c.shortId(), e));
        }
        for (Claim.Member m : c.members().values()) {
            repository.saveMember(c, m).exceptionally(e -> logError("save member of claim " + c.shortId(), e));
        }
        return c;
    }

    public ClaimRepository repository() {
        return repository;
    }

    private void save(Claim c) {
        repository.saveClaim(c).exceptionally(e -> logError("save claim " + c.shortId(), e));
    }

    private Void logError(String what, Throwable e) {
        plugin.getLogger().log(Level.SEVERE, "Could not " + what, e);
        return null;
    }
}
