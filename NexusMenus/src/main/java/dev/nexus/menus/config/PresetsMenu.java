package dev.nexus.menus.config;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.PaginatedMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The presets that can be applied, with a short count of what each one would change on this server. */
public final class PresetsMenu extends PaginatedMenu {

    private final NexusMenus plugin;
    private final MenuTemplate template;

    public PresetsMenu(NexusMenus plugin) {
        this(plugin, MenuTemplate.from(plugin.menusConfig().getSection("menus.config-presets")));
    }

    private PresetsMenu(NexusMenus plugin, MenuTemplate template) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        if (permission() == null) {
            permission(ConfigEditor.PERMISSION);
        }
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        PresetService service = plugin.presets();
        for (Preset preset : service.all()) {
            PresetService.Plan plan = service.plan(preset, PresetService.Mode.OVERWRITE);
            Placeholders ph = Placeholders.create().add("name", preset.name()).add("id", preset.id())
                    .add("changes", plan.count(PresetService.Kind.CHANGE)).add("custom", plan.customOverwritten())
                    .add("same", plan.count(PresetService.Kind.SAME))
                    .add("source", plugin.messages().text(preset.custom() ? "config.preset-own" : "config.preset-shipped", "", null));
            var stack = ItemBuilder.from(template.item("preset-item", ph))
                    .addLore(ConfigSettingsMenu.wrap(preset.description()), Placeholders.create())
                    .addLore(template.lines("preset-footer"), ph).build();
            out.add(MenuItem.of(stack, click -> new PresetPreviewMenu(plugin, preset).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
