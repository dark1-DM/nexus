package dev.nexus.rewards.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.rewards.NexusRewards;
import dev.nexus.rewards.PlayerRewards;
import dev.nexus.rewards.RewardConfig;
import dev.nexus.rewards.RewardKind;
import dev.nexus.rewards.command.RewardCommands;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Playtime, rank, weekly or monthly rewards (menus.yml sections {@code playtime}, {@code rank}, {@code weekly},
 * {@code monthly}). Click a ready reward to claim it.
 */
public final class RewardListMenu extends PaginatedMenu {

    private final NexusRewards plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final RewardKind kind;

    public RewardListMenu(NexusRewards plugin, Player viewer, RewardKind kind) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection(kind.id())), viewer, kind);
    }

    private RewardListMenu(NexusRewards plugin, MenuTemplate template, Player viewer, RewardKind kind) {
        super(plugin, template.title(Placeholders.of("player", viewer.getName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.kind = kind;
        template.configure(this);
    }

    public RewardKind kind() {
        return kind;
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
        boolean showLocked = plugin.settingsFile().getBoolean("menu.show-locked-rewards", true);
        for (RewardConfig.Entry e : plugin.rewardConfig().entries(kind)) {
            Placeholders ph = Placeholders.create().parsed("reward", e.name());
            String state = switch (kind) {
                case RANK -> {
                    long left = plugin.rewards().rankRemaining(d, e);
                    ph.add("cooldown", plugin.nexus().time().formatSeconds(e.amount()))
                            .add("remaining", plugin.nexus().time().formatMillis(left));
                    yield !plugin.rewards().hasRankPermission(viewer, e) ? "locked" : left > 0 ? "waiting" : "ready";
                }
                case PLAYTIME -> {
                    int available = plugin.rewards().playtimeAvailable(viewer, d, e);
                    long missing = plugin.rewards().playtimeMissing(viewer, d, e);
                    ph.add("minutes", e.amount()).add("available", available)
                            .add("remaining", plugin.nexus().time().formatSeconds(Math.max(0, missing) * 60));
                    yield !plugin.rewards().hasRankPermission(viewer, e) ? "locked"
                            : available > 0 ? "ready" : missing < 0 ? "claimed" : "waiting";
                }
                case WEEKLY, MONTHLY -> {
                    ph.add("next", plugin.nexus().time().formatMillis(plugin.rewards().untilNextPeriod(kind)));
                    yield !plugin.rewards().hasRankPermission(viewer, e) ? "locked"
                            : plugin.rewards().periodicReady(d, kind, e) ? "ready" : "claimed";
                }
            };
            if (state.equals("locked") && !showLocked) {
                continue;
            }
            ItemStack base = ItemBuilder.retype(template.item("entry-item", ph), e.icon());
            ItemBuilder b = ItemBuilder.from(base).addLore(e.lore(), ph)
                    .addLore(template.section().getStringList("status." + state), ph).glow(state.equals("ready"));
            out.add(MenuItem.of(b.build(), click -> {
                RewardCommands.report(plugin, click.player(), plugin.rewards().claim(click.player(), kind, e), e);
                refresh();
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        Placeholders ph = Placeholders.create().add("player", viewer.getName())
                .add("playtime", plugin.nexus().time().formatSeconds(plugin.rewards().playtimeMinutes(viewer) * 60))
                .add("next", kind == RewardKind.WEEKLY || kind == RewardKind.MONTHLY
                        ? plugin.nexus().time().formatMillis(plugin.rewards().untilNextPeriod(kind)) : "");
        template.apply(this, ph, Map.of());
    }
}
