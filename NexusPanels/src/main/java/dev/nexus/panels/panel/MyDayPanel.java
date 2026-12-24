package dev.nexus.panels.panel;

import dev.nexus.core.checklist.ChecklistEntry;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.panels.Lookup;
import dev.nexus.panels.NexusPanels;
import dev.nexus.panels.PanelMenu;
import dev.nexus.rewards.NexusRewards;
import dev.nexus.rewards.checklist.DailyChecklist;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Today at a glance: the daily checklist (one row per plugin that adds to it) next to the quest summary, with the
 * claim button of the checklist. The lists and the claiming itself belong to NexusRewards; this panel only shows them.
 */
public final class MyDayPanel extends PanelMenu {

    /** How many entries, per state, one provider tile counts and lists. */
    private record Counts(int ready, int waiting, int done) {
        int total() {
            return ready + waiting + done;
        }
    }

    public MyDayPanel(NexusPanels plugin) {
        super(plugin, "myday", null);
    }

    private DailyChecklist checklist() {
        return plugin.getServer().getPluginManager().getPlugin("NexusRewards") instanceof NexusRewards rewards ? rewards.checklist() : null;
    }

    private static Counts count(List<ChecklistEntry> entries) {
        int ready = 0;
        int waiting = 0;
        int done = 0;
        for (ChecklistEntry e : entries) {
            switch (e.state()) {
                case READY -> ready++;
                case WAITING -> waiting++;
                case DONE -> done++;
            }
        }
        return new Counts(ready, waiting, done);
    }

    @Override
    protected NexusPanels.Kind kind() {
        return NexusPanels.Kind.MYDAY;
    }

    @Override
    protected Placeholders values() {
        Player viewer = viewer();
        int ready = 0;
        int waiting = 0;
        int done = 0;
        int streak = 0;
        DailyChecklist list = checklist();
        if (list != null && viewer != null) {
            for (DailyChecklist.Section s : list.sections(viewer)) {
                Counts c = count(s.entries());
                ready += c.ready();
                waiting += c.waiting();
                done += c.done();
            }
            streak = list.streak(viewer);
        }
        return Placeholders.create()
                .add("ready", ready).add("waiting", waiting).add("done", done).add("streak", streak)
                .add("questlevel", Lookup.value(plugin, viewer, "quests_level"))
                .add("xp", Lookup.value(plugin, viewer, "quests_xp"))
                .add("xpneeded", Lookup.value(plugin, viewer, "quests_xp_needed"))
                .add("claimable", Lookup.value(plugin, viewer, "quests_claimable"))
                .add("dailydone", Lookup.value(plugin, viewer, "quests_daily_completed"))
                .add("weeklydone", Lookup.value(plugin, viewer, "quests_weekly_completed"))
                .add("dailyreset", Lookup.value(plugin, viewer, "quests_daily_reset"))
                .add("weeklyreset", Lookup.value(plugin, viewer, "quests_weekly_reset"));
    }

    @Override
    protected Map<String, Consumer<MenuClick>> actions() {
        return Map.of("claim-all", click -> {
            DailyChecklist list = checklist();
            if (list != null) {
                list.claimAll(click.player());
                refresh();
            }
        });
    }

    /** One tile per provider, in the order the checklist uses. */
    @Override
    protected void renderExtra() {
        Player viewer = viewer();
        DailyChecklist list = checklist();
        if (viewer == null || list == null) {
            return;
        }
        List<Integer> slots = template.slots('.');
        int i = 0;
        for (DailyChecklist.Section section : list.sections(viewer)) {
            if (i >= slots.size()) {
                break;
            }
            Counts counts = count(section.entries());
            Material icon = section.entries().getFirst().icon();
            for (ChecklistEntry e : section.entries()) {
                if (e.state() == ChecklistEntry.State.READY) {
                    icon = e.icon();
                    break;
                }
            }
            Placeholders ph = Placeholders.create().add("source", titleCase(section.provider().id()))
                    .add("ready", counts.ready()).add("waiting", counts.waiting()).add("done", counts.done()).add("total", counts.total());
            List<String> lore = new ArrayList<>(template.lines("provider-item.lore"));
            for (ChecklistEntry e : section.entries()) {
                String mark = plugin.messages().text("mark." + e.state().name().toLowerCase(java.util.Locale.ROOT), "-", viewer());
                lore.add(mark + " <white>" + e.name());
            }
            ItemBuilder tile = ItemBuilder.of(icon).name(template.text("provider-item.name", "<white><source>"), ph).lore(lore, ph);
            set(slots.get(i++), tile.build(), click -> run(click.player(), template.text("provider-item.command", "rewards today")));
        }
    }

    private static String titleCase(String id) {
        return id.isEmpty() ? id : Character.toUpperCase(id.charAt(0)) + id.substring(1);
    }
}
