package dev.nexus.pets.event;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.pets.NexusPets;
import dev.nexus.pets.PetData;
import dev.nexus.pets.PetService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.Projectile;
import org.bukkit.event.world.EntitiesLoadEvent;

import java.util.UUID;

public final class PetListener implements Listener {

    private final NexusPets plugin;
    private final PetService service;

    public PetListener(NexusPets plugin, PetService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        service.load(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        service.unload(e.getPlayer().getUniqueId(), true);
    }

    @EventHandler
    public void onDeath(org.bukkit.event.entity.PlayerDeathEvent e) {
        // the pet stays "active" in the database so it comes back after the respawn
        service.dismiss(e.getEntity().getUniqueId(), false);
        service.clearPassives(e.getEntity());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        var a = service.account(p.getUniqueId());
        if (a != null && a.loaded() && a.activeId() > 0) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) {
                    service.pet(p.getUniqueId(), a.activeId()).ifPresent(pet -> service.summon(p, pet));
                }
            }, 10L);
        }
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        if (service.active(p.getUniqueId()).isPresent()) {
            PetData pet = service.active(p.getUniqueId()).get();
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline() && service.summon(p, pet) != PetService.Result.OK) {
                    service.dismiss(p.getUniqueId(), false);
                }
            }, 5L);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onProgress(NexusProgressEvent e) {
        Player p = e.player();
        var pet = service.active(p.getUniqueId());
        if (pet.isEmpty()) {
            return;
        }
        double per = service.settings().xpSources().getOrDefault(e.type().name(), 0.0);
        if (per > 0) {
            service.addXp(p, pet.get(), per * Math.max(1, e.amount()), true);
        }
    }

    /** Nothing hurts a pet except hostile mobs, and even they only send it home. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPetDamaged(EntityDamageEvent e) {
        Entity victim = e.getEntity();
        UUID owner = service.ownerOf(victim);
        if (owner == null) {
            if (service.isPetEntity(victim)) {
                e.setCancelled(true); // a stray from a crash: invulnerable until the purge removes it
            }
            return;
        }
        Entity damager = e instanceof EntityDamageByEntityEvent be ? be.getDamager() : null;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Entity s) {
            damager = s;
        }
        boolean mob = damager instanceof Mob && !service.isPetEntity(damager) && !(damager instanceof Player);
        if (!mob) {
            e.setCancelled(true);
            return;
        }
        var out = service.outOf(owner);
        var living = (org.bukkit.entity.LivingEntity) victim;
        if (out != null && e.getFinalDamage() >= living.getHealth()) {
            e.setCancelled(true);
            Player p = Bukkit.getPlayer(owner);
            if (p != null) {
                service.down(p, out);
            }
            return;
        }
        service.markDamaged(owner);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTarget(EntityTargetEvent e) {
        if (service.isPetEntity(e.getEntity()) && e.getTarget() instanceof Player) {
            e.setCancelled(true);
            e.setTarget(null);
        }
    }

    @EventHandler
    public void onTargetPet(EntityTargetLivingEntityEvent e) {
        // hostile mobs go for the pet only when it is already fighting them; ignore it otherwise
        if (e.getTarget() != null && service.ownerOf(e.getTarget()) != null && !(e.getEntity() instanceof Player)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCombust(EntityCombustEvent e) {
        if (service.isPetEntity(e.getEntity())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onPetDeath(EntityDeathEvent e) {
        if (service.isPetEntity(e.getEntity())) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteractPet(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !service.isPetEntity(e.getRightClicked())) {
            return;
        }
        e.setCancelled(true);
        Player p = e.getPlayer();
        UUID owner = service.ownerOf(e.getRightClicked());
        if (owner == null || !owner.equals(p.getUniqueId())) {
            plugin.messages().send(p, "not-your-pet");
            return;
        }
        PetData pet = service.active(owner).orElse(null);
        if (pet == null) {
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!hand.getType().isAir() && service.catalog().get(pet.species) != null && service.catalog().get(pet.species).foods().contains(hand.getType())) {
            long r = service.feed(p, pet, hand);
            if (r > 0) {
                plugin.messages().send(p, "feed.wait", Placeholders.of("seconds", (r + 999) / 1000));
            } else if (r == 0) {
                plugin.messages().send(p, "feed.ok", Placeholders.create().add("name", pet.name).add("happiness", pet.happiness));
            }
            return;
        }
        new dev.nexus.pets.menu.PetMenu(plugin, pet).open(p);
    }

    @EventHandler(ignoreCancelled = false)
    public void onEgg(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK)) {
            return;
        }
        String[] egg = service.eggOf(e.getItem());
        if (egg == null || egg.length < 2) {
            return;
        }
        e.setCancelled(true);
        Player p = e.getPlayer();
        int level;
        try {
            level = Integer.parseInt(egg[1]);
        } catch (NumberFormatException ex) {
            return;
        }
        ItemStack item = e.getItem();
        // the egg is taken first; it is handed back if the pet cannot be stored
        item.setAmount(item.getAmount() - 1);
        service.give(p, egg[0], level).thenAccept(r -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (r == PetService.GiveResult.OK) {
                plugin.messages().send(p, "hatched", Placeholders.of("species", service.catalog().get(egg[0]).name()));
                plugin.nexus().sounds().play(p, "success");
            } else {
                var back = service.egg(egg[0], level);
                if (back != null) {
                    p.getInventory().addItem(back).values().forEach(l -> p.getWorld().dropItem(p.getLocation(), l));
                }
                plugin.messages().send(p, r == PetService.GiveResult.STABLE_FULL ? "stable-full" : "not-loaded");
            }
        }));
    }

    /** After a crash the pet entities of the last run may still be in the chunk files: remove them as the chunk loads. */
    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        int n = service.purgeStray(e.getEntities());
        if (n > 0) {
            plugin.getLogger().info("Removed " + n + " leftover pet entities in a loading chunk.");
        }
    }
}
