package dev.nexus.homes.menu;

import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import dev.nexus.homes.Home;
import dev.nexus.homes.HomeResult;
import dev.nexus.homes.NexusHomes;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** Actions for one home: teleport, rename, change icon, move here, delete. */
public final class HomeOptionsMenu extends Menu {

    private final NexusHomes plugin;
    private final MenuTemplate template;
    private final UUID owner;
    private final String ownerName;
    private String homeName;

    public HomeOptionsMenu(NexusHomes plugin, UUID owner, String ownerName, String homeName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("home-options")), owner, ownerName, homeName);
    }

    private HomeOptionsMenu(NexusHomes plugin, MenuTemplate template, UUID owner, String ownerName, String homeName) {
        super(plugin, template.title(Placeholders.of("home", homeName, "player", ownerName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.owner = owner;
        this.ownerName = ownerName;
        this.homeName = homeName;
        template.configure(this);
    }

    public String homeName() {
        return homeName;
    }

    @Override
    protected void render() {
        Optional<Home> home = plugin.homes().home(owner, homeName);
        if (home.isEmpty()) {
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat(plugin.settingsFile().getString("menu.date-format", "yyyy-MM-dd"), Locale.ROOT);
        Placeholders ph = HomesMenu.placeholders(home.get(), fmt).add("player", ownerName);
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "teleport", this::teleport,
                "rename", this::rename,
                "change-icon", this::changeIcon,
                "move-here", this::moveHere,
                "delete", this::delete);
        template.apply(this, ph, actions);
        // The info item shows the home's own icon.
        for (int slot : template.slots('i')) {
            var item = itemAt(slot);
            if (item != null && item.item() != null) {
                set(slot, ItemBuilder.retype(item.item(), home.get().icon()), item.action());
            }
        }
    }

    private boolean isOther(Player player) {
        return !player.getUniqueId().equals(owner);
    }

    /** Own homes need {@code nexushomes.command.<action>}; other players' homes need {@code nexushomes.admin.manage}. */
    private boolean allowed(Player player, String ownNode) {
        String node = isOther(player) ? "nexushomes.admin.manage" : ownNode;
        if (plugin.nexus().permissions().has(player, node)) {
            return true;
        }
        plugin.nexus().coreMessages().send(player, "general.no-permission");
        return false;
    }

    private Optional<Home> current(Player player) {
        Optional<Home> home = plugin.homes().home(owner, homeName);
        if (home.isEmpty()) {
            plugin.messages().send(player, "error.not-found", Placeholders.of("home", homeName));
            back(player);
        }
        return home;
    }

    private void teleport(MenuClick click) {
        Player player = click.player();
        String node = isOther(player) ? "nexushomes.admin.others" : "nexushomes.command.tp";
        if (!plugin.nexus().permissions().has(player, node)) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        current(player).ifPresent(home -> {
            player.closeInventory();
            plugin.homes().teleport(player, home);
        });
    }

    private void rename(MenuClick click) {
        Player player = click.player();
        if (!allowed(player, "nexushomes.command.rename") || current(player).isEmpty()) {
            return;
        }
        player.closeInventory();
        String prompt = plugin.messages().text("prompt.rename", "<gray>Type a new name for <white><home></white>:", player)
                .replace("<home>", dev.nexus.core.message.TextFormatter.escape(homeName))
                .replace("{home}", dev.nexus.core.message.TextFormatter.escape(homeName));
        plugin.nexus().chatInput().request(player, prompt).thenAccept(input -> {
            if (!player.isOnline()) {
                return;
            }
            if (input.isPresent()) {
                String old = homeName;
                HomeResult result = plugin.homes().rename(owner, old, input.get());
                if (isOther(player) && result.success()) {
                    plugin.nexus().audit().record(player, plugin, "home-rename", owner.toString(), old + " -> " + input.get());
                }
                plugin.homes().report(player, result, old, input.get());
                plugin.nexus().sounds().play(player, result.success() ? "success" : "error");
                if (result.success()) {
                    homeName = input.get();
                }
            }
            open(player);
        });
    }

    private void changeIcon(MenuClick click) {
        Player player = click.player();
        if (!allowed(player, "nexushomes.command.icon")) {
            return;
        }
        current(player).ifPresent(home -> IconPickerMenu.create(plugin, plugin.menus().getSection("icon-picker"),
                        home.icon(), Placeholders.of("home", home.name()), (p, material) -> {
                            HomeResult result = plugin.homes().setIcon(owner, homeName, material);
                            plugin.homes().report(p, result, homeName, IconPickerMenu.pretty(material));
                            plugin.nexus().sounds().play(p, result.success() ? "success" : "error");
                            open(p);
                        })
                .parent(this).open(player));
    }

    private void moveHere(MenuClick click) {
        Player player = click.player();
        if (!allowed(player, "nexushomes.command.set") || current(player).isEmpty()) {
            return;
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm.move", "Move <home> to where you stand?"))
                .placeholders(Placeholders.of("home", homeName))
                .parent(this)
                .onConfirm(p -> {
                    HomeResult result = plugin.homes().relocate(owner, homeName, p.getLocation(), isOther(p) ? null : p);
                    if (isOther(p) && result.success()) {
                        plugin.nexus().audit().record(p, plugin, "home-move", owner.toString(), homeName);
                    }
                                        plugin.homes().report(p, result, homeName, null);
                    plugin.nexus().sounds().play(p, result.success() ? "success" : "error");
                    open(p);
                })
                .open(player);
    }

    private void delete(MenuClick click) {
        Player player = click.player();
        if (!allowed(player, "nexushomes.command.delete") || current(player).isEmpty()) {
            return;
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm.delete", "Delete the home <home>?"))
                .placeholders(Placeholders.of("home", homeName))
                .parent(this)
                .onConfirm(p -> {
                    HomeResult result = plugin.homes().delete(owner, homeName);
                    if (isOther(p) && result.success()) {
                        plugin.nexus().audit().record(p, plugin, "home-delete", owner.toString(), homeName);
                    }
                                        plugin.homes().report(p, result, homeName, null);
                    plugin.nexus().sounds().play(p, result.success() ? "success" : "error");
                    back(p);
                })
                .open(player);
    }
}
