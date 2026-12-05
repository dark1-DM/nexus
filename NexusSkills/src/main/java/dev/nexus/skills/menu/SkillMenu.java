package dev.nexus.skills.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.skills.NexusSkills;
import dev.nexus.skills.Skill;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One skill's level path: a slot per level with its rewards, unlocked levels shown as done. Opens on the page of the
 * player's current level.
 */
public final class SkillMenu extends PaginatedMenu {

    private final NexusSkills plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final Skill skill;

    public SkillMenu(NexusSkills plugin, Player viewer, Skill skill) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("skill")), viewer, skill);
    }

    private SkillMenu(NexusSkills plugin, MenuTemplate template, Player viewer, Skill skill) {
        super(plugin, template.title(Placeholders.create().parsed("skill", skill.name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.skill = skill;
        template.configure(this);
        int perPage = Math.max(1, template.slots('.').size());
        int level = plugin.skills().level(viewer.getUniqueId(), skill);
        setPage(Math.max(0, (Math.min(level + 1, skill.maxLevel()) - 2) / perPage));
    }

    public Skill skill() {
        return skill;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        int current = plugin.skills().level(viewer.getUniqueId(), skill);
        List<MenuItem> out = new ArrayList<>();
        for (int lv = 2; lv <= skill.maxLevel(); lv++) {
            String state = lv <= current ? "unlocked" : lv == current + 1 ? "next" : "locked";
            List<String> rewardLines = new ArrayList<>(skill.rewards().display(lv));
            Placeholders ph = plugin.skills().placeholders(skill, lv)
                    .add("xp_total", needed(lv)).parsed("bonuses", SkillsMenu.bonusText(plugin, skill, lv));
            ItemBuilder b = template.itemBuilder("level." + state, ph);
            var item = b.build();
            item.setAmount(Math.max(1, Math.min(64, lv)));
            var meta = item.getItemMeta();
            List<net.kyori.adventure.text.Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
            if (!rewardLines.isEmpty()) {
                plugin.messages().raw("level-menu.rewards-header").forEach(l -> lore.add(plugin.messages().format(l, ph, viewer)));
                for (String line : rewardLines) {
                    lore.add(plugin.messages().format(plugin.messages().file().getString("level-menu.reward-line", "<gray>• <line>")
                            .replace("<line>", line), ph, viewer));
                }
            }
            meta.lore(lore);
            item.setItemMeta(meta);
            out.add(MenuItem.display(item));
        }
        return out;
    }

    /** Total XP from level 1 to this level. */
    private String needed(int level) {
        long sum = 0;
        for (int l = 1; l < level; l++) {
            sum += skill.xpFor(l);
        }
        return String.valueOf(sum);
    }

    @Override
    protected void renderFrame() {
        Placeholders ph = SkillsMenu.skillPlaceholders(plugin, viewer, skill);
        ItemBuilder info = template.itemBuilder("info-item", ph);
        template.apply(this, ph, Map.of(
                "leaderboard", c -> new TopMenu(plugin, viewer, skill.id()).parent(this).open(viewer),
                "tree", c -> new SkillTreeMenu(plugin, viewer, skill).parent(this).open(viewer)));
        for (int slot : template.slots('I')) {
            set(slot, MenuItem.display(ItemBuilder.retype(info.build(), skill.icon())));
        }
    }
}
