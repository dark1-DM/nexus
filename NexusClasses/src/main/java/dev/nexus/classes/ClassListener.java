package dev.nexus.classes;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.NexusProgressEvent;
import org.bukkit.NamespacedKey;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;
import java.util.Map;

/** Joins, quits, XP, melee scaling and the casting inputs: sneak plus swap hands, and the ability focus item. */
public final class ClassListener implements Listener {

    private final NexusClasses plugin;
    private final ClassService service;
    private final NamespacedKey wandKey;

    public ClassListener(NexusClasses plugin, ClassService service) {
        this.plugin = plugin;
        this.service = service;
        this.wandKey = new NamespacedKey(plugin, "focus");
    }

    public ItemStack wand() {
        ItemStack stack = dev.nexus.core.item.ItemBuilder.of(service.settings().wandMaterial())
                .name(service.settings().wandName(), Placeholders.create())
                .lore(plugin.messages().raw("wand-lore"), Placeholders.create()).glow(true).build();
        var meta = stack.getItemMeta();
        meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta);
        return stack;
    }

    private boolean isWand(ItemStack stack) {
        return stack != null && stack.hasItemMeta() && stack.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        service.load(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        service.save(event.getPlayer().getUniqueId());
        service.unload(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onProgress(NexusProgressEvent event) {
        Player p = event.player();
        ClassDef def = service.classOf(p.getUniqueId());
        if (def == null) {
            return;
        }
        if (event.type() == dev.nexus.core.progress.ProgressType.BLOCK_BREAK && event.playerPlaced()) {
            return;
        }
        String type = event.type().name();
        double per = service.settings().xpSources().getOrDefault(type, 0.0);
        if (per <= 0) {
            return;
        }
        Map<String, Double> bonus = service.settings().roleBonus().getOrDefault(def.role(), Map.of());
        double amount = per * Math.max(1, event.amount()) * bonus.getOrDefault(type, 1.0);
        service.addXp(p, amount);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (service.casting() || !(event.getDamager() instanceof Player p)) {
            return;
        }
        ClassDef def = service.classOf(p.getUniqueId());
        if (def == null) {
            return;
        }
        double mult = def.damageMultiplier();
        Material held = p.getInventory().getItemInMainHand().getType();
        if (!def.proficientWith(held)) {
            mult *= def.offWeaponMultiplier();
        }
        mult = Math.min(mult, service.settings().damageMultiplierCap());
        if (Math.abs(mult - 1.0) > 1e-9) {
            event.setDamage(event.getDamage() * mult);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        Player p = event.getPlayer();
        if (!p.isSneaking() || service.classOf(p.getUniqueId()) == null) {
            return;
        }
        event.setCancelled(true);
        report(p, service.cast(p, service.selected(p.getUniqueId())));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() == Action.PHYSICAL || !isWand(event.getItem())) {
            return;
        }
        event.setCancelled(true);
        Player p = event.getPlayer();
        if (service.classOf(p.getUniqueId()) == null) {
            plugin.messages().send(p, "cast.no_class");
            return;
        }
        if (p.isSneaking()) {
            int next = (service.selected(p.getUniqueId()) + 1) % service.settings().loadoutSlots();
            service.select(p, next);
            ClassDef.AbilityDef a = service.inSlot(p.getUniqueId(), next);
            plugin.messages().send(p, "slot-selected", Placeholders.create().add("slot", next + 1).parsed("ability", a == null ? "-" : a.name()));
            return;
        }
        report(p, service.cast(p, service.selected(p.getUniqueId())));
    }

    /** Tells the player what a cast did. */
    public void report(Player p, ClassService.Cast cast) {
        Placeholders ph = Placeholders.create().parsed("ability", cast.ability() == null ? "-" : cast.ability().name())
                .add("time", plugin.nexus().time().formatMillis(Math.max(1000, cast.waitMs())))
                .add("level", cast.ability() == null ? 0 : cast.ability().unlockLevel());
        plugin.messages().send(p, "cast." + cast.result().name().toLowerCase(Locale.ROOT), ph);
        plugin.nexus().sounds().play(p, cast.result() == ClassService.Result.OK ? "success" : "error");
    }
}
