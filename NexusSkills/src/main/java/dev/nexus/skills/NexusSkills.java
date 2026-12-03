package dev.nexus.skills;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.skills.command.SkillCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusSkills: RPG skills with XP from NexusCore progress events, level rewards, bonuses and leaderboards. */
public class NexusSkills extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile skillsFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private SkillCatalog catalog;
    private SkillService skills;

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
        if (!nexus.versions().require(this, 6)) { // needs per-player database ordering (NexusCore 2.0)
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        skillsFile = nexus.configs().loadContent(this, "skills.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        catalog = SkillCatalog.load(skillsFile, config, getLogger());
        try {
            skills = new SkillService(this, nexus, new SkillRepository(nexus.database()));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the skill tables; disabling NexusSkills.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        skills.detectAuraSkills();
        getLogger().info("Loaded " + catalog.size() + " skills: " + String.join(", ", catalog.ids()) + ".");
        getServer().getPluginManager().registerEvents(skills, this);
        getServer().getServicesManager().register(SkillService.class, skills, this, ServicePriority.Normal);
        for (Player online : getServer().getOnlinePlayers()) {
            skills.load(online);
        }
        SkillCommands.registerAll(this);
        long saveTicks = Math.max(20, config.getLong("storage.save-every-seconds", 60) * 20);
        // Each player's skills are saved once per interval, spread over the interval.
        dev.nexus.core.util.StaggeredTask.start(this, saveTicks, 20L, 20L + dev.nexus.core.util.StaggeredTask.offset("skills", saveTicks), skills::loadedPlayers, skills::save);
        getServer().getScheduler().runTaskTimer(this, skills::clearDoubleDrops, saveTicks, saveTicks);
        long boardTicks = Math.max(200, config.getLong("leaderboards.refresh-seconds", 300) * 20);
        getServer().getScheduler().runTaskTimer(this, skills::refreshBoards, 100L, boardTicks);
        registerPlaceholders();
        nexus.modules().register(this, "skills", this::reload);
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("skills", (player, params) -> {
            if (params.startsWith("top_")) {
                return top(params.substring(4));
            }
            if (player == null) {
                return null;
            }
            java.util.UUID uuid = player.getUniqueId();
            if (params.equals("power_level")) {
                return String.valueOf(skills.powerLevel(uuid));
            }
            if (params.equals("power_rank")) {
                int r = skills.cachedRank(uuid, SkillService.POWER);
                return r == 0 ? "-" : String.valueOf(r);
            }
            int cut = params.lastIndexOf('_');
            if (cut <= 0) {
                return null;
            }
            Skill skill = catalog.get(params.substring(0, cut));
            if (skill == null) {
                return null;
            }
            int level = skills.level(uuid, skill);
            return switch (params.substring(cut + 1)) {
                case "level" -> String.valueOf(level);
                case "xp" -> SkillService.format(skills.xp(uuid, skill));
                case "needed" -> level >= skill.maxLevel() ? "-" : String.valueOf(skill.xpFor(level));
                case "progress" -> {
                    PlayerSkills d = skills.data(uuid);
                    yield d == null || skills.handedOver() ? "0" : skills.percent(skill, d.get(skill.id()));
                }
                case "rank" -> {
                    int r = skills.cachedRank(uuid, skill.id());
                    yield r == 0 ? "-" : String.valueOf(r);
                }
                case "max" -> String.valueOf(skill.maxLevel());
                default -> null;
            };
        });
    }

    /** {@code top_<skill|power>_<n>_name|level}. */
    private String top(String rest) {
        String[] parts = rest.split("_");
        if (parts.length < 3) {
            return null;
        }
        String field = parts[parts.length - 1];
        int n;
        try {
            n = Integer.parseInt(parts[parts.length - 2]);
        } catch (NumberFormatException e) {
            return null;
        }
        String board = String.join("_", java.util.Arrays.copyOf(parts, parts.length - 2));
        var list = skills.board(board);
        if (n < 1 || n > list.size()) {
            return field.equals("name") ? "-" : "0";
        }
        var entry = list.get(n - 1);
        return switch (field) {
            case "name" -> entry.name();
            case "level" -> String.valueOf(entry.level());
            default -> null;
        };
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (skills != null) {
            skills.saveAll();
            skills.shutdown();
        }
        if (nexus != null) {
            getServer().getServicesManager().unregisterAll(this);
            nexus.placeholders().unregister("skills");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        skillsFile.reload();
        menus.reload();
        messages.reload();
        catalog = SkillCatalog.load(skillsFile, config, getLogger());
        skills.detectAuraSkills();
        for (Player online : getServer().getOnlinePlayers()) {
            skills.applyHealth(online);
        }
        skills.refreshBoards();
        nexus.commands().unregisterAll(this);
        SkillCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile skillsFile() {
        return skillsFile;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public SkillCatalog catalog() {
        return catalog;
    }

    public SkillService skills() {
        return skills;
    }
}
