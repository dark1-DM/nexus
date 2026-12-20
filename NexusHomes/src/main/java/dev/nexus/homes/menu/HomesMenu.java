package dev.nexus.homes.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import dev.nexus.homes.Home;
import dev.nexus.homes.HomeResult;
import dev.nexus.homes.NexusHomes;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Paginated list of a player's homes. A single click (works on Bedrock) opens the home's options; Java players
 * can shift- or right-click to teleport straight away (configurable with {@code menu.click-action}).
 */
public final class HomesMenu extends PaginatedMenu {

    private final NexusHomes plugin;
    private final MenuTemplate template;
    private final UUID owner;
    private final String ownerName;

    public HomesMenu(NexusHomes plugin, UUID owner, String ownerName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("homes")), owner, ownerName);
    }

    private HomesMenu(NexusHomes plugin, MenuTemplate template, UUID owner, String ownerName) {
        super(plugin, template.title(Placeholders.of("player", ownerName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.owner = owner;
        this.ownerName = ownerName;
        template.configure(this);
    }

    public UUID homeOwner() {
        return owner;
    }

    /** True when the viewer looks at somebody else's homes. */
    boolean isOther(Player viewer) {
        return !viewer.getUniqueId().equals(owner);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        SimpleDateFormat fmt = new SimpleDateFormat(
                plugin.settingsFile().getString("menu.date-format", "yyyy-MM-dd"), Locale.ROOT);
        for (Home home : plugin.homes().homes(owner)) {
            if (!matches(home.name(), home.location().world())) {
                continue;
            }
            ItemStack stack = ItemBuilder.retype(template.item("home-item", placeholders(home, fmt)), home.icon());
            out.add(MenuItem.of(stack, click -> onHomeClick(click, home)));
        }
        return out;
    }

    static Placeholders placeholders(Home home, SimpleDateFormat fmt) {
        return Placeholders.create()
                .add("home", home.name())
                .add("world", home.location().world())
                .add("x", (long) Math.floor(home.location().x()))
                .add("y", (long) Math.floor(home.location().y()))
                .add("z", (long) Math.floor(home.location().z()))
                .add("created", fmt.format(new Date(home.createdAt())));
    }

    private void onHomeClick(MenuClick click, Home home) {
        Player player = click.player();
        String mode = plugin.settingsFile().getString("menu.click-action", "options").toLowerCase(Locale.ROOT);
        boolean bedrock = plugin.nexus().integrations().isBedrock(player.getUniqueId());
        boolean shortcut = click.isShift() || click.isRight();
        boolean teleport = !bedrock && (mode.equals("teleport") ? !shortcut : shortcut);
        if (teleport && canTeleport(player)) {
            player.closeInventory();
            plugin.homes().teleport(player, home);
            return;
        }
        new HomeOptionsMenu(plugin, owner, ownerName, home.name()).parent(this).open(player);
    }

    @Override
    public boolean searchable() {
        return true;
    }

    boolean canTeleport(Player player) {
        return !isOther(player) || plugin.nexus().permissions().has(player, "nexushomes.admin.others");
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.of("player", ownerName)));
    }

    @Override
    protected void renderFrame() {
        int count = plugin.homes().homes(owner).size();
        Player ownerOnline = plugin.getServer().getPlayer(owner);
        String limit = ownerOnline != null ? plugin.homes().limitText(ownerOnline)
                : plugin.messages().file().getString("unknown-limit", "?");
        Placeholders ph = Placeholders.create().add("player", ownerName).add("count", count).add("limit", limit)
                .add("shared_count", plugin.homes().shared(owner).size());
        Player viewer = plugin.getServer().getPlayer(owner);
        double next = viewer == null ? -1 : plugin.homes().nextSlotPrice(viewer);
        ph.add("price", next < 0 ? "-" : plugin.nexus().economy().format(next))
                .add("bought", plugin.homes().slots() == null ? 0 : plugin.homes().slots().bought(owner))
                .add("max", plugin.homes().settings().slotPrices().max());
        Map<String, Consumer<MenuClick>> actions = Map.of("set-home", this::promptNewHome,
                "buy-slot", this::buySlot,
                "shared-homes", click -> new SharedHomesMenu(plugin).parent(this).open(click.player()));
        template.apply(this, ph, actions);
    }

    private void buySlot(MenuClick click) {
        Player player = click.player();
        if (isOther(player)) {
            return;
        }
        plugin.homes().buySlot(player).thenAccept(r -> {
            if (player.isOnline()) {
                refresh();
            }
        });
    }

    private void promptNewHome(MenuClick click) {
        Player player = click.player();
        if (isOther(player) && !plugin.nexus().permissions().has(player, "nexushomes.admin.manage")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        if (!isOther(player) && !plugin.nexus().permissions().has(player, "nexushomes.command.set")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        player.closeInventory();
        String prompt = plugin.messages().text("prompt.new-home", "<gray>Type a name for the new home:", player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(input -> {
            if (input.isEmpty() || !player.isOnline()) {
                return;
            }
            String name = input.get();
            HomeResult result = plugin.homes().set(owner, name, player.getLocation(), isOther(player) ? null : player);
            plugin.homes().report(player, result, name, null);
            plugin.nexus().sounds().play(player, result.success() ? "success" : "error");
            open(player);
        });
    }
}
