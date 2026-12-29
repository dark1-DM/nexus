package dev.nexus.world.menu;

import dev.nexus.menus.MenuItem;
import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.world.NexusWorld;
import dev.nexus.world.command.RegionCommands;
import dev.nexus.world.region.Region;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.function.Consumer;

/** One region: info, flags, priority, members, messages, teleport, reshape and delete. */
public final class RegionMenu extends Menu {

    private final NexusWorld plugin;
    private final MenuTemplate template;
    private final Region region;

    public RegionMenu(NexusWorld plugin, Region region) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("region")), region);
    }

    private RegionMenu(NexusWorld plugin, MenuTemplate template, Region region) {
        super(plugin, template.title(placeholders(plugin, region)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.region = region;
        template.configure(this);
    }

    static Placeholders placeholders(NexusWorld plugin, Region r) {
        return RegionCommands.ph(r)
                .add("shape", RegionCommands.describe(r.shape()))
                .add("parent", r.parentId() == null ? "-" : r.parentId())
                .add("flag_count", r.flags().size())
                .add("owners", RegionCommands.names(r.owners()))
                .add("members", RegionCommands.names(r.members()))
                .add("greeting", r.greeting() == null ? "-" : r.greeting())
                .add("farewell", r.farewell() == null ? "-" : r.farewell())
                .add("commands", r.blockedCommands().isEmpty() ? "-" : String.join(", ", r.blockedCommands()))
                .add("created_by", r.createdBy().isEmpty() ? "-" : r.createdBy());
    }

    private boolean allowed(Player p, String perm) {
        if (plugin.nexus().permissions().has(p, perm)) {
            return true;
        }
        plugin.nexus().coreMessages().send(p, "general.no-permission");
        return false;
    }

    @Override
    protected void render() {
        if (plugin.regions().get(region.world(), region.id()).orElse(null) != region) {
            return; // removed or reloaded meanwhile
        }
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "flags", click -> new FlagsMenu(plugin, region).parent(this).open(click.player()),
                "teleport", click -> {
                    if (allowed(click.player(), "nexusworld.command.tp")) {
                        click.player().closeInventory();
                        RegionCommands.teleport(plugin, click.player(), region);
                    }
                },
                "priority", MenuItem.clicks(click -> {
                    if (allowed(click.player(), "nexusworld.command.flag")) {
                        int step = click.isShift() ? 10 : 1;
                        int next = region.priority() + (click.isRight() ? -step : step);
                        plugin.regions().setPriority(region, next);
                        RegionCommands.audit(plugin, click.player(), "priority", region.world() + "/" + region.id(), String.valueOf(next));
                        refresh();
                    }
                }, ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT),
                "members", click -> prompt(click.player(), "prompt.member", "nexusworld.command.members", input -> {
                    String[] parts = input.trim().split("\\s+");
                    if (parts.length == 2) {
                        click.player().performCommand(command() + " member " + parts[0] + " " + region.world() + ":"
                                + region.id() + " " + parts[1]);
                    }
                }),
                "greeting", click -> prompt(click.player(), "prompt.greeting", "nexusworld.command.flag",
                        input -> click.player().performCommand(command() + " greeting " + region.world() + ":" + region.id() + " " + input)),
                "farewell", click -> prompt(click.player(), "prompt.farewell", "nexusworld.command.flag",
                        input -> click.player().performCommand(command() + " farewell " + region.world() + ":" + region.id() + " " + input)),
                "redefine", click -> {
                    if (allowed(click.player(), "nexusworld.command.define")) {
                        RegionCommands.define(plugin, click.player(), region.id(), region);
                        refresh();
                    }
                },
                "delete", click -> {
                    if (!allowed(click.player(), "nexusworld.command.remove")) {
                        return;
                    }
                    ConfirmMenu.builder(plugin)
                            .question(plugin.messages().text("confirm.delete", "Delete region <region>?", click.player()))
                            .placeholders(RegionCommands.ph(region))
                            .parent(this)
                            .onConfirm(p -> {
                                plugin.regions().remove(region);
                                RegionCommands.audit(plugin, p, "remove", region.world() + "/" + region.id(), "menu");
                                plugin.messages().send(p, "region.removed", RegionCommands.ph(region));
                                Menu up = parent();
                                if (up != null) {
                                    up.open(p);
                                } else {
                                    p.closeInventory();
                                }
                            })
                            .open(click.player());
                });
        template.apply(this, placeholders(plugin, region), actions);
    }

    private String command() {
        return plugin.settingsFile().getString("commands.region.name", "region");
    }

    private void prompt(Player p, String key, String perm, Consumer<String> then) {
        if (!allowed(p, perm)) {
            return;
        }
        p.closeInventory();
        plugin.nexus().chatInput().request(p, plugin.messages().text(key, "<gray>Type in chat:", p)).thenAccept(input -> {
            if (input.isEmpty() || !p.isOnline()) {
                return;
            }
            then.accept(input.get());
            open(p);
        });
    }
}
