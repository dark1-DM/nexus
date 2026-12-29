package dev.nexus.quests.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.ProgressBar;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.quests.NexusQuests;
import dev.nexus.quests.Objective;
import dev.nexus.quests.PlayerQuests;
import dev.nexus.quests.Quest;
import dev.nexus.quests.QuestCategory;
import dev.nexus.quests.QuestProgress;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds quest items for the quest list and NPC menus. States: available (click: accept), locked, in-progress
 * (shift-right: abandon an accepted quest), completed (click: claim, or a hint to see the NPC), claimed and cooldown.
 */
final class QuestEntries {

    private QuestEntries() {
    }

    static MenuItem item(NexusQuests plugin, MenuTemplate template, Player viewer, PlayerQuests d, Quest q, boolean atNpc, Menu menu) {
        var quests = plugin.quests();
        boolean accepted = !q.needsAccept() || quests.accepted(d, q);
        QuestProgress p = accepted && quests.unlocked(viewer, d, q) || accepted && q.needsAccept() ? quests.progress(d, q) : null;
        String state;
        if (p == null) {
            state = quests.unlocked(viewer, d, q) ? (quests.cooldownLeft(d, q) > 0 ? "cooldown" : "available") : "locked";
        } else if (p.isClaimed()) {
            state = q.category() == QuestCategory.REPEATABLE && quests.cooldownLeft(d, q) > 0 ? "cooldown" : "claimed";
        } else if (p.isCompleted()) {
            state = q.turnInAtNpc() && !atNpc ? "turn-in" : "completed";
        } else {
            state = "in-progress";
        }
        Placeholders ph = quests.placeholders(q).add("time", plugin.nexus().time().formatMillis(quests.cooldownLeft(d, q)))
                .add("completions", d.completions(q.id()));
        ItemBuilder b = ItemBuilder.from(ItemBuilder.retype(template.item("quest-item." + state, ph), q.icon()));
        b.addLore(q.description(), ph);
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < q.objectives().size(); i++) {
            Objective o = q.objectives().get(i);
            int current = p == null ? 0 : p.count(i);
            lines.add(template.section().getString("objective-line", "<gray>• <objective>: <current>/<amount> <bar>")
                    .replace("<objective>", quests.objectiveText(o))
                    .replace("<current>", String.valueOf(current))
                    .replace("<amount>", String.valueOf(o.amount()))
                    .replace("<bar>", ProgressBar.render(Math.max(1, template.section().getInt("progress-bar.length", 10)),
                            template.section().getString("progress-bar.filled", "<#5CE1A0>|"),
                            template.section().getString("progress-bar.empty", "<dark_gray>|"),
                            o.amount() <= 0 ? 100 : (int) Math.min(100, (long) current * 100 / o.amount()))));
        }
        b.addLore(lines, ph);
        if (!q.rewards().isEmpty() || q.questXp() > 0) {
            ph.add("reward", q.rewards().summary(plugin.nexus(), plugin.messages().file().getString("format.items", "items"),
                    plugin.messages().file().getString("format.levels", "levels")));
            b.addLore(template.section().getStringList(q.rewards().isEmpty() ? "xp-lore" : "reward-lore"), ph);
        }
        if (state.equals("locked")) {
            List<String> why = new ArrayList<>();
            if (q.minLevel() > quests.level(d)) {
                why.add(template.section().getString("locked-level", "<#FF5C7A>Needs quest level <min_level>"));
            }
            for (String r : q.requires()) {
                if (!quests.everCompleted(d, r)) {
                    Quest req = plugin.catalog().get(r);
                    why.add(template.section().getString("locked-quest", "<#FF5C7A>Finish <required> first")
                            .replace("<required>", req == null ? r : req.name()));
                }
            }
            b.addLore(why, ph);
        }
        List<String> footer = new ArrayList<>(template.section().getStringList("footer." + state));
        if (state.equals("in-progress") && q.needsAccept()) {
            footer.addAll(template.section().getStringList("footer.abandon"));
        }
        if (state.equals("available") && q.hasNpc() && !atNpc && !plugin.settingsFile().getBoolean("npcs.accept-anywhere", false)) {
            footer = new ArrayList<>(template.section().getStringList("footer.available-npc"));
        }
        b.addLore(footer, ph);
        b.glow(state.equals("completed") || state.equals("available"));
        String finalState = state;
        return MenuItem.of(b.build(), MenuItem.clicksIf(state.equals("in-progress") && q.needsAccept(), click -> {
            switch (finalState) {
                case "completed" -> quests.claim(click.player(), q, true, atNpc);
                case "available" -> quests.accept(click.player(), q, atNpc, true);
                case "in-progress" -> {
                    if (click.isShift() && click.isRight() && q.needsAccept()) {
                        quests.abandon(click.player(), q, true);
                    }
                }
                case "turn-in" -> plugin.messages().send(click.player(), "error.at-npc", quests.placeholders(q));
                default -> {
                    return;
                }
            }
            menu.refresh();
        }, ClickType.SHIFT_RIGHT));
    }
}
