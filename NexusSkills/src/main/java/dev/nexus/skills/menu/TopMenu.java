package dev.nexus.skills.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.skills.NexusSkills;
import dev.nexus.skills.Skill;
import dev.nexus.skills.SkillRepository;
import dev.nexus.skills.SkillService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Leaderboard of one skill or of the power level (sum of all levels), from the cached boards. The skill button cycles
 * through power level and every skill.
 */
public final class TopMenu extends PaginatedMenu {

    private final NexusSkills plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private String board;

    public TopMenu(NexusSkills plugin, Player viewer, String board) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("top")), viewer, board);
    }

    private TopMenu(NexusSkills plugin, MenuTemplate template, Player viewer, String board) {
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

    private String boardName(String id) {
        if (SkillService.POWER.equals(id)) {
            return plugin.messages().file().getString("leaderboard.power", "Power level");
        }
        Skill s = plugin.catalog().get(id);
        return s == null ? id : s.name();
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        List<SkillRepository.TopEntry> rows = plugin.skills().board(board);
        for (int i = 0; i < rows.size(); i++) {
            SkillRepository.TopEntry e = rows.get(i);
            Placeholders ph = Placeholders.create().add("rank", i + 1).add("player", e.name()).add("level", e.level())
                    .add("total_xp", SkillService.format(e.total())).parsed("board", boardName(board));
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
        return MenuItem.display(template.item(plugin.skills().handedOver() ? "auraskills-item" : "empty-item", null));
    }

    private String next() {
        List<String> order = new ArrayList<>();
        order.add(SkillService.POWER);
        order.addAll(plugin.catalog().ids());
        int i = order.indexOf(board);
        return order.get((i + 1) % order.size());
    }

    @Override
    protected void renderFrame() {
        int rank = plugin.skills().cachedRank(viewer.getUniqueId(), board);
        Placeholders ph = Placeholders.create().parsed("board", boardName(board)).parsed("next_board", boardName(next()))
                .add("your_rank", rank == 0 ? "-" : String.valueOf(rank))
                .add("minutes", Math.max(1, plugin.settingsFile().getLong("leaderboards.refresh-seconds", 300) / 60));
        template.apply(this, ph, Map.of("cycle-board", c -> {
            board = next();
            setPage(0);
            refresh();
        }));
        Skill s = plugin.catalog().get(board);
        for (int slot : template.slots('K')) {
            var icon = template.itemBuilder("board-item", ph).build();
            set(slot, MenuItem.of(s == null ? icon : ItemBuilder.retype(icon, s.icon()), c -> {
                board = next();
                setPage(0);
                refresh();
            }));
        }
    }
}
