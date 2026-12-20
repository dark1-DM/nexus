package dev.nexus.duels;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.duels.command.DuelCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusDuels: 1v1 matches in arenas with best-of rounds, optional wagers in escrow and a ranked ladder. */
public class NexusDuels extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile arenas;
    private ConfigFile menus;
    private MessageBundle messages;
    private DuelService service;
    private BukkitTask ticker;

    @Override
    public void onEnable() {
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        if (!nexus.versions().require(this, 10)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        arenas = nexus.configs().loadContent(this, "arenas.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        DuelStore store;
        try {
            store = new DuelStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the duel tables; disabling NexusDuels.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new DuelService(this, nexus, store, messages, DuelSettings.from(config), System::currentTimeMillis);
        service.loadArenas(arenas);
        int settled = service.recover();
        if (settled > 0) {
            getLogger().info("Settled " + settled + " duel(s) that a restart cut short; stakes went back to their owners.");
        }
        getServer().getPluginManager().registerEvents(new DuelListener(this, service), this);
        if (getServer().getPluginManager().isPluginEnabled("NexusCombat")
                && getServer().getPluginManager().getPlugin("NexusCombat") instanceof dev.nexus.combat.NexusCombat combat) {
            CombatBridge.hook(this, combat, service);
        }
        getServer().getServicesManager().register(DuelService.class, service, this, ServicePriority.Normal);
        DuelCommands.registerAll(this);
        nexus.placeholders().register("duels", (player, params) -> {
            if (player == null) {
                return null;
            }
            return switch (params) {
                case "in_match" -> String.valueOf(service.inDuel(player.getUniqueId()));
                default -> null;
            };
        });
        nexus.capabilities().provide("pvp.duels", getName());
        nexus.modules().register(this, "duels", this::reload);
        ticker = getServer().getScheduler().runTaskTimer(this, service::tick, 20L, 20L);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (ticker != null) {
            ticker.cancel();
        }
        if (service != null) {
            service.shutdown();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.capabilities().withdrawAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        service.update(DuelSettings.from(config));
        reloadArenas();
        nexus.commands().unregisterAll(this);
        DuelCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    public void reloadArenas() {
        arenas.reload();
        service.loadArenas(arenas);
    }

    /** The target of an open challenge accepts; the answer goes back to both players. */
    public void accept(Player target) {
        DuelService.Challenge c = service.challengeFor(target.getUniqueId());
        Player from = c == null ? null : getServer().getPlayer(c.from());
        service.accept(target).thenAccept(r -> getServer().getScheduler().runTask(this, () -> {
            Placeholders ph = Placeholders.of("player", c == null ? "-" : c.fromName());
            messages.send(target, r == DuelService.Result.OK ? "result.started" : "result." + DuelCommands.resultName(r), ph);
            if (from != null && r != DuelService.Result.OK && r != DuelService.Result.NO_REQUEST) {
                messages.send(from, "result.cancelled", Placeholders.of("player", target.getName()));
            }
        }));
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile arenasFile() {
        return arenas;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public DuelService service() {
        return service;
    }
}
