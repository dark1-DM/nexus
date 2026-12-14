package dev.nexus.exploration.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.exploration.Catalog;
import dev.nexus.exploration.ExplorationService;
import dev.nexus.exploration.NexusExploration;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** The codex: one item per page with a progress bar; a click opens the page. */
public final class CodexMenu extends PaginatedMenu {

    private final NexusExploration plugin;
    private final MenuTemplate template;

    public CodexMenu(NexusExploration plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("codex")));
    }

    private CodexMenu(NexusExploration plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    static String bar(int found, int total) {
        int filled = total == 0 ? 0 : Math.round(10f * found / total);
        return "<#5CE1A0>" + "|".repeat(filled) + "<dark_gray>" + "|".repeat(10 - filled);
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        if (viewer == null) {
            return out;
        }
        ExplorationService service = plugin.service();
        for (Catalog.Page page : service.catalog().pages()) {
            int[] p = service.progress(viewer.getUniqueId(), page);
            boolean done = service.pageDone(viewer.getUniqueId(), page.id());
            Placeholders ph = Placeholders.create().parsed("name", page.name()).parsed("description", page.description()).add("found", p[0]).add("total", p[1])
                    .add("percent", p[1] == 0 ? 0 : p[0] * 100 / p[1]).parsed("bar", bar(p[0], p[1]))
                    .parsed("state", done ? plugin.messages().text("menus.codex.done", "<#5CE1A0>Completed", viewer) : "");
            var stack = ItemBuilder.retype(template.item("page-item", ph), page.icon());
            if (done) {
                stack = ItemBuilder.from(stack).glow(true).build();
            }
            out.add(MenuItem.of(stack, c -> new PageMenu(plugin, page.id()).parent(this).open(c.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("atlas", c -> new AtlasMenu(plugin).parent(this).open(c.player()));
        actions.put("relics", c -> new RelicsMenu(plugin).parent(this).open(c.player()));
        template.apply(this, Placeholders.create(), actions);
    }
}
