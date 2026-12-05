package dev.nexus.items;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.Placeholders;
import dev.nexus.items.event.ItemAbilityEvent;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.FurnaceSmeltEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Runs custom item abilities and held/worn effects, applies restrictions, refreshes items whose definition changed and
 * keeps custom items out of vanilla recipes and block placing.
 */
public final class ItemService implements Listener {

    /** Why a player may not use an item. */
    public enum Check {
        OK, PERMISSION, WORLD, LEVEL, ORIGIN
    }

    /** What happened when an ability was asked to run. */
    public enum AbilityResult {
        OK, COOLDOWN, RESTRICTED, CANCELLED, FAILED, CHANCE
    }

    private final NexusItems plugin;
    private final NexusAPI nexus;
    /** Effects this plugin gave, per player: type -> amplifier. */
    private final Map<UUID, Map<PotionEffectType, Integer>> given = new HashMap<>();
    private boolean running;
    private boolean warnedOrigins;

    public ItemService(NexusItems plugin, NexusAPI nexus) {
        this.plugin = plugin;
        this.nexus = nexus;
    }

    private ConfigFile cfg() {
        return plugin.settingsFile();
    }

    private ItemFactory factory() {
        return plugin.factory();
    }

    // ---- giving ----

    /** Gives {@code amount} of the item; what doesn't fit is dropped at the player's feet. Returns the amount given. */
    public int give(Player player, ItemStack stack, int amount) {
        int left = amount;
        int max = Math.max(1, stack.getMaxStackSize());
        while (left > 0) {
            int n = Math.min(left, max);
            ItemStack part = stack.asQuantity(n);
            for (ItemStack rest : player.getInventory().addItem(part).values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), rest);
            }
            left -= n;
        }
        return amount;
    }

    // ---- restrictions ----

    public Check check(Player player, CustomItem item) {
        CustomItem.Restrictions r = item.restrictions();
        if (r.isEmpty()) {
            return Check.OK;
        }
        if (!r.permission().isEmpty() && !nexus.permissions().has(player, r.permission())
                && !nexus.permissions().has(player, "nexusitems.bypass.restrictions")) {
            return Check.PERMISSION;
        }
        if (nexus.permissions().has(player, "nexusitems.bypass.restrictions")) {
            return Check.OK;
        }
        if (!r.worlds().isEmpty() && !r.worlds().contains(player.getWorld().getName())) {
            return Check.WORLD;
        }
        if (r.minLevel() > 0 && player.getLevel() < r.minLevel()) {
            return Check.LEVEL;
        }
        if (!r.origins().isEmpty()) {
            String origin = nexus.placeholders().resolve(player, "origins_id");
            if (origin == null) {
                if (!warnedOrigins) {
                    warnedOrigins = true;
                    plugin.getLogger().warning("Some items are limited to origins, but NexusOrigins is not installed; that limit is ignored.");
                }
                return Check.OK;
            }
            if (!r.origins().contains(origin.toLowerCase(java.util.Locale.ROOT))) {
                return Check.ORIGIN;
            }
        }
        return Check.OK;
    }

    private void tellRestricted(Player player, CustomItem item, Check check) {
        CustomItem.Restrictions r = item.restrictions();
        plugin.messages().send(player, "restricted." + check.name().toLowerCase(java.util.Locale.ROOT),
                Placeholders.create().parsed("item", item.name()).add("level", r.minLevel())
                        .add("origins", ItemFactory.pretty(String.join(", ", new java.util.TreeSet<>(r.origins())))));
    }

    // ---- abilities ----

    public static String cooldownKey(CustomItem item, CustomItem.ItemAbility a) {
        return "nexusitems:" + item.id() + ":" + a.id();
    }

    public long cooldown(Player player, CustomItem item, CustomItem.ItemAbility a) {
        return nexus.cooldowns().remaining(player.getUniqueId(), cooldownKey(item, a));
    }

    /** Runs every ability of the item with that trigger; {@code loud} tells the player about cooldowns and limits. */
    void trigger(Player player, ItemStack stack, CustomItem.Trigger trigger, LivingEntity target, boolean loud) {
        CustomItem item = factory().itemOf(stack);
        if (item == null) {
            return;
        }
        for (CustomItem.ItemAbility a : item.abilities()) {
            if (a.trigger() == trigger) {
                use(player, item, a, target, loud);
            }
        }
    }

    public AbilityResult use(Player player, CustomItem item, CustomItem.ItemAbility a, LivingEntity target, boolean loud) {
        if (running) {
            return AbilityResult.FAILED; // an ability's own damage must not trigger hit abilities again
        }
        Check check = check(player, item);
        if (check != Check.OK) {
            if (loud) {
                tellRestricted(player, item, check);
            }
            return AbilityResult.RESTRICTED;
        }
        if (cfg().getStringList("disabled-worlds").contains(player.getWorld().getName())) {
            if (loud) {
                plugin.messages().send(player, "ability.disabled-world");
            }
            return AbilityResult.RESTRICTED;
        }
        Placeholders ph = Placeholders.create().parsed("ability", a.name()).parsed("item", item.name());
        long cd = cooldown(player, item, a);
        if (cd > 0) {
            if (loud) {
                plugin.messages().send(player, "ability.cooldown", ph.add("time", nexus.time().formatMillis(cd)));
            }
            return AbilityResult.COOLDOWN;
        }
        if (a.chance() < 100 && ThreadLocalRandom.current().nextDouble(100) >= a.chance()) {
            return AbilityResult.CHANCE;
        }
        if (a.action().unavailable()) {
            if (loud) {
                plugin.messages().send(player, "ability.unavailable", ph);
            }
            return AbilityResult.FAILED;
        }
        ItemAbilityEvent event = new ItemAbilityEvent(player, item, a, target);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return AbilityResult.CANCELLED;
        }
        boolean ok;
        running = true;
        try {
            ok = a.action().run(player, target);
        } finally {
            running = false;
        }
        if (!ok) {
            if (loud) {
                plugin.messages().send(player, "ability.failed", ph);
            }
            return AbilityResult.FAILED;
        }
        if (a.cooldownSeconds() > 0 && !nexus.permissions().has(player, "nexusitems.bypass.cooldown")) {
            nexus.cooldowns().set(player.getUniqueId(), cooldownKey(item, a), a.cooldownSeconds() * 1000L);
        }
        if (loud) {
            plugin.messages().send(player, "ability.used", ph);
        }
        return AbilityResult.OK;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() == Action.PHYSICAL) {
            return;
        }
        ItemStack stack = event.getItem();
        CustomItem item = factory().itemOf(stack);
        if (item == null) {
            return;
        }
        boolean right = event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK;
        boolean sneak = event.getPlayer().isSneaking();
        CustomItem.Trigger trigger = right ? (sneak ? CustomItem.Trigger.SNEAK_RIGHT_CLICK : CustomItem.Trigger.RIGHT_CLICK)
                : (sneak ? CustomItem.Trigger.SNEAK_LEFT_CLICK : CustomItem.Trigger.LEFT_CLICK);
        boolean has = item.abilities().stream().anyMatch(a -> a.trigger() == trigger);
        if (!has) {
            return;
        }
        if (right && event.getAction() == Action.RIGHT_CLICK_BLOCK && !item.canPlace() && item.material().isBlock()) {
            event.setCancelled(true); // the click is the ability, not placing the item
        } else if (right) {
            // The ability replaces the item's own right-click use (throwing an eye or pearl, eating, drinking).
            // Using the clicked block (doors, chests) still works.
            event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        }
        trigger(event.getPlayer(), stack, trigger, null, true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (running || !(event.getDamager() instanceof Player player) || !(event.getEntity() instanceof LivingEntity target)) {
            return;
        }
        ItemStack stack = player.getInventory().getItemInMainHand();
        CustomItem item = factory().itemOf(stack);
        if (item == null) {
            return;
        }
        Check check = check(player, item);
        if (check != Check.OK) {
            if (cfg().getBoolean("restrictions.block-attacks", true)) {
                event.setCancelled(true);
                tellRestricted(player, item, check);
            }
            return;
        }
        trigger(player, stack, CustomItem.Trigger.HIT, target, false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (killer != null) {
            trigger(killer, killer.getInventory().getItemInMainHand(), CustomItem.Trigger.KILL, null, false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        trigger(event.getPlayer(), event.getPlayer().getInventory().getItemInMainHand(), CustomItem.Trigger.BLOCK_BREAK, null, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        trigger(event.getPlayer(), event.getItem(), CustomItem.Trigger.CONSUME, null, true);
    }

    // ---- protection ----

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        CustomItem item = factory().itemOf(event.getItemInHand());
        if (item != null && !item.canPlace()) {
            event.setCancelled(true); // a placed block would lose its custom item data
        }
    }

    /** Custom items don't count as their base material in vanilla recipes unless {@code vanilla-crafting: true}. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        Recipe recipe = event.getRecipe();
        if (recipe == null || isOwnRecipe(recipe)) {
            return;
        }
        for (ItemStack ingredient : event.getInventory().getMatrix()) {
            CustomItem item = factory().itemOf(ingredient);
            if (item != null && !item.vanillaCrafting()) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSmelt(FurnaceSmeltEvent event) {
        CustomItem item = factory().itemOf(event.getSource());
        if (item != null && !item.vanillaCrafting() && !(event.getRecipe() != null && isOwnRecipe(event.getRecipe()))) {
            event.setCancelled(true);
        }
    }

    private boolean isOwnRecipe(Recipe recipe) {
        return recipe instanceof org.bukkit.Keyed k && k.getKey().getNamespace().equals(plugin.getName().toLowerCase(java.util.Locale.ROOT));
    }

    /** Marks anvil-renamed custom items so refreshes keep the player's name. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onAnvil(PrepareAnvilEvent event) {
        ItemStack result = event.getResult();
        if (result == null || factory().itemOf(result) == null) {
            return;
        }
        String text = event.getView().getRenameText();
        ItemStack first = event.getInventory().getFirstItem();
        if (text == null || text.isBlank() || first == null) {
            return;
        }
        ItemMeta meta = result.getItemMeta();
        meta.getPersistentDataContainer().set(new NamespacedKey(plugin, "renamed"), PersistentDataType.STRING, "1");
        result.setItemMeta(meta);
        event.setResult(result);
    }

    // ---- refresh ----

    /** Updates stale custom items in the inventory to their current definition. Returns how many stacks changed. */
    public int refreshInventory(Player player) {
        if (!cfg().getBoolean("updates.refresh-items", true)) {
            return 0;
        }
        PlayerInventory inv = player.getInventory();
        int changed = 0;
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack s = contents[i];
            CustomItem item = factory().itemOf(s);
            if (item != null && factory().isOutdated(s, item)) {
                inv.setItem(i, factory().refresh(s, item));
                changed++;
            }
        }
        return changed;
    }

    /** Refreshes stale items in a container's slots; returns how many changed. */
    private int refreshContents(org.bukkit.inventory.Inventory inv) {
        int changed = 0;
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack fresh = factory().refreshed(inv.getItem(i));
            if (fresh != null) {
                inv.setItem(i, fresh);
                changed++;
            }
        }
        return changed;
    }

    /** Containers (chests, ender chests, shulker boxes...) are refreshed when a player opens them. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(org.bukkit.event.inventory.InventoryOpenEvent event) {
        if (!cfg().getBoolean("updates.refresh-items", true) || !cfg().getBoolean("updates.refresh-containers", true)
                || event.getInventory().getHolder() instanceof dev.nexus.menus.Menu) {
            return;
        }
        org.bukkit.event.inventory.InventoryType type = event.getInventory().getType();
        if (type == org.bukkit.event.inventory.InventoryType.CHEST || type == org.bukkit.event.inventory.InventoryType.ENDER_CHEST
                || type == org.bukkit.event.inventory.InventoryType.SHULKER_BOX
                || type == org.bukkit.event.inventory.InventoryType.BARREL) {
            refreshContents(event.getInventory());
        }
    }

    /** Dropped stale items are refreshed as they are picked up. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(org.bukkit.event.entity.EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player) || !cfg().getBoolean("updates.refresh-items", true)) {
            return;
        }
        ItemStack fresh = factory().refreshed(event.getItem().getItemStack());
        if (fresh != null) {
            event.getItem().setItemStack(fresh);
        }
    }

    /** Refreshes every online player's stale items (staff command). Returns the stacks changed. */
    public int refreshOnline() {
        int total = 0;
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            total += refreshInventory(p);
            total += refreshContents(p.getEnderChest());
        }
        return total;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        refreshInventory(event.getPlayer());
        if (cfg().getBoolean("updates.refresh-containers", true)) {
            refreshContents(event.getPlayer().getEnderChest());
        }
        plugin.recipes().discover(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent event) {
        Player p = event.getPlayer();
        ItemStack s = p.getInventory().getItem(event.getNewSlot());
        CustomItem item = factory().itemOf(s);
        if (item != null && factory().isOutdated(s, item) && cfg().getBoolean("updates.refresh-items", true)) {
            p.getInventory().setItem(event.getNewSlot(), factory().refresh(s, item));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        clearEffects(event.getPlayer());
        given.remove(event.getPlayer().getUniqueId());
    }

    // ---- held and worn effects ----

    /** Gives the held/worn effects of custom items and removes the ones no longer earned. Runs on a timer. */
    public void tickEffects() {
        long interval = interval();
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            Map<PotionEffectType, Integer> want = new HashMap<>();
            if (p.getGameMode() != GameMode.SPECTATOR && !cfg().getStringList("disabled-worlds").contains(p.getWorld().getName())) {
                collect(p, p.getInventory().getItemInMainHand(), Set.of(CustomItem.Where.MAIN_HAND, CustomItem.Where.HAND), want);
                collect(p, p.getInventory().getItemInOffHand(), Set.of(CustomItem.Where.OFF_HAND, CustomItem.Where.HAND), want);
                for (ItemStack armour : p.getInventory().getArmorContents()) {
                    collect(p, armour, Set.of(CustomItem.Where.WORN), want);
                }
            }
            Map<PotionEffectType, Integer> had = given.getOrDefault(p.getUniqueId(), Map.of());
            for (Map.Entry<PotionEffectType, Integer> e : had.entrySet()) {
                if (!want.containsKey(e.getKey())) {
                    removeOurs(p, e.getKey(), e.getValue());
                }
            }
            for (Map.Entry<PotionEffectType, Integer> e : want.entrySet()) {
                PotionEffect current = p.getPotionEffect(e.getKey());
                if (current != null && (current.getAmplifier() > e.getValue()
                        || current.getAmplifier() == e.getValue() && !current.isAmbient() && current.getDuration() > interval + 40)) {
                    continue; // a stronger or longer effect from elsewhere (a potion, a beacon) wins
                }
                p.addPotionEffect(new PotionEffect(e.getKey(), (int) interval + 40, e.getValue(), true, false, true));
            }
            if (want.isEmpty()) {
                given.remove(p.getUniqueId());
            } else {
                given.put(p.getUniqueId(), want);
            }
        }
    }

    private long interval() {
        return Math.max(5, cfg().getLong("effects.interval-ticks", 20));
    }

    private void collect(Player p, ItemStack stack, Set<CustomItem.Where> places, Map<PotionEffectType, Integer> want) {
        CustomItem item = factory().itemOf(stack);
        if (item == null || item.effects().isEmpty() || check(p, item) != Check.OK) {
            return;
        }
        for (CustomItem.HeldEffect e : item.effects()) {
            if (places.contains(e.where())) {
                want.merge(e.effect(), e.amplifier(), Math::max);
            }
        }
    }

    private void removeOurs(Player p, PotionEffectType type, int amplifier) {
        PotionEffect current = p.getPotionEffect(type);
        if (current != null && current.isAmbient() && current.getAmplifier() == amplifier && current.getDuration() <= interval() + 40) {
            p.removePotionEffect(type);
        }
    }

    public void clearEffects(Player p) {
        Map<PotionEffectType, Integer> had = given.remove(p.getUniqueId());
        if (had != null) {
            had.forEach((type, amp) -> removeOurs(p, type, amp));
        }
    }

    public void shutdown() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            clearEffects(p);
        }
        given.clear();
    }

    /** Custom items in the player's inventory, by id (for placeholders). */
    public Map<String, Integer> counts(Player p) {
        Map<String, Integer> out = new HashMap<>();
        for (ItemStack s : p.getInventory().getContents()) {
            String id = factory().idOf(s);
            if (id != null) {
                out.merge(id, s.getAmount(), Integer::sum);
            }
        }
        return out;
    }
}
