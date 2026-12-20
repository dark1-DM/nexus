package dev.nexus.exploration;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.CustomProgress;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.structures.Placement;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Treasure maps are paper items that name a place. Using one points your compass there and shows the distance; standing within
 * the configured radius spends the map and gives the reward. They are not filled maps with a drawn marker.
 */
public final class TreasureMaps {

    public record Target(String world, int x, int y, int z, String key, String name) {
        String encode() {
            return world + ";" + x + ";" + y + ";" + z + ";" + key + ";" + name;
        }

        static Target decode(String s) {
            String[] p = s.split(";", 6);
            if (p.length < 6) {
                return null;
            }
            try {
                return new Target(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]), p[4], p[5]);
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    private final Plugin plugin;
    private final ExplorationService service;
    private final NamespacedKey key;
    private final Map<UUID, Target> tracking = new ConcurrentHashMap<>();
    private final Random random = new Random();
    private volatile RewardBundle reward = RewardBundle.EMPTY;
    private long found;

    public TreasureMaps(Plugin plugin, ExplorationService service) {
        this.plugin = plugin;
        this.service = service;
        this.key = new NamespacedKey(plugin, "treasure");
    }

    public void reward(ConfigurationSection section) {
        reward = section == null ? RewardBundle.EMPTY : RewardBundle.parse(section, plugin.getLogger());
    }

    public long found() {
        return found;
    }

    public Target trackingOf(UUID id) {
        return tracking.get(id);
    }

    /** A map for a random standing structure, or null when no structure stands anywhere. */
    public ItemStack randomMap() {
        StructuresHook hook = service.structures();
        if (hook == null) {
            return null;
        }
        List<Placement> standing = new ArrayList<>();
        for (Placement p : hook.placements()) {
            if (p.standing() && Bukkit.getWorld(p.world()) != null) {
                standing.add(p);
            }
        }
        if (standing.isEmpty()) {
            return null;
        }
        Placement p = standing.get(random.nextInt(standing.size()));
        return mapFor(new Target(p.world(), p.x() + p.width() / 2, p.y(), p.z() + p.depth() / 2, "structure:" + p.template(),
                service.displayName("structure:" + p.template())));
    }

    public ItemStack mapFor(Target target) {
        var ph = Placeholders.create().parsed("name", target.name());
        ItemStack item = ItemBuilder.of(Material.PAPER).name("<#FFB84D>Treasure Map", ph)
                .lore(List.of("<gray>Marks the <white><name><gray>.", "", "<dark_gray>Use it to point your compass there."), ph).glow(true).build();
        var meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, target.encode());
        item.setItemMeta(meta);
        return item;
    }

    public Target targetOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        String s = item.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
        return s == null ? null : Target.decode(s);
    }

    public boolean isMap(ItemStack item) {
        return targetOf(item) != null;
    }

    public boolean start(Player player, Target target, dev.nexus.core.message.MessageBundle msg) {
        if (Bukkit.getWorld(target.world()) == null) {
            return false;
        }
        tracking.put(player.getUniqueId(), target);
        var w = Bukkit.getWorld(target.world());
        if (w != null && player.getWorld().equals(w)) {
            player.setCompassTarget(new Location(w, target.x(), target.y(), target.z()));
        }
        msg.send(player, "treasure.started", Placeholders.create().parsed("name", target.name()));
        return true;
    }

    public void stop(UUID id) {
        tracking.remove(id);
    }

    /** Once a second: action bar with the distance, and the reward when the player is there. */
    public void tick(dev.nexus.core.message.MessageBundle msg) {
        for (var entry : tracking.entrySet()) {
            Player p = Bukkit.getPlayer(entry.getKey());
            Target t = entry.getValue();
            if (p == null) {
                tracking.remove(entry.getKey());
                continue;
            }
            if (!carries(p, t)) {
                tracking.remove(entry.getKey());
                msg.send(p, "treasure.dropped");
                continue;
            }
            if (!p.getWorld().getName().equals(t.world())) {
                p.sendActionBar(msg.get("treasure.other-world", Placeholders.create().parsed("name", t.name()), p));
                continue;
            }
            double dx = t.x() + 0.5 - p.getLocation().getX();
            double dz = t.z() + 0.5 - p.getLocation().getZ();
            double dist = Math.hypot(dx, dz);
            if (dist <= service.settings().treasureRadius() && Math.abs(p.getLocation().getY() - t.y()) <= 24) {
                arrive(p, t, msg);
                continue;
            }
            p.setCompassTarget(new Location(p.getWorld(), t.x(), t.y(), t.z()));
            p.sendActionBar(msg.get("treasure.distance", Placeholders.create().parsed("name", t.name()).add("distance", (int) dist).add("direction", direction(dx, dz)), p));
        }
    }

    private boolean carries(Player p, Target t) {
        for (ItemStack s : p.getInventory().getContents()) {
            Target other = targetOf(s);
            if (other != null && other.equals(t)) {
                return true;
            }
        }
        return false;
    }

    private void arrive(Player p, Target t, dev.nexus.core.message.MessageBundle msg) {
        tracking.remove(p.getUniqueId());
        for (ItemStack s : p.getInventory().getContents()) {
            Target other = targetOf(s);
            if (other != null && other.equals(t)) {
                s.setAmount(s.getAmount() - 1);
                break;
            }
        }
        found++;
        var ph = Placeholders.create().parsed("name", t.name());
        msg.send(p, "treasure.found", ph);
        if (!reward.isEmpty()) {
            reward.give(service.nexusApi(), p, RewardBundle.Overflow.DROP, ph);
        }
        try {
            CustomProgress.fire(p, "nexusexploration:treasure", 1, p.getLocation());
        } catch (IllegalArgumentException ignored) {
            // unreachable for a fixed id
        }
    }

    static String direction(double dx, double dz) {
        double angle = Math.toDegrees(Math.atan2(dx, -dz));
        if (angle < 0) {
            angle += 360;
        }
        String[] names = {"north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest"};
        return names[(int) Math.round(angle / 45.0) % 8];
    }
}
