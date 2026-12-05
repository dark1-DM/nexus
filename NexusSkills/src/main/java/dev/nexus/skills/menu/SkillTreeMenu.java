package dev.nexus.skills.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.skills.NexusSkills;
import dev.nexus.skills.Skill;
import dev.nexus.skills.SkillService;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The ability tree of one skill: a branch (row) for each passive bonus, with milestone nodes spread over the level
 * range, and one branch for the level rewards. Nodes show as done, next or locked for the viewing player.
 */
public final class SkillTreeMenu extends Menu {

    /** Row symbols of the bonus branches in the layout; 'r' is the rewards branch. */
    private static final char[] BRANCHES = {'1', '2', '3'};

    private final NexusSkills plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final Skill skill;

    public SkillTreeMenu(NexusSkills plugin, Player viewer, Skill skill) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("tree")), viewer, skill);
    }

    private SkillTreeMenu(NexusSkills plugin, MenuTemplate template, Player viewer, Skill skill) {
        super(plugin, template.title(Placeholders.create().parsed("skill", skill.name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.skill = skill;
        template.configure(this);
    }

    /** The milestone levels of a bonus branch: {@code count} levels spread evenly up to the maximum level. */
    public static List<Integer> milestones(Skill skill, int count) {
        List<Integer> levels = new ArrayList<>();
        for (int k = 1; k <= count; k++) {
            int level = Math.max(2, (int) Math.round(skill.maxLevel() * (k / (double) count)));
            if (levels.isEmpty() || level > levels.get(levels.size() - 1)) {
                levels.add(Math.min(level, skill.maxLevel()));
            }
        }
        return levels;
    }

    /** The levels that give a reward, starting a little before the player's level, at most {@code count}. */
    public static List<Integer> rewardLevels(Skill skill, int current, int count) {
        List<Integer> all = new ArrayList<>();
        for (int lv = 2; lv <= skill.maxLevel(); lv++) {
            if (!skill.rewards().display(lv).isEmpty()) {
                all.add(lv);
            }
        }
        int first = 0;
        while (first < all.size() && all.get(first) <= current) {
            first++;
        }
        int from = Math.max(0, first - 2);
        return all.subList(from, Math.min(all.size(), from + count));
    }

    @Override
    protected void render() {
        int current = plugin.skills().level(viewer.getUniqueId(), skill);
        Placeholders ph = SkillsMenu.skillPlaceholders(plugin, viewer, skill);
        template.apply(this, ph, Map.of());
        ItemBuilder info = template.itemBuilder("info-item", ph);
        for (int slot : template.slots('I')) {
            set(slot, MenuItem.display(ItemBuilder.retype(info.build(), skill.icon())));
        }
        for (int b = 0; b < BRANCHES.length; b++) {
            List<Integer> slots = template.slots(BRANCHES[b]);
            if (b >= skill.bonuses().size() || plugin.skills().handedOver()) {
                slots.forEach(s -> set(s, MenuItem.display(template.item("empty-node", null))));
                continue;
            }
            Skill.Bonus bonus = skill.bonuses().get(b);
            String fmt = plugin.messages().file().getString("bonus.names." + bonus.type().id(), bonus.type().id() + " <value>");
            List<Integer> levels = milestones(skill, slots.size());
            boolean nextTaken = false;
            for (int i = 0; i < slots.size(); i++) {
                if (i >= levels.size()) {
                    set(slots.get(i), MenuItem.display(template.item("empty-node", null)));
                    continue;
                }
                int level = levels.get(i);
                String state = level <= current ? "unlocked" : !nextTaken ? "next" : "locked";
                nextTaken |= !state.equals("unlocked");
                String value = fmt.replace("<value>", SkillService.format(Math.round(bonus.value(level) * 10) / 10.0));
                Placeholders node = Placeholders.create().parsed("skill", skill.name()).add("level", level)
                        .parsed("bonus", value).add("levels_left", Math.max(0, level - current));
                set(slots.get(i), MenuItem.display(template.item("node." + state, node)));
            }
        }
        List<Integer> rewardSlots = template.slots('r');
        List<Integer> rewardLevels = rewardLevels(skill, current, rewardSlots.size());
        boolean nextTaken = false;
        for (int i = 0; i < rewardSlots.size(); i++) {
            if (i >= rewardLevels.size()) {
                set(rewardSlots.get(i), MenuItem.display(template.item("empty-node", null)));
                continue;
            }
            int level = rewardLevels.get(i);
            String state = level <= current ? "unlocked" : !nextTaken ? "next" : "locked";
            nextTaken |= !state.equals("unlocked");
            Placeholders node = Placeholders.create().parsed("skill", skill.name()).add("level", level)
                    .parsed("bonus", "").add("levels_left", Math.max(0, level - current));
            ItemBuilder b = template.itemBuilder("reward." + state, node);
            var item = b.build();
            var meta = item.getItemMeta();
            List<Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
            for (String line : skill.rewards().display(level)) {
                lore.add(plugin.messages().format(plugin.messages().file()
                        .getString("level-menu.reward-line", "<gray>• <line>").replace("<line>", line), node, viewer));
            }
            meta.lore(lore);
            item.setItemMeta(meta);
            set(rewardSlots.get(i), MenuItem.display(item));
        }
    }
}
