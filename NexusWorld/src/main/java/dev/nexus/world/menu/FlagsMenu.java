package dev.nexus.world.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.world.NexusWorld;
import dev.nexus.world.command.RegionCommands;
import dev.nexus.world.region.Region;
import dev.nexus.world.region.RegionFlag;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The flag editor: one button per flag. A click cycles unset -> allow -> deny -> unset (Bedrock: the same single
 * tap); right-click clears the flag.
 */
public final class FlagsMenu extends PaginatedMenu {

    private final NexusWorld plugin;
    private final MenuTemplate template;
    private final Region region;

    public FlagsMenu(NexusWorld plugin, Region region) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("flags")), region);
    }

    private FlagsMenu(NexusWorld plugin, MenuTemplate template, Region region) {
        super(plugin, template.title(RegionCommands.ph(region)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.region = region;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (RegionFlag flag : RegionFlag.values()) {
            Boolean own = region.flags().get(flag);
            Boolean inherited = region.flagInherited(flag);
            String stateKey = own == null ? "unset" : own ? "allow" : "deny";
            Placeholders ph = RegionCommands.ph(region).add("flag", flag.key())
                    .add("value", RegionCommands.stateName(plugin, own))
                    .add("inherited", own == null && inherited != null ? RegionCommands.stateName(plugin, inherited) : "-")
                    .add("description", plugin.messages().text("flag-descriptions." + flag.key(), flag.key(), viewer()));
            Material icon = Material.matchMaterial(template.text("flag-icons." + flag.key(), flag.icon()));
            ItemBuilder b = ItemBuilder.from(template.item("flag-item-" + stateKey, ph));
            if (icon != null && icon.isItem()) {
                b = ItemBuilder.from(ItemBuilder.retype(b.build(), icon));
            }
            out.add(MenuItem.of(b.glow(own != null && own).build(), MenuItem.clicks(click -> cycle(click, flag), ClickType.RIGHT)));
        }
        return out;
    }

    private void cycle(MenuClick click, RegionFlag flag) {
        if (!plugin.nexus().permissions().has(click.player(), "nexusworld.command.flag")) {
            plugin.nexus().coreMessages().send(click.player(), "general.no-permission");
            return;
        }
        Boolean now = region.flags().get(flag);
        Boolean next = click.isRight() ? null : now == null ? Boolean.TRUE : now ? Boolean.FALSE : null;
        plugin.regions().setFlag(region, flag, next);
        RegionCommands.audit(plugin, click.player(), "flag", region.world() + "/" + region.id(),
                flag.key() + "=" + RegionCommands.stateName(plugin, next));
        plugin.nexus().sounds().play(click.player(), "click");
        refresh();
    }

    @Override
    protected void renderFrame() {
        Map<String, Consumer<MenuClick>> actions = Map.of("commands", click -> {
            if (!plugin.nexus().permissions().has(click.player(), "nexusworld.command.flag")) {
                plugin.nexus().coreMessages().send(click.player(), "general.no-permission");
                return;
            }
            click.player().closeInventory();
            plugin.nexus().chatInput().request(click.player(), plugin.messages().text("prompt.commands",
                    "<gray>Type the blocked commands:", click.player())).thenAccept(input -> {
                if (input.isEmpty() || !click.player().isOnline()) {
                    return;
                }
                click.player().performCommand(plugin.settingsFile().getString("commands.region.name", "region")
                        + " commands " + region.world() + ":" + region.id() + " " + input.get());
                open(click.player());
            });
        });
        template.apply(this, RegionMenu.placeholders(plugin, region), actions);
    }
}
