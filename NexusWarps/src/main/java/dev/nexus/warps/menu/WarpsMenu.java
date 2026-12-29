package dev.nexus.warps.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import dev.nexus.warps.NexusWarps;
import dev.nexus.warps.Warp;
import dev.nexus.warps.WarpFilter;
import dev.nexus.warps.WarpResult;
import dev.nexus.warps.WarpSort;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Browses warps with a filter (all / server / player / mine) and a sort order. Clicking a warp the viewer can't
 * manage teleports; clicking a warp they can manage opens its options (which include teleport), so every action
 * works with a single tap on Bedrock. Java players can right/shift-click any warp to teleport directly.
 */
public final class WarpsMenu extends PaginatedMenu {

    private final NexusWarps plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private WarpFilter filter;
    private WarpSort sort;
    private final String category;

    public WarpsMenu(NexusWarps plugin, Player viewer, WarpFilter filter) {
        this(plugin, viewer, filter, null);
    }

    /** {@code category} limits the list to one category (null = all). */
    public WarpsMenu(NexusWarps plugin, Player viewer, WarpFilter filter, String category) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("warps")), viewer, filter, category);
    }

    private WarpsMenu(NexusWarps plugin, MenuTemplate template, Player viewer, WarpFilter filter, String category) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.filter = filter;
        this.category = category;
        this.sort = WarpSort.parse(plugin.settingsFile().getString("menu.default-sort", "name"), WarpSort.NAME);
        template.configure(this);
    }

    public WarpFilter filter() {
        return filter;
    }

    public WarpSort sort() {
        return sort;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Warp warp : plugin.warps().visible(viewer, filter, sort, category)) {
            if (!matches(warp.name(), warp.ownerName(), warp.description(), warp.category())) {
                continue;
            }
            boolean manage = plugin.warps().canManage(viewer, warp);
            String path = warp.isServerWarp() ? "server-warp-item" : "player-warp-item";
            Placeholders ph = plugin.warps().placeholders(warp)
                    .parsed("click_hint", plugin.messages().file().getString(manage ? "hint.manage" : "hint.teleport", ""));
            ItemStack stack = ItemBuilder.retype(template.item(path, ph), warp.icon());
            out.add(MenuItem.of(stack, MenuItem.clicksIf(!manage, click -> onWarpClick(click, warp.name()), ClickType.SHIFT_LEFT)));
        }
        return out;
    }

    @Override
    public boolean searchable() {
        return true;
    }

    private void onWarpClick(MenuClick click, String warpName) {
        Player player = click.player();
        var warp = plugin.warps().get(warpName);
        if (warp.isEmpty()) {
            refresh();
            return;
        }
        boolean manage = plugin.warps().canManage(player, warp.get());
        boolean shortcut = click.isRight() || click.isShift();
        if (!manage && click.isShift()) {
            new RateMenu(plugin, warp.get().name()).parent(this).open(player); // Stage 5: rate (Java shift-click)
            return;
        }
        if (!manage || shortcut) {
            player.closeInventory();
            plugin.warps().teleport(player, warp.get());
            return;
        }
        new WarpOptionsMenu(plugin, warp.get().name()).parent(this).open(player);
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()
                .parsed("filter", label("filter." + filter.id()))));
    }

    private String label(String key) {
        return plugin.messages().file().getString(key, key);
    }

    @Override
    protected void renderFrame() {
        Placeholders ph = Placeholders.create()
                .parsed("filter", label("filter." + filter.id()))
                .parsed("next_filter", label("filter." + filter.next().id()))
                .parsed("sort", label("sort." + sort.id()))
                .parsed("next_sort", label("sort." + sort.next().id()))
                .add("count", plugin.warps().visible(viewer, filter, sort, category).size())
                .add("owned", plugin.warps().owned(viewer.getUniqueId()).size())
                .add("limit", plugin.warps().limitText(viewer))
                .parsed("category_name", category == null ? label("category.all")
                        : plugin.warps().settings().categories().containsKey(category)
                        ? plugin.warps().settings().categories().get(category).name() : category);
        double next = plugin.warps().nextSlotPrice(viewer);
        ph.add("price", next < 0 ? "-" : plugin.nexus().economy().format(next))
                .add("bought", plugin.warps().slots() == null ? 0 : plugin.warps().slots().bought(viewer.getUniqueId()))
                .add("max", plugin.warps().settings().slotPrices().max());
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "buy-slot", click -> plugin.warps().buySlot(click.player()).thenAccept(r -> {
                    if (click.player().isOnline()) {
                        refresh();
                    }
                }),
                "cycle-filter", click -> {
                    filter = filter.next();
                    setPage(0);
                    refresh();
                },
                "cycle-sort", click -> {
                    sort = sort.next();
                    setPage(0);
                    refresh();
                },
                "create-warp", this::promptCreate,
                "categories", click -> new CategoriesMenu(plugin, click.player(), null).parent(this).open(click.player()));
        template.apply(this, ph, actions);
    }

    private void promptCreate(MenuClick click) {
        Player player = click.player();
        if (!plugin.nexus().permissions().has(player, "nexuswarps.command.create")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        player.closeInventory();
        String prompt = plugin.messages().text("prompt.create", "<gray>Type a name for your warp:", player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(input -> {
            if (input.isEmpty() || !player.isOnline()) {
                return;
            }
            String name = input.get();
            WarpResult result = plugin.warps().create(player, name, player.getLocation(), false);
            plugin.warps().report(player, result, name, null);
            open(player);
        });
    }
}
