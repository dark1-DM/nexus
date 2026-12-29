package dev.nexus.jobs.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.ProgressBar;
import dev.nexus.jobs.Job;
import dev.nexus.jobs.JobActions;
import dev.nexus.jobs.JobService;
import dev.nexus.jobs.NexusJobs;
import dev.nexus.jobs.PlayerJobs;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Job selection: every job with the player's level, progress and whether they can join. Left-click joins (after a
 * confirmation) or, for a job they have, opens its details; right-click always opens the details.
 */
public final class JobsMenu extends PaginatedMenu {

    private final NexusJobs plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private boolean mineOnly;
    private boolean byLevel;

    public JobsMenu(NexusJobs plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("jobs")), viewer);
    }

    private JobsMenu(NexusJobs plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(Placeholders.of("player", viewer.getName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        List<Job> jobs = new ArrayList<>(plugin.catalog().all());
        if (mineOnly) {
            jobs.removeIf(j -> !plugin.jobs().isIn(viewer.getUniqueId(), j));
        }
        if (byLevel) {
            jobs.sort(java.util.Comparator.comparingInt((Job j) -> plugin.jobs().level(viewer.getUniqueId(), j)).reversed());
        }
        for (Job job : jobs) {
            Placeholders ph = jobPlaceholders(plugin, viewer, job);
            ItemBuilder b = template.itemBuilder("job-item", ph);
            boolean joined = plugin.jobs().isIn(viewer.getUniqueId(), job);
            if (joined && template.section().getBoolean("joined-glow", true)) {
                b.glow(true);
            }
            var item = withDescription(plugin, viewer, ItemBuilder.retype(b.build(), job.icon()), job, ph);
            out.add(MenuItem.of(item, MenuItem.clicksIf(!joined, click -> {
                if (click.isRight() || joined) {
                    new JobMenu(plugin, viewer, job).parent(this).open(viewer);
                } else {
                    confirmJoin(plugin, viewer, job, this);
                }
            }, ClickType.RIGHT)));
        }
        return out;
    }

    /** Asks "Join <job>?" and joins on confirm, then reopens {@code back}. */
    static void confirmJoin(NexusJobs plugin, Player viewer, Job job, Menu back) {
        ConfirmMenu.builder(plugin).question(plugin.messages().file().getString("join.question", "Join <job>?"))
                .placeholders(Placeholders.create().parsed("job", job.name()))
                .infoItem(ItemBuilder.of(job.icon()).name(job.name()).build())
                .onConfirm(p -> {
                    JobActions.join(plugin, p, job);
                    back.open(p);
                })
                .onCancel(back::open)
                .open(viewer);
    }

    static org.bukkit.inventory.ItemStack withDescription(NexusJobs plugin, Player viewer, org.bukkit.inventory.ItemStack item,
                                                          Job job, Placeholders ph) {
        var meta = item.getItemMeta();
        List<Component> lore = new ArrayList<>();
        for (String line : job.description()) {
            lore.add(plugin.messages().format(line, ph, viewer));
        }
        if (meta.lore() != null) {
            lore.addAll(meta.lore());
        }
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    /** Placeholders for one job of one player, shared by the job menus. */
    static Placeholders jobPlaceholders(NexusJobs plugin, Player viewer, Job job) {
        JobService s = plugin.jobs();
        PlayerJobs d = s.data(viewer.getUniqueId());
        PlayerJobs.Entry e = d == null ? null : d.get(job.id());
        int level = e == null ? 1 : e.level;
        double xp = e == null ? 0 : e.xp;
        boolean max = level >= job.maxLevel();
        int pct = Integer.parseInt(s.percent(job, e));
        int rank = s.cachedRank(viewer.getUniqueId(), job.id());
        var msgs = plugin.messages().file();
        String status;
        if (s.handedOver()) {
            status = msgs.getString("status.paused", "");
        } else if (e != null && e.active) {
            status = msgs.getString("status.joined", "");
        } else if (!s.canUse(viewer, job)) {
            status = msgs.getString("status.locked", "");
        } else if (d != null && d.activeCount() >= s.maxJobs(viewer)) {
            status = msgs.getString("status.full", "");
        } else {
            status = msgs.getString("status.can-join", "");
        }
        double salary = job.salaryAt(level);
        return s.placeholders(job, level).add("xp", JobService.format(xp)).add("needed", max ? "-" : String.valueOf(job.xpFor(level)))
                .add("percent", pct).parsed("bar", ProgressBar.render(plugin.settingsFile(), pct))
                .add("rank", rank == 0 ? "-" : String.valueOf(rank)).parsed("status", status)
                .add("salary", salary <= 0 || !plugin.settingsFile().getBoolean("salary.enabled", true)
                        ? msgs.getString("menu.no-salary", "none") : plugin.nexus().economy().format(salary))
                .add("members", s.members(job.id()))
                .add("income_bonus", JobService.format(job.incomeBonus() * Math.max(0, level - 1)));
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        JobService s = plugin.jobs();
        PlayerJobs d = s.data(viewer.getUniqueId());
        int max = s.maxJobs(viewer);
        double limit = d == null ? -1 : s.limit("money", d);
        Placeholders ph = Placeholders.create().add("player", viewer.getName()).add("count", d == null ? 0 : d.activeCount())
                .add("max", max == Integer.MAX_VALUE ? "∞" : String.valueOf(max))
                .add("money_today", plugin.nexus().economy().format(d == null ? 0 : d.moneyToday))
                .add("money_limit", limit < 0 ? plugin.messages().file().getString("menu.no-limit", "no limit")
                        : plugin.nexus().economy().format(limit));
        var msgs = plugin.messages().file();
        ph.add("filter", msgs.getString(mineOnly ? "menu.filter-mine" : "menu.filter-all", mineOnly ? "my jobs" : "all jobs"))
                .add("order", msgs.getString(byLevel ? "menu.order-level" : "menu.order-default", byLevel ? "highest level" : "default"));
        template.apply(this, ph, Map.of(
                "my-jobs", c -> {
                    mineOnly = !mineOnly;
                    setPage(0);
                    refresh();
                },
                "sort", c -> {
                    byLevel = !byLevel;
                    setPage(0);
                    refresh();
                },
                "leaderboard", c -> new TopMenu(plugin, viewer, JobService.EARNED).parent(this).open(viewer),
                "stats", c -> new StatsMenu(plugin, viewer, viewer.getUniqueId(), viewer.getName()).parent(this).open(viewer)));
    }
}
