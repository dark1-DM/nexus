package dev.nexus.jobs.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.jobs.Job;
import dev.nexus.jobs.JobRepository;
import dev.nexus.jobs.JobService;
import dev.nexus.jobs.NexusJobs;
import dev.nexus.jobs.PlayerJobs;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A player's job statistics: per job they ever had the level, total XP, money earned, actions and rank. Works for
 * offline players (read from the database; a loading icon shows meanwhile).
 */
public final class StatsMenu extends PaginatedMenu {

    private final NexusJobs plugin;
    private final MenuTemplate template;
    private final UUID target;
    private final String targetName;
    private List<JobRepository.Row> rows;

    public StatsMenu(NexusJobs plugin, Player viewer, UUID target, String targetName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("stats")), target, targetName);
    }

    private StatsMenu(NexusJobs plugin, MenuTemplate template, UUID target, String targetName) {
        super(plugin, template.title(Placeholders.of("player", targetName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.target = target;
        this.targetName = targetName;
        template.configure(this);
        PlayerJobs cached = plugin.jobs().data(target);
        if (cached != null) {
            rows = new ArrayList<>();
            cached.jobs.forEach((id, e) -> rows.add(new JobRepository.Row(id, e.level, e.xp, e.total, e.earned, e.actions, e.active,
                    e.joinedAt)));
        } else {
            plugin.jobs().repository().rows(target).whenComplete((r, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                rows = err != null || r == null ? List.of() : r;
                refresh();
            }));
        }
    }

    public boolean loaded() {
        return rows != null;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        if (rows == null) {
            return List.of();
        }
        List<MenuItem> out = new ArrayList<>();
        var sec = template.section();
        for (JobRepository.Row r : rows) {
            Job job = plugin.catalog().get(r.job());
            if (job == null) {
                continue;
            }
            int rank = plugin.jobs().cachedRank(target, job.id());
            Placeholders ph = plugin.jobs().placeholders(job, r.level()).add("total_xp", JobService.format(r.total()))
                    .add("earned", plugin.nexus().economy().format(r.earned())).add("actions", r.actions())
                    .add("rank", rank == 0 ? "-" : String.valueOf(rank))
                    .parsed("status", sec.getString(r.active() ? "status-member" : "status-former", ""));
            out.add(MenuItem.display(ItemBuilder.retype(template.item("job-item", ph), job.icon())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item(rows == null ? "loading-item" : "empty-item", null));
    }

    @Override
    protected void renderFrame() {
        int count = 0;
        double earned = 0;
        long actions = 0;
        if (rows != null) {
            for (JobRepository.Row r : rows) {
                count += r.active() ? 1 : 0;
                earned += r.earned();
                actions += r.actions();
            }
        }
        PlayerJobs d = plugin.jobs().data(target);
        double limit = d == null ? -1 : plugin.jobs().limit("money", d);
        template.apply(this, Placeholders.create().add("player", targetName).add("count", count)
                .add("earned", plugin.nexus().economy().format(earned)).add("actions", actions)
                .add("money_today", d == null ? "-" : plugin.nexus().economy().format(d.moneyToday))
                .add("money_limit", limit < 0 ? plugin.messages().file().getString("menu.no-limit", "no limit")
                        : plugin.nexus().economy().format(limit)), Map.of());
    }
}
