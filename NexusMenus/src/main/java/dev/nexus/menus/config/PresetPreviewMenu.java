package dev.nexus.menus.config;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * What one preset would change. Nothing is written until a button is confirmed. When some settings were changed by the
 * owner there are two buttons: one keeps those values and one replaces them.
 */
public final class PresetPreviewMenu extends PaginatedMenu {

    private final NexusMenus plugin;
    private final MenuTemplate template;
    private final Preset preset;

    public PresetPreviewMenu(NexusMenus plugin, Preset preset) {
        this(plugin, MenuTemplate.from(plugin.menusConfig().getSection("menus.config-preset-preview")), preset);
    }

    private PresetPreviewMenu(NexusMenus plugin, MenuTemplate template, Preset preset) {
        super(plugin, template.title(Placeholders.of("preset", preset.name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.preset = preset;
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
        PresetService.Plan plan = plugin.presets().plan(preset, PresetService.Mode.OVERWRITE);
        for (PresetService.Line line : plan.lines()) {
            Setting s = line.setting();
            String kind = switch (line.kind()) {
                case CHANGE -> line.overwritesCustom() ? "item-custom" : "item-change";
                case SAME -> "item-same";
                case MISSING, INVALID, KEPT -> "item-skipped";
            };
            Placeholders ph = Placeholders.create().add("name", s == null ? line.entry().key() : s.name())
                    .add("key", line.entry().key()).add("plugin", line.entry().plugin())
                    .add("before", s == null ? "-" : SettingParser.show(s, line.before()))
                    .add("after", s == null ? String.valueOf(line.entry().value()) : SettingParser.show(s, line.after()))
                    .add("note", line.note() == null ? "" : line.note());
            out.add(MenuItem.display(ItemBuilder.from(template.item(kind, ph)).glow(line.kind() == PresetService.Kind.CHANGE).build()));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        PresetService service = plugin.presets();
        PresetService.Plan keep = service.plan(preset, PresetService.Mode.KEEP_CUSTOM);
        PresetService.Plan all = service.plan(preset, PresetService.Mode.OVERWRITE);
        long custom = all.customOverwritten();
        Placeholders ph = Placeholders.create().add("preset", preset.name())
                .add("keepchanges", keep.count(PresetService.Kind.CHANGE)).add("allchanges", all.count(PresetService.Kind.CHANGE))
                .add("custom", custom).add("same", all.count(PresetService.Kind.SAME))
                .add("skipped", all.count(PresetService.Kind.MISSING) + all.count(PresetService.Kind.INVALID));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        if (keep.count(PresetService.Kind.CHANGE) > 0) {
            actions.put("apply-keep", click -> confirm(click.player(), service.plan(preset, PresetService.Mode.KEEP_CUSTOM), ph, false));
        }
        if (custom > 0) {
            actions.put("apply-all", click -> confirm(click.player(), service.plan(preset, PresetService.Mode.OVERWRITE), ph, true));
        } else if (all.count(PresetService.Kind.CHANGE) > 0) {
            // Nothing the owner changed is touched, so one button is enough.
            actions.put("apply-keep", click -> confirm(click.player(), service.plan(preset, PresetService.Mode.OVERWRITE), ph, false));
        }
        template.apply(this, ph, actions);
    }

    private void confirm(Player player, PresetService.Plan plan, Placeholders ph, boolean overwrite) {
        String question = plugin.messages().text(overwrite ? "config.preset-confirm-overwrite" : "config.preset-confirm", "", null);
        ConfirmMenu.builder(plugin).question(question).placeholders(ph).parent(this).onConfirm(p -> {
            PresetService.Result result = plugin.presets().apply(p, plan);
            Placeholders done = Placeholders.create().add("preset", preset.name()).add("count", result.changed())
                    .add("reason", String.valueOf(result.firstError()));
            if (result.failed() > 0 || result.firstError() != null) {
                plugin.messages().send(p, "config.preset-partial", done);
            } else {
                plugin.messages().send(p, "config.preset-applied", done);
            }
        }).open(player);
    }
}
