package dev.nexus.hub.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.hub.NexusHub;
import dev.nexus.hub.catalog.GuideEntry;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** The page of one plugin: its guide split over a few buttons, and a button that opens the plugin. */
public final class EntryMenu extends Menu {

    private static final int WRAP = 40;

    private final NexusHub plugin;
    private final MenuTemplate template;
    private final GuideEntry entry;

    public EntryMenu(NexusHub plugin, GuideEntry entry) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("entry")), entry);
    }

    private EntryMenu(NexusHub plugin, MenuTemplate template, GuideEntry entry) {
        super(plugin, template.title(Placeholders.of("name", entry.name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.entry = entry;
        template.configure(this);
    }

    public GuideEntry entry() {
        return entry;
    }

    @Override
    protected void render() {
        Placeholders ph = placeholders();
        Map<String, Consumer<MenuClick>> actions = Map.of("help", click -> plugin.showCommands(click.player(), entry));
        template.apply(this, ph, actions);
        put('I', ItemBuilder.retype(template.item("icon-item", ph), entry.icon()), null);
        section('W', "section-what", entry.what(), ph);
        section('H', "section-how", entry.how(), ph);
        section('T', entry.tips().isEmpty() ? "section-tips-auto" : "section-tips", tipLines(), ph);
        section('N', entry.needs().isEmpty() ? "section-note-auto" : "section-note", needLines(), ph);
        if (!entry.hasCommand()) {
            for (int slot : template.slots('M')) {
                set(slot, (MenuItem) null);
            }
        }
        Player viewer = viewer();
        if (entry.hasCommand() && viewer != null) {
            put('O', template.item("open-item", ph), click -> plugin.open(click.player(), entry, this));
        }
    }

    /** The entry's own tips; without any, how to reach the plugin and who may use it, so the button is never empty. */
    private List<String> tipLines() {
        if (!entry.tips().isEmpty()) {
            return entry.tips();
        }
        List<String> out = new java.util.ArrayList<>();
        if (entry.hasCommand()) {
            out.add(plugin.messages().text("entry.auto.command", "Opens with /<command>.", viewer())
                    .replace("<command>", entry.command()));
        }
        if (!entry.permission().isBlank()) {
            out.add(plugin.messages().text("entry.auto.permission", "Permission: <permission>.", viewer())
                    .replace("<permission>", entry.permission()));
        }
        if (out.isEmpty()) {
            out.add(plugin.messages().text("entry.auto.nothing", "Nothing special to know.", viewer()));
        }
        return out;
    }

    private List<String> needLines() {
        if (!entry.needs().isEmpty()) {
            return entry.needs();
        }
        return List.of(plugin.messages().text("entry.auto.needs-nothing", "No other plugin is needed.", viewer()));
    }

    private Placeholders placeholders() {
        return Placeholders.create().add("name", entry.name()).add("summary", entry.summary())
                .add("command", entry.command()).add("version", plugin.versionOf(entry));
    }

    private void put(char symbol, org.bukkit.inventory.ItemStack stack, Consumer<MenuClick> action) {
        for (int slot : template.slots(symbol)) {
            set(slot, stack, action);
        }
    }

    private void section(char symbol, String path, List<String> lines, Placeholders ph) {
        if (lines.isEmpty()) {
            return;
        }
        ItemBuilder builder = template.itemBuilder(path, ph);
        Placeholders line = Placeholders.create();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                builder.addLore(List.of(""), ph);
            }
            for (String part : Wrap.lines(lines.get(i), WRAP)) {
                builder.addLore(List.of("<gray><line>"), line.add("line", part));
            }
        }
        put(symbol, builder.build(), null);
    }
}
