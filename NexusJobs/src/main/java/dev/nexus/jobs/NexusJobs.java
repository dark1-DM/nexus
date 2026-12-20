package dev.nexus.jobs;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.jobs.command.JobCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/** NexusJobs: jobs that pay money and job XP for actions, with levels, limits, salaries, perks and an editor. */
public class NexusJobs extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile jobsFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private JobCatalog catalog;
    private JobService jobs;
    private JobEditor editor;
    private final List<BukkitTask> timers = new ArrayList<>();
    private dev.nexus.core.util.StaggeredTask<java.util.UUID> autosave;
    private dev.nexus.core.util.StaggeredTask<java.util.UUID> salaries;
    private dev.nexus.core.util.StaggeredTask<java.util.UUID> perks;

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
        jobsFile = nexus.configs().loadContent(this, "jobs.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        catalog = JobCatalog.load(jobsFile, config, getLogger());
        try {
            jobs = new JobService(this, nexus, new JobRepository(nexus.database()));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the job tables; disabling NexusJobs.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        editor = new JobEditor(this);
        jobs.configure();
        jobs.detectJobsReborn();
        getLogger().info("Loaded " + catalog.size() + " jobs: " + String.join(", ", catalog.ids()) + ".");
        getServer().getPluginManager().registerEvents(jobs, this);
        getServer().getServicesManager().register(JobService.class, jobs, this, ServicePriority.Normal);
        getServer().getServicesManager().register(dev.nexus.core.checklist.ChecklistProvider.class, new SalaryChecklist(this), this,
                ServicePriority.Normal);
        for (Player online : getServer().getOnlinePlayers()) {
            jobs.load(online);
        }
        JobCommands.registerAll(this);
        startTimers();
        registerPlaceholders();
        nexus.modules().register(this, "jobs", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("jobs", String.valueOf(catalog().size()));
        });
    }

    private void startTimers() {
        timers.forEach(BukkitTask::cancel);
        timers.clear();
        if (autosave != null) {
            autosave.cancel();
        }
        if (salaries != null) {
            salaries.cancel();
        }
        if (perks != null) {
            perks.cancel();
        }
        long batch = Math.max(1, config.getLong("payments.batch-ticks", 40));
        timers.add(getServer().getScheduler().runTaskTimer(this, jobs::flushPayments, batch, batch));
        long saveTicks = Math.max(20, config.getLong("storage.save-every-seconds", 60) * 20);
        autosave = dev.nexus.core.util.StaggeredTask.start(this, saveTicks, 20L, 20L + dev.nexus.core.util.StaggeredTask.offset("jobs", saveTicks), jobs::loadedPlayers, jobs::save);
        long boardTicks = Math.max(200, config.getLong("leaderboards.refresh-seconds", 300) * 20);
        timers.add(getServer().getScheduler().runTaskTimer(this, jobs::refreshBoards, 100L, boardTicks));
        long salaryTicks = Math.max(1, config.getLong("salary.interval-minutes", 15)) * 60 * 20;
        // Salaries and perks run on the core staggered scheduler: each online player once per period, spread over it.
        salaries = dev.nexus.core.util.StaggeredTask.start(this, salaryTicks, 20L,
                salaryTicks + dev.nexus.core.util.StaggeredTask.offset("jobs-salary", 200), jobs::onlineIds, jobs::paySalary);
        long perkTicks = Math.max(20, config.getLong("perks.refresh-seconds", 5) * 20);
        perks = dev.nexus.core.util.StaggeredTask.start(this, perkTicks, Math.min(20L, perkTicks), perkTicks,
                jobs::onlineIds, jobs::applyPerks);
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("jobs", (player, params) -> {
            if (params.startsWith("top_")) {
                return top(params.substring(4));
            }
            if (player == null) {
                return null;
            }
            UUID uuid = player.getUniqueId();
            PlayerJobs d = jobs.data(uuid);
            switch (params) {
                case "count":
                    return String.valueOf(d == null ? 0 : d.activeCount());
                case "max":
                    Player online = player.getPlayer();
                    if (online == null) {
                        return "-";
                    }
                    int max = jobs.maxJobs(online);
                    return max == Integer.MAX_VALUE ? "∞" : String.valueOf(max);
                case "list": {
                    List<String> names = new ArrayList<>();
                    jobs.activeJobs(uuid).forEach(j -> names.add(j.name()));
                    return names.isEmpty() ? messages.file().getString("placeholder.no-jobs", "none") : String.join(", ", names);
                }
                case "money_today":
                    return d == null ? "0" : nexus.economy().format(d.moneyToday);
                case "xp_today":
                    return d == null ? "0" : JobService.format(d.xpToday);
                case "money_limit":
                case "xp_limit": {
                    double l = d == null ? -1 : jobs.limit(params.startsWith("money") ? "money" : "xp", d);
                    return l < 0 ? "∞" : params.startsWith("money") ? nexus.economy().format(l) : JobService.format(l);
                }
                case "earned_rank": {
                    int r = jobs.cachedRank(uuid, JobService.EARNED);
                    return r == 0 ? "-" : String.valueOf(r);
                }
                default:
                    break;
            }
            int cut = params.lastIndexOf('_');
            if (cut <= 0) {
                return null;
            }
            Job job = catalog.get(params.substring(0, cut));
            if (job == null) {
                return null;
            }
            PlayerJobs.Entry e = d == null ? null : d.get(job.id());
            int level = e == null ? 1 : e.level;
            return switch (params.substring(cut + 1)) {
                case "level" -> String.valueOf(level);
                case "xp" -> JobService.format(e == null ? 0 : e.xp);
                case "needed" -> level >= job.maxLevel() ? "-" : String.valueOf(job.xpFor(level));
                case "progress" -> jobs.percent(job, e);
                case "joined" -> String.valueOf(e != null && e.active);
                case "earned" -> nexus.economy().format(e == null ? 0 : e.earned);
                case "rank" -> {
                    int r = jobs.cachedRank(uuid, job.id());
                    yield r == 0 ? "-" : String.valueOf(r);
                }
                case "max" -> String.valueOf(job.maxLevel());
                default -> null;
            };
        });
    }

    /** {@code top_<job|earned>_<n>_name|level|value}. */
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
        var list = jobs.board(board);
        if (n < 1 || n > list.size()) {
            return field.equals("name") ? "-" : "0";
        }
        var entry = list.get(n - 1);
        return switch (field) {
            case "name" -> entry.name();
            case "level" -> String.valueOf(entry.level());
            case "value" -> board.equals(JobService.EARNED) ? nexus.economy().format(entry.value()) : JobService.format(entry.value());
            default -> null;
        };
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        timers.forEach(BukkitTask::cancel);
        timers.clear();
        if (autosave != null) {
            autosave.cancel();
        }
        if (salaries != null) {
            salaries.cancel();
        }
        if (perks != null) {
            perks.cancel();
        }
        if (jobs != null) {
            jobs.saveAll();
            jobs.shutdown();
        }
        if (nexus != null) {
            getServer().getServicesManager().unregisterAll(this);
            nexus.placeholders().unregister("jobs");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        jobsFile.reload();
        menus.reload();
        messages.reload();
        catalog = JobCatalog.load(jobsFile, config, getLogger());
        jobs.configure();
        jobs.detectJobsReborn();
        jobs.applyAllPerks();
        jobs.refreshBoards();
        startTimers();
        nexus.commands().unregisterAll(this);
        JobCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    /** After an editor change: rebuilds the jobs from jobs.yml (menus stay open). */
    public void rebuildCatalog() {
        catalog = JobCatalog.load(jobsFile, config, getLogger());
        jobs.applyAllPerks();
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile jobsFile() {
        return jobsFile;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public JobCatalog catalog() {
        return catalog;
    }

    public JobService jobs() {
        return jobs;
    }

    public JobEditor editor() {
        return editor;
    }
}
