package dev.nexus.rewards.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import dev.nexus.rewards.NexusRewards;
import dev.nexus.rewards.PlayerRewards;
import dev.nexus.rewards.RewardConfig;
import dev.nexus.rewards.RewardKind;
import dev.nexus.rewards.RewardService;
import dev.nexus.rewards.command.RewardCommands;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Daily reward calendar (one slot per day of the cycle) with buttons to playtime, rank, weekly and monthly rewards and the history. */
public final class RewardsMenu extends PaginatedMenu {

    private final NexusRewards plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public RewardsMenu(NexusRewards plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("rewards")), viewer);
    }

    private RewardsMenu(NexusRewards plugin, MenuTemplate template, Player viewer) {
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
        PlayerRewards d = plugin.rewards().data(viewer.getUniqueId());
        if (d == null) {
            return out;
        }
        for (RewardConfig.Entry day : plugin.rewardConfig().days()) {
            RewardService.DayState state = plugin.rewards().dayState(d, day.amount());
            Placeholders ph = Placeholders.create().add("day", day.amount()).parsed("reward", day.name())
                    .add("next", plugin.nexus().time().formatMillis(plugin.rewards().untilNextDaily(d)));
            String key = state.name().toLowerCase(Locale.ROOT).replace('_', '-');
            ItemStack base = template.item("day." + key, ph);
            ItemBuilder b = ItemBuilder.from(state == RewardService.DayState.UPCOMING || state == RewardService.DayState.TODAY
                    ? ItemBuilder.retype(base, day.icon()) : base);
            b.addLore(day.lore(), ph);
            b.addLore(template.section().getStringList("day-footer." + key), ph);
            b.amount(Math.max(1, Math.min(64, day.amount())));
            b.glow(state == RewardService.DayState.TODAY);
            out.add(MenuItem.of(b.build(), click -> {
                if (state == RewardService.DayState.TODAY) {
                    RewardCommands.claimDaily(plugin, click.player());
                    refresh();
                }
            }));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        PlayerRewards d = plugin.rewards().data(viewer.getUniqueId());
        Placeholders ph = Placeholders.create().add("player", viewer.getName());
        if (d != null) {
            ph.add("streak", plugin.rewards().currentStreak(d)).add("best", d.best()).add("total", d.total())
                    .add("next", plugin.nexus().time().formatMillis(plugin.rewards().untilNextDaily(d)))
                    .add("claimable", plugin.rewards().claimableCount(viewer));
        } else {
            ph.add("streak", "-").add("best", "-").add("total", "-").add("next", "-").add("claimable", 0);
        }
        template.apply(this, ph, Map.of(
                "today", click -> new ChecklistMenu(plugin, click.player()).parent(this).open(click.player()),
                "playtime", click -> new RewardListMenu(plugin, click.player(), RewardKind.PLAYTIME).parent(this).open(click.player()),
                "rank", click -> new RewardListMenu(plugin, click.player(), RewardKind.RANK).parent(this).open(click.player()),
                "weekly", click -> new RewardListMenu(plugin, click.player(), RewardKind.WEEKLY).parent(this).open(click.player()),
                "monthly", click -> new RewardListMenu(plugin, click.player(), RewardKind.MONTHLY).parent(this).open(click.player()),
                "history", click -> new HistoryMenu(plugin, click.player(), click.player().getUniqueId(), click.player().getName())
                        .parent(this).open(click.player())));
    }
}
