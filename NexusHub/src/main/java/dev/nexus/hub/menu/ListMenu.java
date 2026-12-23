package dev.nexus.hub.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.hub.NexusHub;
import dev.nexus.hub.catalog.Category;
import dev.nexus.hub.catalog.GuideEntry;
import dev.nexus.hub.catalog.HubCatalog;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Paginated, searchable list of the plugins of one category, or of all of them. */
public final class ListMenu extends PaginatedMenu {

    private final NexusHub plugin;
    private final MenuTemplate template;
    private final Category category;

    /** The list of every plugin the viewer may use, already filtered by {@code query} (null or blank: no filter). */
    public static ListMenu searching(NexusHub plugin, String query) {
        ListMenu menu = new ListMenu(plugin, null);
        menu.search(query);
        return menu;
    }

    /** @param category the category to list, or null for every plugin the viewer may use */
    public ListMenu(NexusHub plugin, Category category) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("list")), category);
    }

    private ListMenu(NexusHub plugin, MenuTemplate template, Category category) {
        super(plugin, template.title(titlePlaceholders(plugin, category)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.category = category;
        template.configure(this);
    }

    private static Placeholders titlePlaceholders(NexusHub plugin, Category category) {
        return category == null
                ? Placeholders.of("category", plugin.messages().text("list.all-title", "All plugins", null),
                        "description", plugin.messages().text("list.all-description", "", null))
                : Placeholders.of("category", category.name(), "description", category.description());
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    public boolean searchable() {
        return true;
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        if (viewer == null) {
            return out;
        }
        for (GuideEntry entry : plugin.visible(viewer, category == null ? null : category.id())) {
            if (!matches(entry.searchFields(categoryName(entry)))) {
                continue;
            }
            Placeholders ph = Placeholders.create().add("name", entry.name()).add("summary", entry.summary())
                    .add("command", entry.command()).add("version", plugin.versionOf(entry));
            ItemStack stack = ItemBuilder.retype(template.item("entry-item", ph), entry.icon());
            out.add(MenuItem.of(stack, click -> onClick(click, entry)));
        }
        if (plugin.showMissing()) {
            for (GuideEntry entry : plugin.catalog().entries()) {
                if (HubCatalog.installed(plugin.getServer().getPluginManager(), entry)
                        || category != null && !entry.category().equals(category.id())
                        || !matches(entry.name(), entry.summary())) {
                    continue;
                }
                out.add(MenuItem.display(template.item("entry-item-missing", Placeholders.of("name", entry.name()))));
            }
        }
        return out;
    }

    private String categoryName(GuideEntry entry) {
        return plugin.catalog().category(entry.category()).map(Category::name).orElse("");
    }

    private void onClick(MenuClick click, GuideEntry entry) {
        Player player = click.player();
        String mode = plugin.settingsFile().getString("menu.click-action", "details").toLowerCase(Locale.ROOT);
        boolean bedrock = plugin.nexus().integrations().isBedrock(player.getUniqueId());
        boolean shortcut = click.isShift() || click.isRight();
        boolean open = !bedrock && entry.hasCommand() && (mode.equals("open") ? !shortcut : shortcut);
        if (open) {
            plugin.open(player, entry, this);
            return;
        }
        new EntryMenu(plugin, entry).parent(this).open(player);
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        Placeholders ph = category == null
                ? Placeholders.of("category", plugin.messages().text("list.all-title", "All plugins", viewer()),
                        "description", plugin.messages().text("list.all-description", "", viewer()))
                : Placeholders.of("category", category.name(), "description", category.description());
        template.apply(this, ph, Map.of());
        HubTabs.place(plugin, this, template, category == null ? HubTabs.ALL : HubTabs.NONE, false);
    }
}
