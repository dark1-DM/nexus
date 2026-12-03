package dev.nexus.skills.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.skills.NexusSkills;
import dev.nexus.skills.PlayerSkills;
import dev.nexus.skills.Skill;
import dev.nexus.skills.SkillService;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A player's skill statistics: per skill the level, total XP, actions counted and rank; plus the power level. Works
 * for offline players (read from the database; a loading icon shows meanwhile).
 */
public final class StatsMenu extends PaginatedMenu {

    private final NexusSkills plugin;
    private final MenuTemplate template;
    private final UUID target;
    private final String targetName;
    private PlayerSkills data;

    public StatsMenu(NexusSkills plugin, Player viewer, UUID target, String targetName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("stats")), target, targetName);
    }

    private StatsMenu(NexusSkills plugin, MenuTemplate template, UUID target, String targetName) {
        super(plugin, template.title(Placeholders.of("player", targetName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.target = target;
        this.targetName = targetName;
        template.configure(this);
        PlayerSkills cached = plugin.skills().data(target);
        if (cached != null) {
            data = cached;
        } else {
            plugin.skills().repository().load(target).whenComplete((d, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                data = err != null || d == null ? new PlayerSkills() : d;
                refresh();
            }));
        }
    }

    public boolean loaded() {
        return data != null;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        if (data == null) {
            return List.of();
        }
        List<MenuItem> out = new ArrayList<>();
        boolean aura = plugin.skills().handedOver();
        for (Skill skill : plugin.catalog().all()) {
            PlayerSkills.Entry e = data.peek(skill.id());
            int level = aura ? plugin.skills().level(target, skill) : e == null ? 1 : e.level();
            int rank = plugin.skills().cachedRank(target, skill.id());
            Placeholders ph = plugin.skills().placeholders(skill, level)
                    .add("total_xp", SkillService.format(e == null ? 0 : e.total()))
                    .add("actions", e == null ? 0 : e.actions()).add("rank", rank == 0 ? "-" : String.valueOf(rank));
            out.add(MenuItem.display(ItemBuilder.retype(template.item("skill-item", ph), skill.icon())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item(data == null ? "loading-item" : "empty-item", null));
    }

    @Override
    protected void renderFrame() {
        int power = 0;
        double total = 0;
        long actions = 0;
        if (data != null) {
            for (Skill s : plugin.catalog().all()) {
                PlayerSkills.Entry e = data.peek(s.id());
                power += plugin.skills().handedOver() ? plugin.skills().level(target, s) : e == null ? 1 : e.level();
                total += e == null ? 0 : e.total();
                actions += e == null ? 0 : e.actions();
            }
        }
        int rank = plugin.skills().cachedRank(target, SkillService.POWER);
        template.apply(this, Placeholders.create().add("player", targetName).add("power", power)
                .add("total_xp", SkillService.format(total)).add("actions", actions)
                .add("power_rank", rank == 0 ? "-" : String.valueOf(rank)), Map.of());
    }
}
