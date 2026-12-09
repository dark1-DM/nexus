package dev.nexus.mail.menu;

import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.message.Placeholders;
import dev.nexus.mail.NexusMail;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** The players whose mail you do not want. Click one to unblock; the add button blocks a typed name. */
public final class BlocksMenu extends PaginatedMenu {

    private final NexusMail plugin;
    private final MenuTemplate template;
    private List<String[]> blocked = List.of();

    public BlocksMenu(NexusMail plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("blocks")));
    }

    private BlocksMenu(NexusMail plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        reload(player);
    }

    private void reload(Player player) {
        plugin.mail().repository().blockedWithNames(player.getUniqueId()).thenAccept(list -> MailMenus.onMain(plugin, () -> {
            blocked = list;
            if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                refresh();
            }
        }));
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (String[] row : blocked) {
            UUID id = UUID.fromString(row[0]);
            String name = row[1] == null ? row[0] : row[1];
            out.add(MenuItem.of(MailMenus.head(template.item("player-item", Placeholders.of("player", name)), id), click ->
                    plugin.mail().unblock(click.player().getUniqueId(), id).thenRun(() -> MailMenus.onMain(plugin, () -> {
                        plugin.messages().send(click.player(), "mail.unblocked", Placeholders.of("player", name));
                        plugin.nexus().sounds().play(click.player(), "success");
                        reload(click.player());
                    }))));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("add", click -> MailMenus.prompt(plugin, click.player(), "menus.blocks.prompt-name",
                "<gray>Type the name of the player to block (or <white>cancel</white>).", name -> MailMenus.onMain(plugin, () ->
                        PlayerArgs.resolve(plugin, plugin.nexus(), click.player(), name.strip(), (uuid, resolved) ->
                                plugin.mail().block(click.player().getUniqueId(), uuid, resolved).thenRun(() -> MailMenus.onMain(plugin, () -> {
                                    plugin.messages().send(click.player(), "mail.blocked", Placeholders.of("player", resolved));
                                    new BlocksMenu(plugin).parent(parent()).open(click.player());
                                }))))));
        template.apply(this, Placeholders.create(), actions);
    }
}
