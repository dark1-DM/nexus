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
import java.util.function.Consumer;

/** Chooses the recipient: online players, or a button to type any name (offline players included). */
public final class PickerMenu extends PaginatedMenu {

    private final NexusMail plugin;
    private final MenuTemplate template;

    public PickerMenu(NexusMail plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("picker")));
    }

    private PickerMenu(NexusMail plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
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
        for (Player target : plugin.getServer().getOnlinePlayers()) {
            if (viewer == null || (!plugin.mail().settings().allowSelf() && target.equals(viewer)) || !matches(target.getName())) {
                continue;
            }
            out.add(MenuItem.of(MailMenus.head(template.item("player-item", Placeholders.of("player", target.getName())),
                    target.getUniqueId()), click -> choose(click.player(), target.getUniqueId(), target.getName())));
        }
        return out;
    }

    private void choose(Player player, java.util.UUID id, String name) {
        plugin.mail().draft(player.getUniqueId()).recipient(id, name);
        plugin.nexus().sounds().play(player, "click");
        back(player);
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("type", click -> MailMenus.prompt(plugin, click.player(), "menus.picker.prompt-name",
                "<gray>Type the player's name in chat (or <white>cancel</white>).", name -> MailMenus.onMain(plugin, () ->
                        PlayerArgs.resolve(plugin, plugin.nexus(), click.player(), name.strip(), (uuid, resolved) -> {
                            plugin.mail().draft(click.player().getUniqueId()).recipient(uuid, resolved);
                            back(click.player());
                        }))));
        template.apply(this, Placeholders.create(), actions);
    }
}
