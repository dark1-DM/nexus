package dev.nexus.jobs.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.jobs.Job;
import dev.nexus.jobs.JobRepository;
import dev.nexus.jobs.JobService;
import dev.nexus.jobs.NexusJobs;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Leaderboard of one job (level, then XP) or of money earned from all jobs, from the cached boards. */
public final class TopMenu extends PaginatedMenu {

    private final NexusJobs plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private String board;

    public TopMenu(NexusJobs plugin, Player viewer, String board) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("top")), viewer, board);
    }

    private TopMenu(NexusJobs plugin, MenuTemplate template, Player viewer, String board) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.board = board;
        template.configure(this);
    }

    public String board() {
        return board;
    }

    String boardName(String id) {
        if (JobService.EARNED.equals(id)) {
            return plugin.messages().file().getString("leaderboard.earned", "Money earned");
        }
        Job j = plugin.catalog().get(id);
        return j == null ? id : j.name();
    }

    String value(String id, JobRepository.TopEntry e) {
        return JobService.EARNED.equals(id) ? plugin.nexus().economy().format(e.value()) : JobService.format(e.value()) + " XP";
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        List<JobRepository.TopEntry> rows = plugin.jobs().board(board);
        for (int i = 0; i < rows.size(); i++) {
            JobRepository.TopEntry e = rows.get(i);
            Placeholders ph = Placeholders.create().add("rank", i + 1).add("player", e.name()).add("level", e.level())
                    .add("value", value(board, e)).parsed("board", boardName(board));
            var item = template.item(e.uuid().equals(viewer.getUniqueId()) ? "you-item" : "entry-item", ph);
            if (item.getType() == Material.PLAYER_HEAD && item.getItemMeta() instanceof SkullMeta skull) {
                skull.setOwningPlayer(Bukkit.getOfflinePlayer(e.uuid()));
                item.setItemMeta(skull);
            }
            out.add(MenuItem.display(item));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    private String next() {
        List<String> order = new ArrayList<>();
        order.add(JobService.EARNED);
        order.addAll(plugin.catalog().ids());
        int i = order.indexOf(board);
        return order.get((i + 1) % order.size());
    }

    @Override
    protected void renderFrame() {
        int rank = plugin.jobs().cachedRank(viewer.getUniqueId(), board);
        Placeholders ph = Placeholders.create().parsed("board", boardName(board)).parsed("next_board", boardName(next()))
                .add("your_rank", rank == 0 ? "-" : String.valueOf(rank))
                .add("minutes", Math.max(1, plugin.settingsFile().getLong("leaderboards.refresh-seconds", 300) / 60));
        Runnable cycle = () -> {
            board = next();
            setPage(0);
            refresh();
        };
        template.apply(this, ph, Map.of("cycle-board", c -> cycle.run()));
        Job j = plugin.catalog().get(board);
        for (int slot : template.slots('K')) {
            var icon = template.itemBuilder("board-item", ph).build();
            set(slot, MenuItem.of(j == null ? icon : ItemBuilder.retype(icon, j.icon()), c -> cycle.run()));
        }
    }
}
