package dev.nexus.rewards;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.rewards.command.RewardCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusRewards: daily rewards with streaks, playtime, rank, weekly and monthly rewards. Requires NexusCore. */
public class NexusRewards extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile rewardsFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private RewardConfig rewardConfig;
    private RewardService rewards;
    private dev.nexus.rewards.checklist.DailyChecklist checklist;
    private dev.nexus.rewards.checklist.RewardsProvider checklistProvider;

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
        if (!nexus.versions().require(this, 11)) { // checklist providers (NexusCore API 11)
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        rewardsFile = nexus.configs().loadContent(this, "rewards.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        rewardConfig = RewardConfig.load(rewardsFile, getLogger());
        try {
            rewards = new RewardService(this, nexus, new RewardRepository(nexus.database()));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the reward tables; disabling NexusRewards.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getLogger().info("Loaded " + rewardConfig.days().size() + " daily rewards, " + rewardConfig.playtime().size()
                + " playtime, " + rewardConfig.rank().size() + " rank, " + rewardConfig.weekly().size() + " weekly and "
                + rewardConfig.monthly().size() + " monthly rewards.");
        getServer().getPluginManager().registerEvents(rewards, this);
        checklist = new dev.nexus.rewards.checklist.DailyChecklist(this);
        checklistProvider = new dev.nexus.rewards.checklist.RewardsProvider(this);
        getServer().getServicesManager().register(dev.nexus.core.checklist.ChecklistProvider.class, checklistProvider, this,
                org.bukkit.plugin.ServicePriority.Normal);
        for (Player online : getServer().getOnlinePlayers()) {
            rewards.load(online.getUniqueId());
            rewards.loadIp(online);
            rewards.markActive(online);
        }
        RewardCommands.registerAll(this);
        // AFK-free playtime: once a minute, count a minute for every player who did something recently.
        long[] ticks = {0};
        getServer().getScheduler().runTaskTimer(this, () -> {
            int saveEvery = Math.max(1, config.getInt("anti-exploit.save-playtime-every-minutes", 5));
            rewards.countActive(60, ++ticks[0] % saveEvery == 0);
        }, 1200L, 1200L);
        nexus.placeholders().register("rewards", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            PlayerRewards d = online == null ? null : rewards.data(online.getUniqueId());
            if (d == null) {
                return null;
            }
            return switch (params) {
                case "streak" -> String.valueOf(rewards.currentStreak(d));
                case "best_streak" -> String.valueOf(d.best());
                case "total" -> String.valueOf(d.total());
                case "daily_ready" -> rewards.dailyReady(d)
                        ? messages.file().getString("format.yes", "yes") : messages.file().getString("format.no", "no");
                case "next_daily" -> nexus.time().formatMillis(rewards.untilNextDaily(d));
                case "claimable" -> String.valueOf(rewards.claimableCount(online));
                case "playtime" -> nexus.time().formatSeconds(rewards.playtimeMinutes(online) * 60);
                case "next_weekly" -> nexus.time().formatMillis(rewards.untilNextPeriod(RewardKind.WEEKLY));
                case "next_monthly" -> nexus.time().formatMillis(rewards.untilNextPeriod(RewardKind.MONTHLY));
                default -> null;
            };
        });
        nexus.modules().register(this, "rewards", this::reload);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        getServer().getServicesManager().unregisterAll(this);
        if (rewards != null) {
            rewards.saveAll();
        }
        if (nexus != null) {
            nexus.placeholders().unregister("rewards");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        rewardsFile.reload();
        menus.reload();
        messages.reload();
        rewardConfig = RewardConfig.load(rewardsFile, getLogger());
        nexus.commands().unregisterAll(this);
        RewardCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    public dev.nexus.rewards.checklist.DailyChecklist checklist() {
        return checklist;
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

    public RewardConfig rewardConfig() {
        return rewardConfig;
    }

    public RewardService rewards() {
        return rewards;
    }
}
