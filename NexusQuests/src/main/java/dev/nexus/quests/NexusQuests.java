package dev.nexus.quests;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.quests.command.QuestCommands;
import dev.nexus.quests.listener.QuestListener;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusQuests: daily, weekly, story, repeatable and permanent quests with NPCs, chains, quest levels and an editor. */
public class NexusQuests extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile questsFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private QuestCatalog catalog;
    private QuestService quests;
    private QuestEditor editor;
    private QuestListener listener;
    private dev.nexus.core.util.StaggeredTask<java.util.UUID> saveTask;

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
        questsFile = nexus.configs().loadContent(this, "quests.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        catalog = new QuestCatalog(questsFile, getLogger());
        try {
            quests = new QuestService(this, nexus, new QuestRepository(nexus.database()));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the quest table; disabling NexusQuests.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getLogger().info("Loaded " + catalog.all().size() + " quests.");
        getServer().getPluginManager().registerEvents(quests, this);
        editor = new QuestEditor(this);
        listener = new QuestListener(this);
        getServer().getPluginManager().registerEvents(listener, this);
        for (Player online : getServer().getOnlinePlayers()) {
            quests.load(online.getUniqueId());
        }
        long every = Math.max(5, config.getInt("tracking.save-every-seconds", 30)) * 20L;
        saveTask = dev.nexus.core.util.StaggeredTask.start(this, every, 20L, 20L + dev.nexus.core.util.StaggeredTask.offset("quests", every), quests::loadedPlayers, quests::flush);
        QuestCommands.registerAll(this);
        getServer().getServicesManager().register(dev.nexus.core.checklist.ChecklistProvider.class, new QuestChecklist(this), this,
                org.bukkit.plugin.ServicePriority.Normal);
        nexus.placeholders().register("quests", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            if (online == null || quests.data(online.getUniqueId()) == null) {
                return null;
            }
            if (params.startsWith("completions_")) {
                return String.valueOf(quests.data(online.getUniqueId()).completions(params.substring(12)));
            }
            return switch (params) {
                case "daily_completed" -> String.valueOf(quests.completedCount(online, QuestCategory.DAILY));
                case "weekly_completed" -> String.valueOf(quests.completedCount(online, QuestCategory.WEEKLY));
                case "permanent_completed" -> String.valueOf(quests.completedCount(online, QuestCategory.PERMANENT));
                case "story_completed" -> String.valueOf(quests.completedCount(online, QuestCategory.STORY));
                case "repeatable_completed" -> String.valueOf(quests.completedCount(online, QuestCategory.REPEATABLE));
                case "level" -> String.valueOf(quests.level(quests.data(online.getUniqueId())));
                case "xp" -> String.valueOf(quests.xpInLevel(quests.data(online.getUniqueId())));
                case "xp_needed" -> String.valueOf(quests.xpFor(quests.level(quests.data(online.getUniqueId()))));
                case "completions" -> String.valueOf(quests.data(online.getUniqueId()).totalCompletions());
                case "claimable" -> String.valueOf(quests.claimable(online));
                case "daily_reset" -> nexus.time().formatMillis(quests.untilReset(QuestCategory.DAILY));
                case "weekly_reset" -> nexus.time().formatMillis(quests.untilReset(QuestCategory.WEEKLY));
                default -> null;
            };
        });
        nexus.modules().register(this, "quests", this::reload);
        nexus.modules().statistics(this, out -> {
            java.util.Map<QuestCategory, Integer> per = new java.util.EnumMap<>(QuestCategory.class);
            int total = 0;
            for (Quest q : catalog().all()) {
                per.merge(q.category(), 1, Integer::sum);
                total++;
            }
            out.put("quests", String.valueOf(total));
            for (QuestCategory c : QuestCategory.values()) {
                out.put("quests_" + c.id(), String.valueOf(per.getOrDefault(c, 0)));
            }
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (saveTask != null) {
            saveTask.cancel();
        }
        if (quests != null) {
            quests.saveAllNow();
        }
        if (nexus != null) {
            nexus.placeholders().unregister("quests");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        questsFile.reload();
        menus.reload();
        messages.reload();
        catalog.load(questsFile, getLogger());
        listener.refresh();
        nexus.commands().unregisterAll(this);
        QuestCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    /** After an editor change: reloads the quests from quests.yml (menus stay open). */
    public void rebuild() {
        catalog.load(questsFile, getLogger());
        listener.refresh();
    }

    public ConfigFile questsFile() {
        return questsFile;
    }

    public QuestEditor editor() {
        return editor;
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

    public QuestCatalog catalog() {
        return catalog;
    }

    public QuestService quests() {
        return quests;
    }
}
