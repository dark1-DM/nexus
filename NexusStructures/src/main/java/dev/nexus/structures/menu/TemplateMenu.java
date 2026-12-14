package dev.nexus.structures.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.structures.NexusStructures;
import dev.nexus.structures.PlaceOptions;
import dev.nexus.structures.StructureService;
import dev.nexus.structures.TemplateLibrary;
import dev.nexus.structures.command.StructureCommands;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** One template: its details, turn and mirror buttons, an outline of the footprint and the place button. */
public final class TemplateMenu extends Menu {

    private static final String[] MIRRORS = {"none", "east-west", "north-south", "both"};

    private final NexusStructures plugin;
    private final MenuTemplate template;
    private final String id;
    private int rotation;
    private int mirror;

    public TemplateMenu(NexusStructures plugin, String id) {
        this(plugin, id, MenuTemplate.from(plugin.menus().getSection("template")));
    }

    private TemplateMenu(NexusStructures plugin, String id, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create().parsed("name", name(plugin, id))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.id = id;
        template.configure(this);
    }

    private static String name(NexusStructures plugin, String id) {
        TemplateLibrary.Loaded l = plugin.service().templates().get(id);
        return l == null ? id : l.meta().name();
    }

    @Override
    protected void render() {
        TemplateLibrary.Loaded l = plugin.service().templates().get(id);
        if (l == null) {
            return;
        }
        StructureService service = plugin.service();
        Placeholders ph = TemplateBrowser.describe(l).add("rotation", rotation).add("mirror", MIRRORS[mirror])
                .add("seconds", service.settings().previewSeconds());
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("rotate", c -> {
            rotation = (rotation + 90) % 360;
            refresh();
        });
        actions.put("mirror", c -> {
            mirror = (mirror + 1) % 4;
            refresh();
        });
        actions.put("preview", c -> {
            StructureCommands.outline(plugin, c.player(), l, rotation, mirror);
            c.player().closeInventory();
            plugin.messages().send(c.player(), "preview-on", Placeholders.of("seconds", service.settings().previewSeconds()));
        });
        actions.put("place", c -> {
            Player p = c.player();
            if (!p.hasPermission("nexusstructures.place")) {
                return;
            }
            p.closeInventory();
            plugin.messages().send(p, "placing", Placeholders.create().parsed("template", l.meta().name()));
            service.place(id, p.getLocation(), new PlaceOptions(rotation, mirror, true, false, "command", p.getUniqueId(), true))
                    .thenAccept(r -> StructureCommands.report(plugin, p, r, l.meta().name()));
        });
        actions.put("delete", c -> {
            if (!c.player().hasPermission("nexusstructures.admin")) {
                return;
            }
            ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.delete", "Delete template <id>?", c.player()))
                    .placeholders(Placeholders.of("id", id)).parent(this)
                    .onConfirm(p -> {
                        service.templates().delete(id);
                        service.store().deleteTemplate(id);
                        plugin.messages().send(p, "deleted", Placeholders.of("id", id));
                        new TemplateBrowser(plugin).open(p);
                    }).open(c.player());
        });
        template.apply(this, ph, actions);
        for (int slot : template.slots('i')) {
            Material icon = l.meta().icon() != null && l.meta().icon().isItem() ? l.meta().icon() : Material.STRUCTURE_BLOCK;
            set(slot, ItemBuilder.retype(template.item("info-item", ph), icon), null);
        }
    }
}
