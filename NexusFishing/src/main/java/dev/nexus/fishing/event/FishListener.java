package dev.nexus.fishing.event;

import dev.nexus.core.message.Placeholders;
import dev.nexus.fishing.BaitDef;
import dev.nexus.fishing.Cast;
import dev.nexus.fishing.FishDef;
import dev.nexus.fishing.FishService;
import dev.nexus.fishing.NexusFishing;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.util.Vector;

import java.util.EnumSet;
import java.util.Set;

public final class FishListener implements Listener {

    private static final Set<Material> VANILLA_FISH = EnumSet.of(Material.COD, Material.SALMON, Material.PUFFERFISH, Material.TROPICAL_FISH);

    private final NexusFishing plugin;
    private final FishService service;

    public FishListener(NexusFishing plugin, FishService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFish(PlayerFishEvent e) {
        if (e.getState() != PlayerFishEvent.State.CAUGHT_FISH || !(e.getCaught() instanceof Item caught)) {
            return;
        }
        Player p = e.getPlayer();
        if (!p.hasPermission("nexusfishing.use") || service.settings().disabledWorlds().contains(p.getWorld().getName())) {
            return;
        }
        if (service.settings().takeOverFishOnly() && !VANILLA_FISH.contains(caught.getItemStack().getType())) {
            return;
        }
        Location hook = e.getHook().getLocation();
        BaitDef bait = service.baitIn(p);
        Cast cast = service.cast(p, hook, bait);
        FishDef def = service.pick(cast);
        if (def == null) {
            return;
        }
        if (bait != null) {
            service.spendBait(p, bait);
        }
        if (def.lootTable() != null) {
            if (service.seasons().rollAndGive(p, def.lootTable())) {
                caught.remove();
                plugin.messages().send(p, "catch.special", Placeholders.of("name", def.name()));
                service.caught(p, def, 0, 0);
                return;
            }
            return;
        }
        if (def.mob() != null) {
            Location at = hook.clone().add(0, 0.5, 0);
            Entity mob = at.getWorld().spawnEntity(at, def.mob());
            mob.setVelocity(p.getLocation().toVector().subtract(at.toVector()).normalize().multiply(0.7).add(new Vector(0, 0.35, 0)));
            caught.remove();
            plugin.messages().send(p, "catch.special", Placeholders.of("name", def.name()));
            service.caught(p, def, 0, 0);
            return;
        }
        double size = service.rollSize(def);
        double weight = service.weightFor(def, size);
        caught.setItemStack(service.fishItem(def, size, weight, p.getUniqueId()));
        plugin.messages().send(p, "catch.fish", Placeholders.create().add("name", def.name()).add("size", size).add("weight", weight)
                .parsed("rarity", def.rarity().color() + def.rarity().display()));
        service.caught(p, def, size, weight);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        service.deliverPrizes(e.getPlayer());
    }
}
