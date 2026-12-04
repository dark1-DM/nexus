package dev.nexus.spawn;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.teleport.TeleportRequest;
import dev.nexus.core.teleport.TeleportResult;
import dev.nexus.core.util.StoredLocation;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

/** Spawn points (spawns.yml), choosing the right one for a player and teleporting there. */
public final class SpawnService {

    public static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final String COOLDOWN_KEY = "nexusspawn:spawn";

    private final NexusSpawn plugin;
    private final NexusAPI nexus;
    private final ConfigFile file;
    private final Map<String, Spawn> spawns = new LinkedHashMap<>();

    public SpawnService(NexusSpawn plugin, NexusAPI nexus, ConfigFile file) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.file = file;
        load();
    }

    public void load() {
        spawns.clear();
        ConfigurationSection root = file.getSection("spawns");
        if (root == null) {
            return;
        }
        List<Spawn> list = new ArrayList<>();
        for (String key : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(key);
            if (s == null || !s.contains("world")) {
                continue;
            }
            StoredLocation loc = new StoredLocation(s.getString("world"), s.getDouble("x"), s.getDouble("y"),
                    s.getDouble("z"), (float) s.getDouble("yaw"), (float) s.getDouble("pitch"));
            list.add(new Spawn(key.toLowerCase(Locale.ROOT), loc, s.getString("permission", ""), s.getInt("priority", 0)));
        }
        list.sort(Comparator.comparingInt(Spawn::priority).reversed().thenComparing(Spawn::name));
        list.forEach(sp -> spawns.put(sp.name(), sp));
    }

    public List<Spawn> all() {
        return List.copyOf(spawns.values());
    }

    public Spawn get(String name) {
        return name == null ? null : spawns.get(name.toLowerCase(Locale.ROOT));
    }

    public boolean canUse(Player player, Spawn spawn) {
        return spawn.permission().isEmpty() || nexus.permissions().has(player, spawn.permission())
                || nexus.permissions().has(player, "nexusspawn.spawn.*");
    }

    /**
     * Names that are reserved for special purposes and never chosen by /spawn on their own: the first-join spawn
     * and spawns linked to a world under world-spawns (those are only used in their world).
     */
    private boolean special(Spawn spawn) {
        return spawn.name().equals(firstJoinName()) || worldSpawnNames().containsValue(spawn.name());
    }

    /** world-spawns.worlds from config.yml: world name (lower case) to spawn name. */
    public Map<String, String> worldSpawnNames() {
        Map<String, String> out = new LinkedHashMap<>();
        ConfigurationSection s = plugin.settingsFile().getSection("world-spawns.worlds");
        if (s != null) {
            for (String world : s.getKeys(false)) {
                String spawn = s.getString(world, "");
                if (spawn != null && !spawn.isBlank()) {
                    out.put(world.toLowerCase(Locale.ROOT), spawn.toLowerCase(Locale.ROOT));
                }
            }
        }
        return out;
    }

    /** Links a world to a spawn (null removes the link) and saves config.yml. */
    public void setWorldSpawn(String world, String spawn) {
        ConfigurationSection s = plugin.settingsFile().getSection("world-spawns.worlds");
        String key = world;
        if (s != null) {
            for (String existing : s.getKeys(false)) {
                if (existing.equalsIgnoreCase(world)) {
                    key = existing;
                }
            }
        }
        plugin.settingsFile().set("world-spawns.worlds." + key, spawn == null ? null : spawn.toLowerCase(Locale.ROOT));
        plugin.settingsFile().save();
    }

    /**
     * The spawn for the world the player is in: the spawn linked under world-spawns.worlds, or with
     * world-spawns.same-world the best usable spawn located in that world. Null when neither applies.
     */
    public Spawn worldSpawn(Player player) {
        String world = player.getWorld().getName();
        String linked = worldSpawnNames().get(world.toLowerCase(Locale.ROOT));
        if (linked != null) {
            Spawn s = get(linked);
            if (s != null && canUse(player, s) && s.location().isWorldLoaded()) {
                return s;
            }
        }
        if (plugin.settingsFile().getBoolean("world-spawns.same-world", false)) {
            for (Spawn s : spawns.values()) {
                if (!special(s) && canUse(player, s) && s.location().world().equalsIgnoreCase(world)
                        && s.location().isWorldLoaded()) {
                    return s;
                }
            }
        }
        return null;
    }

    /** The spawn /spawn, respawning and void rescue use: the world's own spawn first, then the best spawn. */
    public Spawn chosen(Player player) {
        Spawn s = worldSpawn(player);
        return s != null ? s : best(player);
    }

    public String mainName() {
        return plugin.settingsFile().getString("spawn.main", "main").toLowerCase(Locale.ROOT);
    }

    public String firstJoinName() {
        return plugin.settingsFile().getString("first-join.spawn", "first-join").toLowerCase(Locale.ROOT);
    }

    /** The spawn /spawn sends this player to: the highest-priority spawn they may use (with a loaded world). */
    public Spawn best(Player player) {
        for (Spawn s : spawns.values()) {
            if (!special(s) && canUse(player, s) && s.location().isWorldLoaded()) {
                return s;
            }
        }
        return null;
    }

    /** Where a player should be sent: their best spawn, or the main world's spawn when none is set. */
    public Location target(Player player) {
        Spawn s = chosen(player);
        if (s != null) {
            return s.location().toLocation();
        }
        World w = plugin.getServer().getWorlds().isEmpty() ? null : plugin.getServer().getWorlds().getFirst();
        return w == null ? null : w.getSpawnLocation().add(0.5, 0, 0.5);
    }

    /** First-join location: the first-join spawn if set, else the normal target. */
    public Location firstJoinTarget(Player player) {
        Spawn s = get(firstJoinName());
        if (s != null && s.location().isWorldLoaded()) {
            return s.location().toLocation();
        }
        return target(player);
    }

    /** The spawn used for spawn protection (the main spawn, or the best spawn of an empty-permission). */
    public Spawn protectedSpawn() {
        Spawn main = get(mainName());
        if (main != null) {
            return main;
        }
        for (Spawn s : spawns.values()) {
            if (!special(s) && s.permission().isEmpty()) {
                return s;
            }
        }
        return null;
    }

    public boolean set(String name, Location loc, String permission, int priority) {
        String key = name.toLowerCase(Locale.ROOT);
        if (!NAME.matcher(key).matches()) {
            return false;
        }
        String base = "spawns." + key;
        file.set(base + ".world", loc.getWorld().getName());
        file.set(base + ".x", loc.getX());
        file.set(base + ".y", loc.getY());
        file.set(base + ".z", loc.getZ());
        file.set(base + ".yaw", (double) loc.getYaw());
        file.set(base + ".pitch", (double) loc.getPitch());
        if (permission != null) {
            file.set(base + ".permission", permission);
        } else if (!file.raw().contains(base + ".permission")) {
            file.set(base + ".permission", "");
        }
        if (priority != Integer.MIN_VALUE) {
            file.set(base + ".priority", priority);
        } else if (!file.raw().contains(base + ".priority")) {
            file.set(base + ".priority", 0);
        }
        file.save();
        load();
        if (plugin.protection() != null) {
            plugin.protection().migrateToRegions();
        }
        return true;
    }

    public boolean delete(String name) {
        Spawn s = get(name);
        if (s == null) {
            return false;
        }
        file.set("spawns." + s.name(), null);
        file.save();
        load();
        return true;
    }

    /** Teleports with the configured warm-up and cooldown. {@code spawn} null = the player's best spawn. */
    public CompletableFuture<TeleportResult> teleport(Player player, Spawn spawn, boolean useDelayAndCooldown) {
        Spawn chosen = spawn != null ? spawn : chosen(player);
        Location target = chosen != null ? chosen.location().toLocation() : target(player);
        if (target == null) {
            plugin.messages().send(player, "spawn.not-set");
            return CompletableFuture.completedFuture(TeleportResult.FAILED);
        }
        ConfigFile c = plugin.settingsFile();
        if (useDelayAndCooldown) {
            long remaining = nexus.cooldowns().remaining(player.getUniqueId(), COOLDOWN_KEY);
            if (remaining > 0 && !nexus.permissions().has(player, "nexusspawn.bypass.cooldown")) {
                nexus.coreMessages().send(player, "general.on-cooldown", Placeholders.of("time", nexus.time().formatMillis(remaining)));
                return CompletableFuture.completedFuture(TeleportResult.BLOCKED);
            }
        }
        TeleportRequest defaults = nexus.teleports().defaults();
        int configured = c.getInt("teleport.delay-seconds", -1);
        int delay = !useDelayAndCooldown || nexus.permissions().has(player, "nexusspawn.bypass.delay") ? 0
                : configured >= 0 ? configured : defaults.delaySeconds();
        TeleportRequest request = new TeleportRequest(delay, c.getBoolean("teleport.cancel-on-move", true),
                c.getBoolean("teleport.cancel-on-damage", true), c.getBoolean("teleport.check-safe-destination", false),
                defaults.bypassPermission(), "spawn");
        String name = chosen != null ? chosen.name() : "world";
        return nexus.teleports().teleport(player, target, request).thenApply(result -> {
            if (result == TeleportResult.SUCCESS) {
                plugin.messages().send(player, "spawn.teleported", Placeholders.of("spawn", name));
                int cooldown = c.getInt("teleport.cooldown-seconds", 0);
                if (useDelayAndCooldown && cooldown > 0) {
                    nexus.cooldowns().set(player.getUniqueId(), COOLDOWN_KEY, cooldown * 1000L);
                }
            }
            return result;
        });
    }

    public Placeholders placeholders(Spawn s) {
        return Placeholders.create().add("spawn", s.name()).add("world", s.location().world())
                .add("x", s.location().blockX()).add("y", s.location().blockY()).add("z", s.location().blockZ())
                .add("coordinates", s.location().coordinates()).add("priority", s.priority())
                .add("permission", s.permission().isEmpty() ? plugin.messages().file().getString("format.everyone", "everyone") : s.permission());
    }
}
