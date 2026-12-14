package dev.nexus.magic;

import dev.nexus.core.message.Placeholders;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;

/** Joins, quits, the wand, spellbooks and scrolls, and keeping summons from dropping loot or turning on their owner. */
public final class MagicListener implements Listener {

    private final NexusMagic plugin;
    private final MagicService service;
    private final NamespacedKey wandKey;

    public MagicListener(NexusMagic plugin, MagicService service) {
        this.plugin = plugin;
        this.service = service;
        this.wandKey = new NamespacedKey(plugin, "wand");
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

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() == Action.PHYSICAL || event.getAction() == Action.LEFT_CLICK_AIR
                || event.getAction() == Action.LEFT_CLICK_BLOCK) {
            return;
        }
        ItemStack item = event.getItem();
        Player p = event.getPlayer();
        String book = service.bookSpell(item);
        if (book != null) {
            event.setCancelled(true);
            readBook(p, item, book);
            return;
        }
        String scroll = service.scrollSpell(item);
        if (scroll != null) {
            event.setCancelled(true);
            useScroll(p, item, scroll);
            return;
        }
        if (!isWand(item)) {
            return;
        }
        event.setCancelled(true);
        if (p.isSneaking()) {
            int next = (service.selected(p.getUniqueId()) + 1) % service.settings().loadoutSlots();
            service.select(p, next);
            String id = service.inSlot(p.getUniqueId(), next);
            SpellDef spell = id == null ? null : service.catalog().get(id);
            plugin.messages().send(p, "slot-selected", Placeholders.create().add("slot", next + 1).parsed("spell", spell == null ? "-" : spell.name()));
            return;
        }
        report(p, service.castSelected(p));
    }

    /** The book is taken first, in this tick; it comes back when the spell was already known or the database refused. */
    private void readBook(Player p, ItemStack item, String spellId) {
        SpellDef spell = service.catalog().get(spellId);
        if (spell == null) {
            plugin.messages().send(p, "learn.unknown");
            return;
        }
        PlayerMagic m = service.data(p.getUniqueId());
        if (m == null || !m.loaded) {
            plugin.messages().send(p, "learn.not_loaded");
            return;
        }
        if (m.knows(spell.id()) || m.learning.contains(spell.id())) {
            plugin.messages().send(p, "learn.already", Placeholders.create().parsed("spell", spell.name()));
            return;
        }
        consumeOne(p);
        service.learn(p, spell.id(), result -> {
            Placeholders ph = Placeholders.create().parsed("spell", spell.name());
            if (result == MagicService.Learn.OK) {
                plugin.messages().send(p, "learn.ok", ph);
                plugin.nexus().sounds().play(p, "success");
            } else {
                service.giveBack(p, service.book(spell));
                plugin.messages().send(p, result == MagicService.Learn.ALREADY ? "learn.already" : "learn.failed", ph);
            }
        });
    }

    private void useScroll(Player p, ItemStack item, String spellId) {
        SpellDef spell = service.catalog().get(spellId);
        if (spell == null) {
            plugin.messages().send(p, "learn.unknown");
            return;
        }
        consumeOne(p);
        MagicService.Cast cast = service.cast(p, spell, true);
        if (cast.result() != MagicService.Result.OK) {
            service.giveBack(p, service.scroll(spell));
        }
        report(p, cast);
    }

    /** Takes one item from the main hand through the inventory, so it works whether or not the event's stack is the live one. */
    private void consumeOne(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.getAmount() > 1) {
            ItemStack rest = hand.clone();
            rest.setAmount(hand.getAmount() - 1);
            p.getInventory().setItemInMainHand(rest);
        } else {
            p.getInventory().setItemInMainHand(null);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSummonDeath(EntityDeathEvent event) {
        if (service.isSummon(event.getEntity())) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent event) {
        if (event.getTarget() instanceof Player p && service.isSummon(event.getEntity())
                && p.getUniqueId().toString().equals(event.getEntity().getPersistentDataContainer().get(new NamespacedKey(plugin, "summoner"), PersistentDataType.STRING))) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onOwnerDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
        service.removeSummons(event.getEntity().getUniqueId());
    }

    public void report(Player p, MagicService.Cast cast) {
        Placeholders ph = Placeholders.create().parsed("spell", cast.spell() == null ? "-" : cast.spell().name())
                .add("time", plugin.nexus().time().formatMillis(Math.max(1000, cast.waitMs()))).add("cost", cast.cost());
        plugin.messages().send(p, "cast." + cast.result().name().toLowerCase(Locale.ROOT), ph);
        plugin.nexus().sounds().play(p, cast.result() == MagicService.Result.OK ? "success" : "error");
    }

    /** Shows the mana bar while the wand is in hand. */
    public void tickBar() {
        if (!service.settings().actionBar()) {
            return;
        }
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (isWand(p.getInventory().getItemInMainHand())) {
                String id = service.inSlot(p.getUniqueId(), service.selected(p.getUniqueId()));
                SpellDef spell = id == null ? null : service.catalog().get(id);
                p.sendActionBar(plugin.messages().get("bar", Placeholders.create().add("mana", (int) service.mana(p.getUniqueId()))
                        .add("max", (int) service.maxMana(p.getUniqueId())).parsed("spell", spell == null ? "-" : spell.name())
                        .add("slot", service.selected(p.getUniqueId()) + 1), p));
            }
        }
    }
}
