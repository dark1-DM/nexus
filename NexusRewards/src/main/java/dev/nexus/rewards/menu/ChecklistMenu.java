package dev.nexus.rewards.menu;

import dev.nexus.core.checklist.ChecklistEntry;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.rewards.NexusRewards;
import dev.nexus.rewards.checklist.DailyChecklist;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The daily checklist (menus.yml section {@code checklist}): what is ready today from every plugin, with one button that
 * claims all of it. Plugin actions: claim-all, calendar.
 */
public final class ChecklistMenu extends PaginatedMenu {

    private final NexusRewards plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public ChecklistMenu(NexusRewards plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("checklist")), viewer);
    }

    private ChecklistMenu(NexusRewards plugin, MenuTemplate template, Player viewer) {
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
        for (DailyChecklist.Section section : plugin.checklist().sections(viewer)) {
            for (ChecklistEntry e : section.entries()) {
                String state = e.state().name().toLowerCase(Locale.ROOT);
                Placeholders ph = Placeholders.create().parsed("entry", e.name())
                        .add("money", plugin.nexus().economy().format(e.money()));
                ItemStack base = ItemBuilder.retype(template.item("entry." + state, ph), e.icon());
                ItemBuilder b = ItemBuilder.from(base).addLore(e.lore(), ph)
                        .addLore(template.section().getStringList("entry-footer." + state), ph)
                        .glow(e.state() == ChecklistEntry.State.READY);
                out.add(MenuItem.display(b.build()));
            }
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        DailyChecklist checklist = plugin.checklist();
        int streak = checklist.streak(viewer);
        Placeholders ph = Placeholders.create().add("player", viewer.getName())
                .add("ready", checklist.ready(viewer))
                .add("streak", streak)
                .add("percent", (long) Math.floor(checklist.percentFor(streak)))
                .add("next_percent", (long) Math.floor(checklist.percentFor(streak + 1)))
                .add("min", checklist.minClaimed())
                .add("max_percent", (long) Math.floor(checklist.percentFor(Integer.MAX_VALUE / 2)));
        template.apply(this, ph, Map.of(
                "claim-all", click -> {
                    checklist.claimAll(click.player());
                    refresh();
                },
                "calendar", click -> new RewardsMenu(plugin, click.player()).parent(this).open(click.player())));
    }
}
