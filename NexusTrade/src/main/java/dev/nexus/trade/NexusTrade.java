package dev.nexus.trade;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.trade.command.TradeCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusTrade: safe player-to-player trading with a confirmation countdown, money, a trade log and a full GUI. */
public class NexusTrade extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private TradeService trade;
    private BukkitTask tickTask;
    private BukkitTask purgeTask;
    private BukkitTask recoveryTask;
    private TradeSettler settler;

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
        if (!nexus.versions().require(this, 10)) { // InventoryUtil slot helpers, menu bottom clicks, MoneyJournal
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        TradeRepository repository;
        try {
            repository = new TradeRepository(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the trade tables; disabling NexusTrade.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        trade = new TradeService(this, nexus, repository, TradeSettings.from(config), messages);
        try {
            settler = new TradeSettler(this, nexus, new TradeEscrowStore(nexus.database(), System::currentTimeMillis), repository);
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the trade escrow table; disabling NexusTrade.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        settler.register();
        trade.settler(settler);
        if (!nexus.journal().durable()) {
            getLogger().warning("No atomic economy (NexusEconomy) is running: a crash in the middle of a trade with money can leave the money move unresolved. Items are protected either way.");
        }
        getServer().getPluginManager().registerEvents(trade, this);
        for (Player online : getServer().getOnlinePlayers()) {
            nexus.players().getData(online.getUniqueId(), "trade", "requests-off").thenAccept(value -> {
                if (value.isPresent() && value.get().equals("true")) {
                    getServer().getScheduler().runTask(this, () -> trade.setRequestsDisabledQuietly(online.getUniqueId()));
                }
            });
        }
        TradeCommands.registerAll(this);
        nexus.placeholders().register("trade", (player, params) -> {
            if (player == null) {
                return null;
            }
            return switch (params) {
                case "requests" -> String.valueOf(trade.incomingFor(player.getUniqueId()).size());
                case "active" -> String.valueOf(trade.isTrading(player.getUniqueId()));
                case "enabled" -> String.valueOf(!trade.requestsDisabled(player.getUniqueId()));
                default -> null;
            };
        });
        nexus.modules().register(this, "trade", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("trade_active", String.valueOf(trade.activeSessions()));
            out.put("trade_completed_since_start", String.valueOf(trade.completedCount()));
        });
        tickTask = getServer().getScheduler().runTaskTimer(this, trade::tick, 20L, 20L);
        // the economy registers its ledger a little after the plugins start, so the first pass waits a few seconds
        recoveryTask = getServer().getScheduler().runTaskTimer(this, () -> {
            int n = settler.recoverAll();
            if (n > 0) {
                getLogger().info("Settled " + n + " unfinished trade(s).");
            }
        }, 100L, 600L);
        purgeTask = getServer().getScheduler().runTaskTimer(this, trade::purgeHistory, 600L, 20L * 60 * 60 * 6);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (tickTask != null) {
            tickTask.cancel();
        }
        if (purgeTask != null) {
            purgeTask.cancel();
        }
        if (recoveryTask != null) {
            recoveryTask.cancel();
        }
        if (settler != null) {
            settler.unregister();
        }
        if (trade != null) {
            trade.cancelAll("trade.cancelled-shutdown");
        }
        if (nexus != null) {
            nexus.placeholders().unregister("trade");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        trade.cancelAll("trade.cancelled-reload");
        config.reload();
        menus.reload();
        messages.reload();
        trade.update(TradeSettings.from(config), messages);
        nexus.commands().unregisterAll(this);
        TradeCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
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

    /** The trade service, also usable by other plugins (is a player trading, cancel a trade). */
    public TradeService trade() {
        return trade;
    }
}
