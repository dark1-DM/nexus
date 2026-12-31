package dev.nexus.claims;

import dev.nexus.claims.command.ClaimCommands;
import dev.nexus.claims.listener.BorderListener;
import dev.nexus.claims.listener.BorderVisualizer;
import dev.nexus.claims.listener.ProtectionListener;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusClaims: chunk claims with trust levels, flags, protection and a GUI. Requires NexusCore. */
public class NexusClaims extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private org.bukkit.scheduler.BukkitTask moneyTask;
    private org.bukkit.scheduler.BukkitTask upkeepTask;
    private ClaimUpkeep upkeep;
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private ClaimService claims;
    private ProtectionRules rules;
    private BorderVisualizer visualizer;
    private dev.nexus.claims.listener.EasyClaimListener easyClaim;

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
        if (!nexus.versions().require(this, 10)) { // MoneyJournal
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        rules = ProtectionRules.from(config, getLogger());
        try {
            ClaimRepository repository = new ClaimRepository(nexus.database(), getLogger());
            claims = new ClaimService(this, nexus, repository, ClaimSettings.from(config));
            claims.money().register();
            claims.money().recover(); // settle purchases and refunds a crash left open, before the claims are read
            claims.loadAll();
            claims.money().fresh();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not load claims; disabling NexusClaims. Fix the database and restart.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        try {
            upkeep = new ClaimUpkeep(this, nexus);
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the upkeep table; disabling NexusClaims.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        upkeep.configure(config);
        getLogger().info("Loaded " + claims.all().size() + " claims.");
        visualizer = new BorderVisualizer(this);
        getServer().getPluginManager().registerEvents(new ProtectionListener(this), this);
        getServer().getPluginManager().registerEvents(new BorderListener(this), this);
        easyClaim = new dev.nexus.claims.listener.EasyClaimListener(this);
        getServer().getPluginManager().registerEvents(easyClaim, this);
        getServer().getScheduler().runTaskTimer(this, easyClaim::drawForHolders, 10L, 10L);
        registerHooks();
        for (Player online : getServer().getOnlinePlayers()) {
            claims.loadPlayer(online.getUniqueId());
        }
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void onJoin(org.bukkit.event.player.PlayerJoinEvent event) {
                claims.loadPlayer(event.getPlayer().getUniqueId());
                getServer().getScheduler().runTaskLater(NexusClaims.this, () -> {
                    if (event.getPlayer().isOnline()) {
                        upkeep.remind(event.getPlayer());
                    }
                }, 100L);
            }
        }, this);
        // once a minute is plenty: charges are due once a day, the check only looks for owners whose day is up
        upkeepTask = getServer().getScheduler().runTaskTimer(this, () -> upkeep.run(System.currentTimeMillis()), 1200L, 1200L);
        ClaimCommands.registerAll(this);
        nexus.placeholders().register("claims", (player, params) -> {
            if (player == null) {
                return null;
            }
            Player online = player.getPlayer();
            return switch (params) {
                case "count" -> String.valueOf(claims.claimsOf(player.getUniqueId()).size());
                case "chunks" -> String.valueOf(claims.chunkCount(player.getUniqueId()));
                case "chunk_limit" -> online == null ? null : claims.limitText(claims.chunkLimit(online));
                case "claim_limit" -> online == null ? null : claims.limitText(claims.claimLimit(online));
                case "chunks_left" -> {
                    if (online == null) {
                        yield null;
                    }
                    int limit = claims.chunkLimit(online);
                    yield limit == dev.nexus.core.permission.PermissionService.UNLIMITED ? claims.limitText(limit)
                            : String.valueOf(Math.max(0, limit - claims.chunkCount(online.getUniqueId())));
                }
                case "earned_chunks" -> online == null ? null : String.valueOf(claims.earnedChunks(online));
                case "bonus_chunks" -> online == null ? null : String.valueOf(claims.extraChunks(online.getUniqueId())[0]);
                case "bought_chunks" -> online == null ? null : String.valueOf(claims.extraChunks(online.getUniqueId())[1]);
                case "here_owner" -> {
                    Claim c = online == null ? null : claims.claimAt(online.getLocation());
                    yield c == null ? messages.file().getString("format.wilderness", "Wilderness") : ownerName(c);
                }
                case "here_name" -> {
                    Claim c = online == null ? null : claims.claimAt(online.getLocation());
                    yield c == null ? messages.file().getString("format.wilderness", "Wilderness") : c.name();
                }
                default -> null;
            };
        });
        nexus.modules().register(this, "claims", this::reload);
        nexus.modules().statistics(this, out -> {
            int count = 0;
            long chunks = 0;
            int server = 0;
            for (Claim c : claims().all()) {
                count++;
                chunks += c.chunks().size();
                if (c.isServerClaim()) {
                    server++;
                }
            }
            out.put("claims", String.valueOf(count));
            out.put("claim_chunks", String.valueOf(chunks));
            out.put("server_claims", String.valueOf(server));
        });
        ClaimMapMarkers.register(this);
        // the economy registers its ledger a little after the plugins start, so unfinished transactions are tried again now and then
        moneyTask = getServer().getScheduler().runTaskTimer(this, () -> {
            claims.money().recover();
            if (claims.money().stale()) {
                try {
                    claims.loadAll();
                    claims.money().fresh();
                    getLogger().info("Reloaded claims after settling unfinished transactions.");
                } catch (SQLException e) {
                    getLogger().log(Level.WARNING, "Could not reload claims", e);
                }
            }
        }, 200L, 600L);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (moneyTask != null) {
            moneyTask.cancel();
        }
        if (upkeepTask != null) {
            upkeepTask.cancel();
        }
        if (claims != null) {
            claims.money().unregister();
        }
        if (visualizer != null) {
            visualizer.stopAll();
        }
        if (nexus != null) {
            nexus.placeholders().unregister("claims");
            nexus.maps().unregisterAll(this);
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public dev.nexus.claims.listener.EasyClaimListener easyClaim() {
        return easyClaim;
    }

    /** Reloads config, menus and messages and re-registers commands. Claims stay in memory. */
    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        rules = ProtectionRules.from(config, getLogger());
        claims.update(ClaimSettings.from(config));
        upkeep.configure(config);
        registerHooks();
        nexus.commands().unregisterAll(this);
        ClaimCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    /**
     * Connects to WorldGuard and GriefPrevention when they are installed and compatibility.*.respect is on, so players
     * can't claim land inside their regions and claims.
     */
    private void registerHooks() {
        claims.clearProtections();
        if (config.getBoolean("compatibility.nexusworld.respect-regions", true)) {
            // Checked live, so it also works when NexusWorld starts later or is reloaded.
            claims.addProtection(new ExternalProtection() {
                @Override
                public String name() {
                    return "NexusWorld";
                }

                @Override
                public String overlap(org.bukkit.World world, ChunkPos chunk) {
                    java.util.Set<String> allowed = new java.util.HashSet<>();
                    config.getStringList("compatibility.nexusworld.allowed-regions")
                            .forEach(r -> allowed.add(r.toLowerCase(java.util.Locale.ROOT)));
                    String id = nexus.regions().overlap(world, chunk.x() << 4, chunk.z() << 4,
                            (chunk.x() << 4) + 15, (chunk.z() << 4) + 15);
                    return id == null || allowed.contains(id) ? null : "region " + id;
                }
            });
        }
        if (config.getBoolean("compatibility.worldguard.respect-regions", true)
                && getServer().getPluginManager().isPluginEnabled("WorldGuard")) {
            try {
                java.util.Set<String> allowed = new java.util.HashSet<>();
                config.getStringList("compatibility.worldguard.allowed-regions")
                        .forEach(r -> allowed.add(r.toLowerCase(java.util.Locale.ROOT)));
                claims.addProtection(new dev.nexus.claims.hook.WorldGuardHook(allowed));
                getLogger().info("WorldGuard found: players can't claim chunks that overlap WorldGuard regions.");
            } catch (ReflectiveOperationException | LinkageError e) {
                getLogger().warning("WorldGuard is installed but this version isn't supported (" + e + "); its regions aren't checked.");
            }
        }
        if (config.getBoolean("compatibility.griefprevention.respect-claims", true)
                && getServer().getPluginManager().isPluginEnabled("GriefPrevention")) {
            try {
                claims.addProtection(new dev.nexus.claims.hook.GriefPreventionHook());
                getLogger().info("GriefPrevention found: players can't claim chunks that overlap GriefPrevention claims."
                        + " Move its claims over with /claim import griefprevention.");
            } catch (ReflectiveOperationException | LinkageError e) {
                getLogger().warning("GriefPrevention is installed but this version isn't supported (" + e + "); its claims aren't checked.");
            }
        }
    }

    /** Owner name for display; server claims show {@code format.server-owner}. */
    public String ownerName(Claim c) {
        if (c.isServerClaim()) {
            return messages.file().getString("format.server-owner", "Server");
        }
        return c.ownerName() == null ? "?" : c.ownerName();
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

    public ClaimUpkeep upkeep() {
        return upkeep;
    }

    public MessageBundle messages() {
        return messages;
    }

    public ClaimService claims() {
        return claims;
    }

    public ProtectionRules rules() {
        return rules;
    }

    public BorderVisualizer visualizer() {
        return visualizer;
    }
}
