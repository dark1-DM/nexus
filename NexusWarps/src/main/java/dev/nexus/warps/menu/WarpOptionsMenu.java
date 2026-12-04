package dev.nexus.warps.menu;

import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.warps.NexusWarps;
import dev.nexus.warps.Warp;
import dev.nexus.warps.WarpResult;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Actions for one warp the viewer can manage: teleport, rename, description, icon, public/private, move here,
 * delete, and (server warps) the required permission.
 */
public final class WarpOptionsMenu extends Menu {

    private final NexusWarps plugin;
    private final MenuTemplate template;
    private String warpName;

    public WarpOptionsMenu(NexusWarps plugin, String warpName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("warp-options")), warpName);
    }

    private WarpOptionsMenu(NexusWarps plugin, MenuTemplate template, String warpName) {
        super(plugin, template.title(Placeholders.of("warp", warpName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.warpName = warpName;
        template.configure(this);
    }

    public String warpName() {
        return warpName;
    }

    @Override
    protected void render() {
        Optional<Warp> warp = plugin.warps().get(warpName);
        if (warp.isEmpty()) {
            return;
        }
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("teleport", this::teleport);
        actions.put("rename", this::rename);
        actions.put("set-description", this::describe);
        actions.put("change-icon", this::changeIcon);
        actions.put("toggle-visibility", this::toggleVisibility);
        actions.put("move-here", this::moveHere);
        actions.put("delete", this::delete);
        actions.put("set-permission", this::setPermission);
        actions.put("set-category", click -> {
            if (managed(click.player()).isPresent()) {
                new CategoriesMenu(plugin, click.player(), warpName).parent(this).open(click.player());
            }
        });
        actions.put("set-price", this::setPrice);
        actions.put("rate", click -> new RateMenu(plugin, warpName).parent(this).open(click.player()));
        template.apply(this, plugin.warps().placeholders(warp.get()), actions);
        // Server warps can't be private; player warps have no permission setting. Hide the button that doesn't apply.
        char hidden = warp.get().isServerWarp() ? 'V' : 'K';
        var replacement = template.item("unavailable-item", null);
        for (int slot : template.slots(hidden)) {
            set(slot, replacement);
        }
        for (int slot : template.slots('i')) {
            var item = itemAt(slot);
            if (item != null && item.item() != null) {
                set(slot, ItemBuilder.retype(item.item(), warp.get().icon()), item.action());
            }
        }
    }

    /** Re-checks the warp still exists and the player may manage it. */
    private Optional<Warp> managed(Player player) {
        Optional<Warp> warp = plugin.warps().get(warpName);
        if (warp.isEmpty()) {
            plugin.messages().send(player, "error.not-found", Placeholders.of("warp", warpName));
            back(player);
            return Optional.empty();
        }
        if (!plugin.warps().canManage(player, warp.get())) {
            plugin.warps().report(player, WarpResult.NOT_ALLOWED, warpName, null);
            return Optional.empty();
        }
        return warp;
    }

    private void after(Player player, WarpResult result, String extra) {
        plugin.warps().report(player, result, warpName, extra);
    }

    private void teleport(MenuClick click) {
        plugin.warps().get(warpName).ifPresent(w -> {
            click.player().closeInventory();
            plugin.warps().teleport(click.player(), w);
        });
    }

    private void prompt(Player player, String key, String def, java.util.function.Consumer<String> onAnswer) {
        player.closeInventory();
        String prompt = plugin.messages().text(key, def, player).replace("<warp>", TextFormatter.escape(warpName));
        plugin.nexus().chatInput().request(player, prompt).thenAccept(input -> {
            if (!player.isOnline()) {
                return;
            }
            input.ifPresent(onAnswer);
            open(player);
        });
    }

    private void setPrice(MenuClick click) {
        Player player = click.player();
        if (managed(player).isEmpty()) {
            return;
        }
        prompt(player, "prompt.price", "<gray>Type the price of one visit to <white><warp></white> (0 = free):", text -> {
            double cost;
            try {
                cost = text.equalsIgnoreCase("free") ? 0 : Double.parseDouble(text.strip());
            } catch (NumberFormatException e) {
                cost = -1;
            }
            plugin.warps().report(player, plugin.warps().setCost(player, warpName, cost), warpName, text);
        });
    }

    private void rename(MenuClick click) {
        Player player = click.player();
        if (managed(player).isEmpty()) {
            return;
        }
        prompt(player, "prompt.rename", "<gray>Type a new name for <white><warp></white>:", text -> {
            String old = warpName;
            WarpResult result = plugin.warps().rename(player, old, text);
            plugin.warps().report(player, result, old, text);
            if (result.success()) {
                warpName = plugin.warps().get(text).map(Warp::name).orElse(text);
            }
        });
    }

    private void describe(MenuClick click) {
        Player player = click.player();
        if (managed(player).isEmpty()) {
            return;
        }
        prompt(player, "prompt.description", "<gray>Type a description for <white><warp></white>:", text -> {
            String value = text.equalsIgnoreCase(plugin.messages().file().getString("clear-word", "clear")) ? "" : text;
            after(player, plugin.warps().setDescription(player, warpName, value), value);
        });
    }

    private void setPermission(MenuClick click) {
        Player player = click.player();
        if (managed(player).isEmpty()) {
            return;
        }
        prompt(player, "prompt.permission", "<gray>Type the permission for <white><warp></white> (or none):", text -> {
            WarpResult result = plugin.warps().setPermission(player, warpName, text);
            after(player, result, plugin.warps().get(warpName).map(w -> w.permission() == null ? "-" : w.permission()).orElse("-"));
        });
    }

    private void changeIcon(MenuClick click) {
        Player player = click.player();
        managed(player).ifPresent(warp -> IconPickerMenu.create(plugin, plugin.menus().getSection("icon-picker"),
                        warp.icon(), Placeholders.of("warp", warp.name()), (p, material) -> {
                            after(p, plugin.warps().setIcon(p, warpName, material), IconPickerMenu.pretty(material));
                            open(p);
                        })
                .parent(this).open(player));
    }

    private void toggleVisibility(MenuClick click) {
        Player player = click.player();
        managed(player).ifPresent(warp -> {
            after(player, plugin.warps().setPublic(player, warpName, !warp.isPublic()), null);
            refresh();
        });
    }

    private void moveHere(MenuClick click) {
        Player player = click.player();
        if (managed(player).isEmpty()) {
            return;
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm.move", "Move <warp> to where you stand?"))
                .placeholders(Placeholders.of("warp", warpName))
                .parent(this)
                .onConfirm(p -> {
                    after(p, plugin.warps().relocate(p, warpName, p.getLocation()), null);
                    open(p);
                })
                .open(player);
    }

    private void delete(MenuClick click) {
        Player player = click.player();
        if (managed(player).isEmpty()) {
            return;
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm.delete", "Delete the warp <warp>?"))
                .placeholders(Placeholders.of("warp", warpName))
                .parent(this)
                .onConfirm(p -> {
                    after(p, plugin.warps().delete(p, warpName), null);
                    back(p);
                })
                .open(player);
    }
}
