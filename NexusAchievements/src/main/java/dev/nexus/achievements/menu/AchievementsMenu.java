package dev.nexus.achievements.menu;

import dev.nexus.achievements.Achievement;
import dev.nexus.achievements.NexusAchievements;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.ProgressBar;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** All achievements with progress (Mode.ALL) or the titles a player has earned, click to wear one (Mode.TITLES). */
public final class AchievementsMenu extends PaginatedMenu {

    public enum Mode { ALL, TITLES }

    private final NexusAchievements plugin;
    private final MenuTemplate template;
    private final Mode mode;
    private Player viewer;

    public AchievementsMenu(NexusAchievements plugin, Mode mode) {
        this(plugin, mode, MenuTemplate.from(plugin.menus().getSection(mode == Mode.ALL ? "achievements" : "titles")));
    }

    private AchievementsMenu(NexusAchievements plugin, Mode mode, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.mode = mode;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        this.viewer = player;
        refresh();
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        if (viewer == null) {
            return out;
        }
        var service = plugin.service();
        var id = viewer.getUniqueId();
        for (Achievement a : service.catalog().all()) {
            boolean done = service.done(id, a.id());
            if (mode == Mode.TITLES && (!done || a.title().isBlank())) {
                continue;
            }
            if (a.hidden() && !done) {
                continue;
            }
            long have = Math.min(a.amount(), service.progress(id, a.id()));
            int percent = (int) (have * 100 / a.amount());
            Placeholders ph = Placeholders.create().add("achievement", a.name()).add("category", a.category()).parsed("title", a.title())
                    .add("progress", String.valueOf(have)).add("amount", String.valueOf(a.amount()))
                    .add("bar", ProgressBar.render(10, "<#5CE1A0>|", "<dark_gray>|", percent)).add("percent", String.valueOf(percent));
            String base = mode == Mode.TITLES ? (a.id().equals(service.chosenTitleId(id)) ? "worn-item" : "title-item") : done ? "done-item" : "open-item";
            ItemBuilder b = ItemBuilder.of(a.icon()).name(template.text(base + ".name", "<white><achievement>"), ph)
                    .lore(withDescription(template.lines(base + ".lore"), a), ph).glow(done);
            out.add(MenuItem.of(b.build(), click -> {
                if (mode == Mode.TITLES) {
                    service.selectTitle(click.player(), a.id().equals(service.chosenTitleId(click.player().getUniqueId())) ? "" : a.id());
                    refresh();
                }
            }));
        }
        if (out.isEmpty()) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    private static List<String> withDescription(List<String> lore, Achievement a) {
        List<String> out = new ArrayList<>();
        for (String line : lore) {
            if (line.contains("<description>")) {
                a.description().forEach(d -> out.add("<gray>" + d));
            } else {
                out.add(line);
            }
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of(
                "all", click -> new AchievementsMenu(plugin, Mode.ALL).open(click.player()),
                "titles", click -> new AchievementsMenu(plugin, Mode.TITLES).open(click.player())));
    }
}
