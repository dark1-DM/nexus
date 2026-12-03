package dev.nexus.skills.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.skills.NexusSkills;
import dev.nexus.skills.Skill;
import dev.nexus.skills.SkillService;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every skill with its level and progress bar; click one for its level path. Buttons: leaderboards, statistics. */
public final class SkillsMenu extends PaginatedMenu {

    private final NexusSkills plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public SkillsMenu(NexusSkills plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("skills")), viewer);
    }

    private SkillsMenu(NexusSkills plugin, MenuTemplate template, Player viewer) {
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
        for (Skill skill : plugin.catalog().all()) {
            if (!skill.permission().isEmpty() && !plugin.nexus().permissions().has(viewer, skill.permission())) {
                continue;
            }
            Placeholders ph = skillPlaceholders(plugin, viewer, skill);
            ItemBuilder b = template.itemBuilder("skill-item", ph);
            var item = ItemBuilder.retype(b.build(), skill.icon());
            var meta = item.getItemMeta();
            List<net.kyori.adventure.text.Component> lore = new ArrayList<>();
            for (String line : skill.description()) {
                lore.add(plugin.messages().format(line, ph, viewer));
            }
            if (meta.lore() != null) {
                lore.addAll(meta.lore());
            }
            meta.lore(lore);
            item.setItemMeta(meta);
            out.add(MenuItem.of(item, click -> new SkillMenu(plugin, viewer, skill).parent(this).open(viewer)));
        }
        return out;
    }

    /** Placeholders for one skill of one player, shared by the skill menus. */
    static Placeholders skillPlaceholders(NexusSkills plugin, Player viewer, Skill skill) {
        SkillService s = plugin.skills();
        int level = s.level(viewer.getUniqueId(), skill);
        double xp = s.xp(viewer.getUniqueId(), skill);
        boolean max = level >= skill.maxLevel();
        long needed = max ? 0 : skill.xpFor(level);
        int pct = max ? 100 : (int) Math.floor(100.0 * xp / Math.max(1, needed));
        int rank = s.cachedRank(viewer.getUniqueId(), skill.id());
        return s.placeholders(skill, level).add("xp", SkillService.format(xp))
                .add("needed", max ? "-" : String.valueOf(needed)).add("percent", pct)
                .parsed("bar", bar(plugin, pct)).add("rank", rank == 0 ? "-" : String.valueOf(rank))
                .parsed("bonuses", bonusText(plugin, skill, level));
    }

    static String bar(NexusSkills plugin, int percent) {
        return dev.nexus.core.util.ProgressBar.render(plugin.settingsFile(), percent);
    }

    static String bonusText(NexusSkills plugin, Skill skill, int level) {
        if (skill.bonuses().isEmpty() || plugin.skills().handedOver()) {
            return plugin.messages().file().getString("bonus.none", "<dark_gray>none");
        }
        List<String> parts = new ArrayList<>();
        for (Skill.Bonus b : skill.bonuses()) {
            String fmt = plugin.messages().file().getString("bonus.names." + b.type().id(), b.type().id() + " <value>");
            parts.add(fmt.replace("<value>", SkillService.format(Math.round(b.value(level) * 10) / 10.0)));
        }
        return String.join("<gray>, ", parts);
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        SkillService s = plugin.skills();
        int rank = s.cachedRank(viewer.getUniqueId(), SkillService.POWER);
        Placeholders ph = Placeholders.create().add("player", viewer.getName())
                .add("power", s.powerLevel(viewer.getUniqueId())).add("power_rank", rank == 0 ? "-" : String.valueOf(rank))
                .add("skills", plugin.catalog().size())
                .parsed("source", plugin.messages().file().getString(s.handedOver() ? "source.auraskills" : "source.nexus", ""));
        template.apply(this, ph, Map.of(
                "leaderboard", c -> new TopMenu(plugin, viewer, SkillService.POWER).parent(this).open(viewer),
                "stats", c -> new StatsMenu(plugin, viewer, viewer.getUniqueId(), viewer.getName()).parent(this).open(viewer)));
    }
}
