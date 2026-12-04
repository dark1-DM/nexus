package dev.nexus.combat;

import dev.nexus.combat.command.CombatCommands;
import dev.nexus.combat.event.CombatLogEvent;
import dev.nexus.combat.event.CombatUntagEvent;
import dev.nexus.combat.zone.SafeZones;
import dev.nexus.combat.zone.WorldGuardZones;
import dev.nexus.combat.listener.CombatListener;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.teleport.TeleportBlocker;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.UUID;

/** NexusCombat: combat tagging, combat-log punishment, PvP toggles and new-player protection. Requires NexusCore. */
public class NexusCombat extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private CombatService combat;
    private SafeZones zones;
    private LogoutNpcs npcs;
    private BukkitTask ticker;
    private final TeleportBlocker blocker = (player, destination, request) -> {
        if (combat == null || !combat.settings().blockTeleports() || !combat.isTagged(player.getUniqueId())
                || nexus.permissions().has(player, "nexuscombat.bypass.teleport")) {
            return null;
        }
        messages.send(player, "tag.teleport-blocked",
                Placeholders.of("seconds", (combat.remainingMillis(player.getUniqueId()) + 999) / 1000));
        return "";
    };

    @Override
    public void onEnable() {
        // Checked before any NexusCore class is touched: if NexusCore (or NexusMenus) failed to start, their classes
        // are gone and using them would only end in NoClassDefFoundError.
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        combat = new CombatService(this, nexus, CombatSettings.from(config));
        zones = new SafeZones(getLogger());
        npcs = new LogoutNpcs(this);
        loadZones();
        getServer().getPluginManager().registerEvents(new CombatListener(this), this);
        getServer().getPluginManager().registerEvents(npcs, this);
        nexus.teleports().registerBlocker(blocker);
        for (Player online : getServer().getOnlinePlayers()) {
            combat.load(online);
        }
        ticker = getServer().getScheduler().runTaskTimer(this, combat::tick, 20L, 20L);
        CombatCommands.registerAll(this);
        nexus.placeholders().register("combat", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            if (online == null) {
                return null;
            }
            UUID id = online.getUniqueId();
            return switch (params) {
                case "tagged" -> format(combat.isTagged(id) ? "format.yes" : "format.no");
                case "time_left" -> String.valueOf((combat.remainingMillis(id) + 999) / 1000);
                case "time_left_formatted" -> nexus.time().formatMillis(combat.remainingMillis(id));
                case "pvp" -> format(combat.pvpEnabled(online) ? "format.on" : "format.off");
                case "protection" -> String.valueOf(combat.protectionMinutesLeft(online));
                case "opponent" -> combat.opponent(id).map(o -> getServer().getOfflinePlayer(o).getName()).orElse("");
                case "safezone" -> {
                    String zone = combat.settings().safeZones() ? zones.zoneAt(online.getLocation()) : null;
                    yield zone == null ? "" : zone;
                }
                case "in_safezone" -> format(combat.settings().safeZones() && zones.isSafe(online.getLocation()) ? "format.yes" : "format.no");
                default -> null;
            };
        });
        nexus.modules().register(this, "combat", this::reload);
    }

    private String format(String key) {
        return messages.file().getString(key, key.substring(key.indexOf('.') + 1));
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (ticker != null) {
            ticker.cancel();
        }
        if (nexus != null) {
            nexus.teleports().unregisterBlocker(blocker);
            nexus.placeholders().unregister("combat");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
        if (npcs != null) {
            npcs.removeAll();
        }
        if (combat != null) {
            for (Player online : getServer().getOnlinePlayers()) {
                combat.untag(online, false, CombatUntagEvent.Reason.PLUGIN);
            }
        }
    }

    /** Safe zones from config.yml and, when installed and enabled, WorldGuard regions. */
    private void loadZones() {
        zones.load(config);
        zones.clearSources();
        CombatSettings s = combat.settings();
        if (nexus.regions().available()) {
            migrateZonesToRegions();
            zones.load(config);
            if (s.safeZones()) {
                zones.addSource(new dev.nexus.combat.zone.RegionZones(nexus.regions()));
            }
        }
        if (s.safeZones() && s.worldGuard() && getServer().getPluginManager().isPluginEnabled("WorldGuard")) {
            try {
                zones.addSource(new WorldGuardZones(s.worldGuardPvpDeny(), s.worldGuardRegions()));
                getLogger().info("WorldGuard found: regions with pvp deny" + (s.worldGuardRegions().isEmpty() ? "" : " and "
                        + s.worldGuardRegions()) + " are safe zones.");
            } catch (ReflectiveOperationException | LinkageError e) {
                getLogger().warning("WorldGuard is installed but this version isn't supported (" + e + "); its regions aren't safe zones.");
            }
        }
        if (s.safeZones() && !zones.areas().isEmpty()) {
            getLogger().info("Safe zones: " + String.join(", ", zones.areas().keySet()));
        }
    }

    /**
     * Stage 5: safe zones from config.yml become NexusWorld regions (pvp deny) once, named {@code combat-<zone>}.
     * Spheres become their bounding box. The zones are then removed from config.yml and the move is recorded under
     * {@code safe-zones.migrated-to-nexusworld}.
     */
    private void migrateZonesToRegions() {
        if (config.getBoolean("safe-zones.migrated-to-nexusworld", false) || zones.areas().isEmpty()) {
            return;
        }
        int priority = 10;
        org.bukkit.plugin.Plugin world = getServer().getPluginManager().getPlugin("NexusWorld");
        if (world instanceof org.bukkit.plugin.java.JavaPlugin jp) {
            priority = jp.getConfig().getInt("migration.combat-priority", 10);
        }
        java.util.List<String> moved = new java.util.ArrayList<>();
        for (var e : zones.areas().entrySet()) {
            dev.nexus.core.util.Area a = e.getValue();
            int x1;
            int y1;
            int z1;
            int x2;
            int y2;
            int z2;
            if (a.isBox()) {
                x1 = (int) Math.floor(a.min()[0]);
                y1 = (int) Math.floor(a.min()[1]);
                z1 = (int) Math.floor(a.min()[2]);
                x2 = (int) Math.ceil(a.max()[0]) - 1;
                y2 = (int) Math.ceil(a.max()[1]) - 1;
                z2 = (int) Math.ceil(a.max()[2]) - 1;
            } else {
                int r = (int) Math.ceil(a.radius());
                x1 = (int) Math.floor(a.x()) - r;
                y1 = (int) Math.floor(a.y()) - r;
                z1 = (int) Math.floor(a.z()) - r;
                x2 = (int) Math.floor(a.x()) + r;
                y2 = (int) Math.floor(a.y()) + r;
                z2 = (int) Math.floor(a.z()) + r;
            }
            String id = ("combat-" + e.getKey()).toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
            boolean created = nexus.regions().define(new dev.nexus.core.region.RegionSpec(id, a.world(), x1, y1, z1, x2, y2, z2,
                    priority, java.util.Map.of("pvp", false), null, null, "NexusCombat migration"));
            if (created || nexus.regions().exists(a.world(), id)) {
                moved.add(e.getKey() + " -> " + id);
            }
        }
        config.set("safe-zones.zones", new java.util.LinkedHashMap<>());
        config.set("safe-zones.migrated-to-nexusworld", true);
        config.save();
        getLogger().info("Moved " + moved.size() + " safe zone(s) to NexusWorld regions: " + String.join(", ", moved));
        nexus.audit().record(null, "CONSOLE", getName(), "migrate.safe-zones", "NexusWorld", String.join(", ", moved));
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        combat.update(CombatSettings.from(config));
        loadZones();
        nexus.commands().unregisterAll(this);
        CombatCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    /**
     * Punishes a player who logged out while tagged: a body that can be killed ({@code combat-log.npc}) or death on
     * the spot (items drop), broadcast and configured commands. Other plugins can cancel {@link CombatLogEvent}.
     */
    public void combatLogged(Player player, boolean kicked) {
        String opponent = combat.opponent(player.getUniqueId())
                .map(o -> getServer().getOfflinePlayer(o).getName()).orElse("?");
        CombatLogEvent event = new CombatLogEvent(player, opponent, kicked);
        getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return;
        }
        Placeholders ph = Placeholders.of("player", player.getName(), "opponent", opponent);
        if (combat.settings().npcLogout() && !player.isDead()) {
            npcs.spawn(player, opponent);
            messages.broadcast("combat-log.broadcast-npc", ph.add("seconds", combat.settings().npcSeconds()));
        } else {
            if (combat.settings().killOnLogout() && !player.isDead()) {
                player.setHealth(0);
            }
            messages.broadcast(combat.settings().killOnLogout() ? "combat-log.broadcast" : "combat-log.broadcast-no-kill", ph);
        }
        for (String command : combat.settings().logoutCommands()) {
            String line = command.replace("{player}", player.getName()).replace("<player>", player.getName())
                    .replace("{opponent}", opponent).replace("<opponent>", opponent);
            getServer().dispatchCommand(getServer().getConsoleSender(), line.startsWith("/") ? line.substring(1) : line);
        }
        getLogger().info(player.getName() + " logged out during combat (opponent: " + opponent + ").");
    }

    private java.util.function.BooleanSupplier stopping = () -> {
        try {
            return getServer().isStopping();
        } catch (RuntimeException e) {
            return false; // test servers without isStopping()
        }
    };

    /** True while the server shuts down or restarts: nobody is punished for logging out then. */
    public boolean serverStopping() {
        return stopping.getAsBoolean();
    }

    void setStoppingCheck(java.util.function.BooleanSupplier check) {
        this.stopping = check;
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public CombatService combat() {
        return combat;
    }

    public SafeZones zones() {
        return zones;
    }

    public LogoutNpcs npcs() {
        return npcs;
    }
}
