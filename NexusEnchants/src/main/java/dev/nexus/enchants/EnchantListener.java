package dev.nexus.enchants;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Runs the effects of custom enchantments. Every hook reads the enchantments of one item with a single lookup. */
public final class EnchantListener implements Listener {

    private final NexusEnchants plugin;
    private final EnchantService service;
    /** Source material of a smelting recipe to its result, built once on first use. */
    private Map<Material, ItemStack> smelts;
    private boolean reflecting;

    public EnchantListener(NexusEnchants plugin, EnchantService service) {
        this.plugin = plugin;
        this.service = service;
    }

    private ConfigFile cfg() {
        return plugin.settingsFile();
    }

    private boolean disabledIn(Entity e) {
        return cfg().getStringList("disabled-worlds").contains(e.getWorld().getName());
    }

    // ---- melee ----

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (reflecting || disabledIn(event.getEntity())) {
            return;
        }
        if (event.getDamager() instanceof Player attacker && event.getEntity() instanceof LivingEntity target) {
            ItemStack weapon = attacker.getInventory().getItemInMainHand();
            for (Map.Entry<String, Integer> e : service.enchantsOf(weapon).entrySet()) {
                EnchantDef def = service.catalog().get(e.getKey());
                if (def == null || !attacker.hasPermission("nexusenchants.use")) {
                    continue;
                }
                double v = def.value(e.getValue());
                if (def.effect() == EnchantEffect.LIFESTEAL) {
                    double cap = cfg().getDouble("caps.lifesteal-per-hit", 4);
                    heal(attacker, Math.min(cap, event.getFinalDamage() * v));
                } else if (def.effect() == EnchantEffect.VENOM && ThreadLocalRandom.current().nextDouble(100) < v) {
                    target.addPotionEffect(new PotionEffect(PotionEffectType.POISON, def.seconds() * 20, 0, false, true, true));
                }
            }
        }
        if (event.getEntity() instanceof Player victim && event.getDamager() instanceof LivingEntity attacker && !attacker.equals(victim)) {
            double fraction = 0;
            for (ItemStack piece : victim.getInventory().getArmorContents()) {
                for (Map.Entry<String, Integer> e : service.enchantsOf(piece).entrySet()) {
                    EnchantDef def = service.catalog().get(e.getKey());
                    if (def != null && def.effect() == EnchantEffect.REFLECT) {
                        fraction += def.value(e.getValue());
                    }
                }
            }
            fraction = Math.min(fraction, cfg().getDouble("caps.reflect-fraction", 0.5));
            if (fraction > 0 && victim.hasPermission("nexusenchants.use")) {
                reflecting = true;
                try {
                    attacker.damage(event.getFinalDamage() * fraction, victim);
                } finally {
                    reflecting = false;
                }
            }
        }
    }

    private static void heal(Player player, double amount) {
        if (amount <= 0) {
            return;
        }
        AttributeInstance max = player.getAttribute(Attribute.MAX_HEALTH);
        double limit = max == null ? 20 : max.getValue();
        player.setHealth(Math.min(limit, player.getHealth() + amount));
    }

    // ---- experience ----

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onKill(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (killer == null || event.getDroppedExp() <= 0) {
            return;
        }
        double bonus = scholarBonus(killer.getInventory().getItemInMainHand());
        if (bonus > 0) {
            event.setDroppedExp((int) Math.round(event.getDroppedExp() * (1 + bonus / 100.0)));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (event.getExpToDrop() <= 0) {
            return;
        }
        double bonus = scholarBonus(event.getPlayer().getInventory().getItemInMainHand());
        if (bonus > 0) {
            event.setExpToDrop((int) Math.round(event.getExpToDrop() * (1 + bonus / 100.0)));
        }
    }

    private double scholarBonus(ItemStack tool) {
        double sum = 0;
        for (Map.Entry<String, Integer> e : service.enchantsOf(tool).entrySet()) {
            EnchantDef def = service.catalog().get(e.getKey());
            if (def != null && def.effect() == EnchantEffect.SCHOLAR) {
                sum += def.value(e.getValue());
            }
        }
        return Math.min(sum, cfg().getDouble("caps.scholar-percent", 200));
    }

    // ---- drops ----

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrops(BlockDropItemEvent event) {
        Player player = event.getPlayer();
        ItemStack tool = player.getInventory().getItemInMainHand();
        Map<String, Integer> have = service.enchantsOf(tool);
        if (have.isEmpty() || event.getItems().isEmpty() || disabledIn(player)) {
            return;
        }
        boolean magnet = false;
        double smelt = -1;
        for (Map.Entry<String, Integer> e : have.entrySet()) {
            EnchantDef def = service.catalog().get(e.getKey());
            if (def == null) {
                continue;
            }
            if (def.effect() == EnchantEffect.MAGNET) {
                magnet = true;
            } else if (def.effect() == EnchantEffect.SMELTER) {
                smelt = Math.max(smelt, def.value(e.getValue()));
            }
        }
        if (smelt >= 0 && ThreadLocalRandom.current().nextDouble(100) < smelt) {
            for (org.bukkit.entity.Item drop : event.getItems()) {
                ItemStack result = smeltResult(drop.getItemStack());
                if (result != null) {
                    drop.setItemStack(result);
                }
            }
        }
        if (magnet) {
            Iterator<org.bukkit.entity.Item> it = event.getItems().iterator();
            while (it.hasNext()) {
                org.bukkit.entity.Item drop = it.next();
                Map<Integer, ItemStack> left = player.getInventory().addItem(drop.getItemStack());
                if (left.isEmpty()) {
                    it.remove();
                } else {
                    drop.setItemStack(left.values().iterator().next());
                }
            }
        }
    }

    private ItemStack smeltResult(ItemStack stack) {
        if (!cfg().getStringList("smelter.sources").contains(stack.getType().name())) {
            return null;
        }
        if (smelts == null) {
            smelts = new EnumMap<>(Material.class);
            Iterator<Recipe> recipes = plugin.getServer().recipeIterator();
            while (recipes.hasNext()) {
                if (recipes.next() instanceof FurnaceRecipe fr && fr.getInputChoice() instanceof RecipeChoice.MaterialChoice choice) {
                    for (Material m : choice.getChoices()) {
                        smelts.putIfAbsent(m, fr.getResult());
                    }
                }
            }
        }
        ItemStack base = smelts.get(stack.getType());
        if (base == null) {
            return null;
        }
        ItemStack out = base.clone();
        out.setAmount(Math.min(out.getMaxStackSize(), stack.getAmount() * Math.max(1, base.getAmount())));
        return out;
    }

    // ---- anvil, grindstone, enchanting table ----

    @EventHandler(priority = EventPriority.HIGH)
    public void onAnvil(PrepareAnvilEvent event) {
        ItemStack first = event.getInventory().getFirstItem();
        ItemStack second = event.getInventory().getSecondItem();
        EnchantService.AnvilPlan plan = service.anvil(first, second);
        if (plan == null) {
            return;
        }
        ItemStack result = plan.result();
        String rename = event.getView().getRenameText();
        if (rename != null && !rename.isBlank() && service.bookInfo(result).isEmpty() && rename.length() <= 50) {
            var meta = result.getItemMeta();
            meta.displayName(net.kyori.adventure.text.Component.text(rename));
            result.setItemMeta(meta);
        }
        event.setResult(result);
        event.getView().setRepairCost(plan.cost());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onGrindstone(PrepareGrindstoneEvent event) {
        if (!cfg().getBoolean("grindstone.strip", true)) {
            return;
        }
        ItemStack upper = event.getInventory().getUpperItem();
        ItemStack lower = event.getInventory().getLowerItem();
        ItemStack source = upper != null && !service.enchantsOf(upper).isEmpty() ? upper
                : lower != null && !service.enchantsOf(lower).isEmpty() ? lower : null;
        if (source == null) {
            return;
        }
        ItemStack result = event.getResult() == null ? source.clone() : event.getResult().clone();
        service.clear(result);
        var meta = result.getItemMeta();
        meta.setEnchantmentGlintOverride(null);
        result.setItemMeta(meta);
        event.setResult(result);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTable(EnchantItemEvent event) {
        List<Double> chances = cfg().raw().getDoubleList("table.chance");
        int button = event.whichButton();
        if (button < 0 || button >= chances.size() || ThreadLocalRandom.current().nextDouble() >= chances.get(button)) {
            return;
        }
        ItemStack item = event.getItem();
        List<EnchantDef> pool = new ArrayList<>();
        int total = 0;
        Map<String, Integer> have = service.enchantsOf(item);
        for (EnchantDef def : service.catalog().all()) {
            if (def.weight() > 0 && def.fits(item.getType()) && !have.containsKey(def.id()) && !service.conflicts(def, have)) {
                pool.add(def);
                total += def.weight();
            }
        }
        if (pool.isEmpty() || have.size() >= service.perItemLimit()) {
            return;
        }
        int roll = ThreadLocalRandom.current().nextInt(total);
        for (EnchantDef def : pool) {
            roll -= def.weight();
            if (roll < 0) {
                int level = Math.min(def.maxLevel(), 1 + ThreadLocalRandom.current().nextInt(button + 1));
                service.apply(item, def.id(), level, false);
                return;
            }
        }
    }

    // ---- worn effects ----

    /** Timer: refreshes short potion effects for worn enchantments (they run out by themselves after unequipping). */
    public void tickWorn() {
        int ticks = Math.max(40, cfg().getInt("worn.effect-ticks", 100));
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (disabledIn(p) || !p.hasPermission("nexusenchants.use")) {
                continue;
            }
            for (ItemStack piece : p.getInventory().getArmorContents()) {
                for (Map.Entry<String, Integer> e : service.enchantsOf(piece).entrySet()) {
                    EnchantDef def = service.catalog().get(e.getKey());
                    if (def == null || !def.worn()) {
                        continue;
                    }
                    PotionEffectType type = def.effect() == EnchantEffect.SWIFT ? PotionEffectType.SPEED : PotionEffectType.NIGHT_VISION;
                    int amp = def.effect() == EnchantEffect.SWIFT ? Math.max(0, (int) def.value(e.getValue()) - 1) : 0;
                    PotionEffect now = p.getPotionEffect(type);
                    if (now == null || now.getAmplifier() <= amp) {
                        p.addPotionEffect(new PotionEffect(type, def.effect() == EnchantEffect.SIGHT ? Math.max(ticks, 260) : ticks, amp, true, false, false));
                    }
                }
            }
        }
    }
}
