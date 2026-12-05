package dev.nexus.cosmetics;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.cosmetics.event.CosmeticEquipEvent;
import dev.nexus.cosmetics.event.CosmeticUnlockEvent;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Who owns and wears what, and the game events that play one-shot cosmetics. State is loaded off the main thread
 * when a player joins and kept in memory while they are online; changes are written straight away (asynchronously).
 */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class CosmeticService implements Listener {

    /** Result of trying to put a cosmetic on. */
    public enum EquipResult { OK, NOT_OWNED, TYPE_DENIED, DISABLED_WORLD, CANCELLED, NOT_LOADED }

    /** Result of a purchase. */
    public enum BuyResult { BOUGHT, ALREADY_OWNED, NOT_FOR_SALE, NOT_ENOUGH_MONEY, ECONOMY_UNAVAILABLE, FAILED }

    static final String DATA = "cosmetics";

    private final NexusCosmetics plugin;
    private final NexusAPI nexus;
    private final CosmeticRepository repository;
    private final Map<UUID, PlayerState> states = new java.util.concurrent.ConcurrentHashMap<>();

    CosmeticService(NexusCosmetics plugin, NexusAPI nexus, CosmeticRepository repository) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repository = repository;
    }

    CosmeticRepository repository() {
        return repository;
    }

    PlayerState state(UUID uuid) {
        return states.get(uuid);
    }

    public boolean isLoaded(Player player) {
        return states.containsKey(player.getUniqueId());
    }

    // ------------------------------------------------------------------ loading

    /** Loads unlocks and choices, then starts the pet and plays the join effect. */
    public CompletableFuture<Void> load(Player player, boolean joined) {
        UUID uuid = player.getUniqueId();
        CompletableFuture<Set<String>> owned = repository.owned(uuid);
        CompletableFuture<Map<String, String>> data = nexus.players().getAllData(uuid, DATA);
        CompletableFuture<Void> done = new CompletableFuture<>();
        owned.thenCombine(data, (o, d) -> new Object[]{o, d}).whenComplete((pair, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        plugin.getLogger().warning("Could not load the cosmetics of " + player.getName() + ": " + error.getMessage());
                        done.complete(null);
                        return;
                    }
                    if (!player.isOnline()) {
                        done.complete(null);
                        return;
                    }
                    @SuppressWarnings("unchecked") Set<String> o = (Set<String>) pair[0];
                    @SuppressWarnings("unchecked") Map<String, String> d = (Map<String, String>) pair[1];
                    PlayerState state = new PlayerState();
                    state.unlocked.addAll(o);
                    for (CosmeticType t : CosmeticType.values()) {
                        String id = d.get("equipped." + t.id());
                        if (id != null && !id.isBlank()) {
                            state.equipped.put(t, id);
                        }
                    }
                    state.hideOthers = "true".equals(d.get("hide-others"));
                    String off = d.get("off-worlds");
                    if (off != null && !off.isBlank()) {
                        for (String w : off.split(",")) {
                            state.offWorlds.add(w.trim().toLowerCase(java.util.Locale.ROOT));
                        }
                    }
                    state.lastLocation = player.getLocation();
                    states.put(uuid, state);
                    if (state.hideOthers) {
                        plugin.pets().refreshVisibility(player, true);
                    }
                    Cosmetic pet = active(player, CosmeticType.PET);
                    if (pet != null) {
                        plugin.pets().spawn(player, pet);
                    }
                    if (joined) {
                        Cosmetic join = active(player, CosmeticType.JOIN);
                        if (join != null && showsCosmetics(player)) {
                            plugin.engine().play(uuid, join.effect(), player.getLocation(), null);
                        }
                    }
                    done.complete(null);
                }));
        return done;
    }

    void unload(UUID uuid) {
        states.remove(uuid);
        plugin.pets().remove(uuid);
    }

    // ------------------------------------------------------------------ ownership

    /** True when the player owns the cosmetic: free, through its permission (or the wildcard) or unlocked. */
    public boolean owns(Player player, Cosmetic c) {
        if (c.unlock() == Cosmetic.Unlock.FREE) {
            return true;
        }
        if (nexus.permissions().has(player, c.permission()) || nexus.permissions().has(player, "nexuscosmetics.cosmetic.*")) {
            return true;
        }
        PlayerState s = states.get(player.getUniqueId());
        return s != null && s.unlocked.contains(c.id());
    }

    /** Players may use every type unless {@code nexuscosmetics.type.<type>} (or {@code .type.*}) is set to false. */
    public boolean typeAllowed(Player player, CosmeticType type) {
        String node = nexus.permissions().resolve("nexuscosmetics.type." + type.id());
        if (player.isPermissionSet(node)) {
            return player.hasPermission(node);
        }
        String all = nexus.permissions().resolve("nexuscosmetics.type.*");
        return !player.isPermissionSet(all) || player.hasPermission(all);
    }

    public int ownedCount(Player player) {
        int n = 0;
        for (Cosmetic c : plugin.catalog().all()) {
            if (owns(player, c)) {
                n++;
            }
        }
        return n;
    }

    public int ownedCount(Player player, CosmeticType type) {
        int n = 0;
        for (Cosmetic c : plugin.catalog().of(type)) {
            if (owns(player, c)) {
                n++;
            }
        }
        return n;
    }

    /** The cosmetic the player chose for a type (even when it is not shown right now), or null. */
    public Cosmetic equipped(Player player, CosmeticType type) {
        PlayerState s = states.get(player.getUniqueId());
        return s == null ? null : plugin.catalog().get(s.equipped.get(type));
    }

    /** The cosmetic that is actually in use: equipped, still in the catalog, owned and the type allowed. */
    public Cosmetic active(Player player, CosmeticType type) {
        Cosmetic c = equipped(player, type);
        return c != null && c.type() == type && owns(player, c) && typeAllowed(player, type) ? c : null;
    }

    /** False in disabled worlds and (with engine.hide-when-invisible) for invisible, vanished or spectating players. */
    public boolean showsCosmetics(Player player) {
        if (plugin.settingsFile().getStringList("engine.disabled-worlds").contains(player.getWorld().getName())
                || isOffHere(player)) {
            return false;
        }
        if (!plugin.settingsFile().getBoolean("engine.hide-when-invisible", true)) {
            return true;
        }
        if (player.getGameMode() == GameMode.SPECTATOR || player.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
            return false;
        }
        for (MetadataValue v : player.getMetadata("vanished")) {
            if (v.asBoolean()) {
                return false;
            }
        }
        return true;
    }

    /** True when the player turned their own cosmetics off in the world they are in. */
    public boolean isOffHere(Player player) {
        PlayerState s = states.get(player.getUniqueId());
        return s != null && s.offWorlds.contains(player.getWorld().getName().toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * Switches the player's own cosmetics on or off for the world they are in (stored per player). Returns true
     * when they are now off here.
     */
    public boolean toggleWorld(Player player) {
        PlayerState s = states.get(player.getUniqueId());
        if (s == null) {
            return false;
        }
        String world = player.getWorld().getName().toLowerCase(java.util.Locale.ROOT);
        if (!s.offWorlds.remove(world)) {
            s.offWorlds.add(world);
        }
        save(player.getUniqueId(), "off-worlds", String.join(",", new java.util.TreeSet<>(s.offWorlds)));
        return s.offWorlds.contains(world);
    }

    /** Previews everything the player has equipped, one after the other effects at once. Returns how many play. */
    public int previewEquipped(Player viewer) {
        int shown = 0;
        for (CosmeticType t : CosmeticType.values()) {
            Cosmetic c = active(viewer, t);
            if (c != null && preview(viewer, c)) {
                shown++;
            }
        }
        return shown;
    }

    public boolean hidesOthers(Player player) {
        PlayerState s = states.get(player.getUniqueId());
        return s != null && s.hideOthers;
    }

    // ------------------------------------------------------------------ changes

    public EquipResult equip(Player player, Cosmetic c) {
        PlayerState s = states.get(player.getUniqueId());
        if (s == null) {
            return EquipResult.NOT_LOADED;
        }
        if (plugin.settingsFile().getStringList("engine.disabled-worlds").contains(player.getWorld().getName())) {
            return EquipResult.DISABLED_WORLD;
        }
        if (!typeAllowed(player, c.type())) {
            return EquipResult.TYPE_DENIED;
        }
        if (!owns(player, c)) {
            return EquipResult.NOT_OWNED;
        }
        CosmeticEquipEvent event = new CosmeticEquipEvent(player, c);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return EquipResult.CANCELLED;
        }
        s.equipped.put(c.type(), c.id());
        save(player.getUniqueId(), "equipped." + c.type().id(), c.id());
        if (c.type() == CosmeticType.PET) {
            plugin.pets().spawn(player, c);
        }
        return EquipResult.OK;
    }

    /** Takes off the cosmetic of a type. Returns what was worn, or null. */
    public Cosmetic unequip(Player player, CosmeticType type) {
        PlayerState s = states.get(player.getUniqueId());
        if (s == null) {
            return null;
        }
        String id = s.equipped.remove(type);
        if (id == null) {
            return null;
        }
        nexus.players().removeData(player.getUniqueId(), DATA, "equipped." + type.id());
        if (type == CosmeticType.PET) {
            plugin.pets().remove(player.getUniqueId());
        }
        Cosmetic c = plugin.catalog().get(id);
        return c != null ? c : new Cosmetic(id, type, id, org.bukkit.Material.BARRIER, List.of(), "common",
                Cosmetic.Unlock.PERMISSION, 0, "", null, null);
    }

    public int unequipAll(Player player) {
        int n = 0;
        for (CosmeticType t : CosmeticType.values()) {
            if (unequip(player, t) != null) {
                n++;
            }
        }
        return n;
    }

    /** Switches "hide other players' cosmetics" and returns the new value. */
    public boolean toggleHide(Player player) {
        PlayerState s = states.get(player.getUniqueId());
        if (s == null) {
            return false;
        }
        s.hideOthers = !s.hideOthers;
        save(player.getUniqueId(), "hide-others", String.valueOf(s.hideOthers));
        plugin.pets().refreshVisibility(player, s.hideOthers);
        return s.hideOthers;
    }

    private void save(UUID uuid, String key, String value) {
        nexus.players().setData(uuid, DATA, key, value).exceptionally(e -> {
            plugin.getLogger().warning("Could not save cosmetic choice " + key + ": " + e.getMessage());
            return null;
        });
    }

    /**
     * Buys a cosmetic: the money is taken on the main thread, then the unlock is stored; if that fails the money goes
     * back. A bought cosmetic is equipped straight away.
     */
    public CompletableFuture<BuyResult> buy(Player player, Cosmetic c) {
        if (owns(player, c)) {
            return CompletableFuture.completedFuture(BuyResult.ALREADY_OWNED);
        }
        if (!c.buyable()) {
            return CompletableFuture.completedFuture(BuyResult.NOT_FOR_SALE);
        }
        if (!nexus.economy().isAvailable()) {
            return CompletableFuture.completedFuture(BuyResult.ECONOMY_UNAVAILABLE);
        }
        if (!nexus.economy().has(player, c.price())) {
            return CompletableFuture.completedFuture(BuyResult.NOT_ENOUGH_MONEY);
        }
        EconomyResult paid = nexus.economy().withdraw(player, c.price());
        if (!paid.success()) {
            return CompletableFuture.completedFuture(BuyResult.NOT_ENOUGH_MONEY);
        }
        UUID uuid = player.getUniqueId();
        CompletableFuture<BuyResult> result = new CompletableFuture<>();
        repository.add(uuid, c.id(), "purchase").whenComplete((added, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (error != null || !Boolean.TRUE.equals(added)) {
                        OfflinePlayer refund = plugin.getServer().getOfflinePlayer(uuid);
                        EconomyResult back = nexus.economy().deposit(refund, c.price());
                        if (!back.success()) {
                            plugin.getLogger().severe("Could not refund " + nexus.economy().format(c.price()) + " to "
                                    + player.getName() + " after a failed cosmetic purchase (" + c.id() + ").");
                        }
                        if (error != null) {
                            plugin.getLogger().warning("Could not store the purchase of " + c.id() + " by " + player.getName()
                                    + "; the money was returned: " + error.getMessage());
                        }
                        result.complete(error != null ? BuyResult.FAILED : BuyResult.ALREADY_OWNED);
                        return;
                    }
                    PlayerState s = states.get(uuid);
                    if (s != null) {
                        s.unlocked.add(c.id());
                    }
                    nexus.audit().record(uuid, player.getName(), plugin.getName(), "cosmetic.buy", c.id(),
                            nexus.economy().format(c.price()));
                    plugin.getServer().getPluginManager().callEvent(new CosmeticUnlockEvent(uuid, c, "purchase"));
                    if (player.isOnline()) {
                        equip(player, c);
                    }
                    result.complete(BuyResult.BOUGHT);
                }));
        return result;
    }

    /** Stores an unlock for any player (online or not). Completes on the main thread with false if they had it. */
    public CompletableFuture<Boolean> give(UUID uuid, Cosmetic c, String source) {
        CompletableFuture<Boolean> out = new CompletableFuture<>();
        repository.add(uuid, c.id(), source).whenComplete((added, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        out.completeExceptionally(error);
                        return;
                    }
                    if (Boolean.TRUE.equals(added)) {
                        PlayerState s = states.get(uuid);
                        if (s != null) {
                            s.unlocked.add(c.id());
                        }
                        plugin.getServer().getPluginManager().callEvent(new CosmeticUnlockEvent(uuid, c, source));
                    }
                    out.complete(Boolean.TRUE.equals(added));
                }));
        return out;
    }

    /** Removes a stored unlock (not a permission). Takes the cosmetic off when the player no longer owns it. */
    public CompletableFuture<Boolean> take(UUID uuid, Cosmetic c) {
        CompletableFuture<Boolean> out = new CompletableFuture<>();
        repository.remove(uuid, c.id()).whenComplete((removed, error) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (error != null) {
                        out.completeExceptionally(error);
                        return;
                    }
                    PlayerState s = states.get(uuid);
                    if (s != null) {
                        s.unlocked.remove(c.id());
                        Player p = plugin.getServer().getPlayer(uuid);
                        if (p != null && c.id().equals(s.equipped.get(c.type())) && !owns(p, c)) {
                            unequip(p, c.type());
                        }
                    }
                    out.complete(Boolean.TRUE.equals(removed));
                }));
        return out;
    }

    // ------------------------------------------------------------------ one-shot effects

    /** Plays the player's victory effect (respecting victory.cooldown-seconds). Returns false when nothing played. */
    public boolean victory(Player player, boolean ignoreCooldown) {
        PlayerState s = states.get(player.getUniqueId());
        Cosmetic c = active(player, CosmeticType.VICTORY);
        if (s == null || c == null || !showsCosmetics(player)) {
            return false;
        }
        long now = System.currentTimeMillis();
        long cooldown = plugin.settingsFile().getLong("victory.cooldown-seconds", 5) * 1000L;
        if (!ignoreCooldown && now - s.lastVictoryMillis < cooldown) {
            return false;
        }
        s.lastVictoryMillis = now;
        plugin.engine().play(player.getUniqueId(), c.effect(), player.getLocation(), null);
        return true;
    }

    /** Plays the killer's kill effect where {@code victim} died. */
    boolean kill(Player killer, Location where) {
        Cosmetic c = active(killer, CosmeticType.KILL);
        if (c == null || !showsCosmetics(killer)) {
            return false;
        }
        plugin.engine().play(killer.getUniqueId(), c.effect(), where, null);
        return true;
    }

    /** Previews a cosmetic for the viewer only. Returns false while another preview runs. */
    public boolean preview(Player viewer, Cosmetic c) {
        int ticks = Math.max(1, plugin.settingsFile().getInt("preview.seconds", 6)) * 20;
        if (plugin.engine().previewing(viewer)) {
            return false;
        }
        switch (c.type()) {
            case PARTICLE, TRAIL -> plugin.engine().preview(viewer, c, ticks);
            case PET -> plugin.pets().preview(viewer, c, ticks);
            default -> {
                Location front = viewer.getLocation().add(viewer.getLocation().getDirection().setY(0).normalize().multiply(2.5));
                front.setYaw(viewer.getLocation().getYaw() + 180);
                plugin.engine().play(viewer.getUniqueId(), c.effect(), front, viewer);
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ listeners

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        load(event.getPlayer(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        unload(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent event) {
        LivingEntity victim = event.getEntity();
        Player killer = victim.getKiller();
        if (killer == null || killer.equals(victim) || plugin.pets().isPet(victim)) {
            return;
        }
        boolean pvp = victim instanceof Player;
        if (pvp || plugin.settingsFile().getBoolean("kill.include-mobs", false)) {
            kill(killer, victim.getLocation());
        }
        if (pvp && plugin.settingsFile().getBoolean("victory.triggers.pvp-kill", true)) {
            victory(killer, false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAdvancement(PlayerAdvancementDoneEvent event) {
        if (!plugin.settingsFile().getBoolean("victory.triggers.advancement", false)) {
            return;
        }
        var display = event.getAdvancement().getDisplay();
        if (display != null && display.doesAnnounceToChat()
                && display.frame() != io.papermc.paper.advancement.AdvancementDisplay.Frame.TASK) {
            victory(event.getPlayer(), false);
        }
    }

    /** Cosmetic fireworks never hurt anyone. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onFireworkDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Firework fw
                && fw.getPersistentDataContainer().has(plugin.engine().fireworkKey(), PersistentDataType.BYTE)) {
            event.setCancelled(true);
        }
    }
}
