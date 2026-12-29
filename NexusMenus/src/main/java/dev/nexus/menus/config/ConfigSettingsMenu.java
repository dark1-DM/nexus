package dev.nexus.menus.config;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The settings of one plugin. Left click changes a setting (switches flip, choices go to the next option, numbers and
 * text ask in chat), right click puts the default back. Undo and redo act on the whole file.
 */
public final class ConfigSettingsMenu extends PaginatedMenu {

    private static final int WRAP = 42;

    private final NexusMenus plugin;
    private final MenuTemplate template;
    private final String pluginName;

    public ConfigSettingsMenu(NexusMenus plugin, String pluginName) {
        this(plugin, MenuTemplate.from(plugin.menusConfig().getSection("menus.config-settings")), pluginName);
    }

    private ConfigSettingsMenu(NexusMenus plugin, MenuTemplate template, String pluginName) {
        super(plugin, template.title(Placeholders.of("plugin", pluginName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.pluginName = pluginName;
        template.configure(this);
        if (permission() == null) {
            permission(ConfigEditor.PERMISSION);
        }
    }

    @Override
    public boolean searchable() {
        return true;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        ConfigEditor editor = plugin.configEditor();
        for (Setting s : editor.settings(pluginName)) {
            if (!matches(s.name(), s.key(), s.category(), s.description())) {
                continue;
            }
            Object value = editor.current(s);
            boolean isDefault = editor.isDefault(s);
            String kind = switch (s.type()) {
                case SWITCH -> Boolean.TRUE.equals(value) ? "item-switch-on" : "item-switch-off";
                case WHOLE, DECIMAL -> "item-number";
                case CHOICE -> "item-choice";
                case TEXT -> "item-text";
            };
            Placeholders ph = Placeholders.create().add("name", s.name()).add("key", s.key()).add("category", s.category())
                    .add("value", SettingParser.show(s, value)).add("default", SettingParser.show(s, s.defaultValue()))
                    .add("range", s.rangeText()).add("example", s.example())
                    .add("apply", plugin.messages().text("config.apply-" + s.apply().name().toLowerCase(), "", null))
                    .add("state", plugin.messages().text(isDefault ? "config.state-default" : "config.state-changed", "", null));
            ItemStack stack = ItemBuilder.from(template.item(kind, ph))
                    .addLore(wrap(s.description()), Placeholders.create())
                    .addLore(s.effect().isEmpty() ? List.of() : wrapWithLabel(plugin.messages().text("config.label-effect", "Effect:", null), s.effect()),
                            Placeholders.create())
                    .addLore(template.lines("setting-footer"), ph)
                    .glow(!isDefault).build();
            out.add(MenuItem.of(stack, MenuItem.clicks(click -> click(click, s), ClickType.RIGHT)));
        }
        return out;
    }

    private void click(MenuClick click, Setting s) {
        Player p = click.player();
        if (click.isRight()) {
            report(p, plugin.configEditor().reset(p, s), s);
            return;
        }
        Object value = plugin.configEditor().current(s);
        switch (s.type()) {
            case SWITCH -> report(p, plugin.configEditor().set(p, s, Boolean.TRUE.equals(value) ? "off" : "on"), s);
            case CHOICE -> {
                int at = s.options().indexOf(String.valueOf(value));
                String next = s.options().get((at + 1) % s.options().size());
                report(p, plugin.configEditor().set(p, s, next), s);
            }
            default -> ChatPrompt.ask(plugin, plugin.messages(), p, "config.prompt", this, text -> {
                ConfigEditor.Outcome outcome = plugin.configEditor().set(p, s, text);
                report(p, outcome, s);
                return true;
            });
        }
    }

    private void report(Player p, ConfigEditor.Outcome outcome, Setting s) {
        Placeholders ph = Placeholders.create().add("name", s.name()).add("reason", outcome.message())
                .add("value", SettingParser.show(s, outcome.after()));
        switch (outcome.status()) {
            case CHANGED -> {
                plugin.messages().send(p, "config.saved-" + s.apply().name().toLowerCase(), ph);
                refresh();
            }
            case UNCHANGED -> plugin.messages().send(p, "config.unchanged", ph);
            default -> plugin.messages().send(p, "config.refused", ph);
        }
    }

    static List<String> wrap(String text) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split("\\s+")) {
            if (line.length() > 0 && line.length() + 1 + word.length() > WRAP) {
                lines.add("<gray>" + line);
                line.setLength(0);
            }
            line.append(line.length() == 0 ? "" : " ").append(word);
        }
        if (line.length() > 0) {
            lines.add("<gray>" + line);
        }
        return lines;
    }

    private static List<String> wrapWithLabel(String label, String text) {
        List<String> lines = wrap(label + " " + text);
        return lines.stream().map(l -> l.replace("<gray>", "<dark_gray>")).toList();
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        ConfigEditor editor = plugin.configEditor();
        String file = editor.settings(pluginName).isEmpty() ? "config.yml" : editor.settings(pluginName).get(0).file();
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "undo", click -> {
                    report(click.player(), editor.undo(click.player(), pluginName, file));
                },
                "redo", click -> {
                    report(click.player(), editor.redo(click.player(), pluginName, file));
                });
        template.apply(this, Placeholders.of("plugin", pluginName), actions);
    }

    private void report(Player p, ConfigEditor.Outcome outcome) {
        plugin.messages().send(p, outcome.ok() ? "config.history-done" : "config.refused",
                Placeholders.of("reason", outcome.message(), "name", pluginName));
        if (outcome.ok()) {
            refresh();
        }
    }
}
