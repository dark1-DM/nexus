package dev.nexus.kits.editor;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.kits.Kit;
import dev.nexus.kits.KitCatalog;
import dev.nexus.kits.NexusKits;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Staff list of every kit (/kit editor). A click opens the kit's editor; 'N' creates a new kit. */
public final class KitEditorMenu extends PaginatedMenu {

    public static final String PERMISSION = "nexuskits.admin.edit";

    private final NexusKits plugin;
    private final MenuTemplate template;

    public KitEditorMenu(NexusKits plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("editor")));
    }

    private KitEditorMenu(NexusKits plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        permission(PERMISSION);
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Kit kit : plugin.catalog().all()) {
            Placeholders ph = plugin.kits().placeholders(kit);
            ItemStack item = ItemBuilder.retype(template.item("kit-item", ph), kit.icon());
            if (kit.isTimed()) {
                item = ItemBuilder.from(item).addLore(template.section().getStringList("timed-lore"), ph).build();
            }
            String id = kit.id();
            out.add(MenuItem.of(item, click -> new KitEditMenu(plugin, id).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("count", plugin.catalog().all().size()),
                Map.of("create", click -> create(click.player())));
    }

    private void create(Player player) {
        player.closeInventory();
        plugin.nexus().chatInput().request(player, plugin.promptText("prompt.create", player)).thenAccept(input -> {
            if (!player.isOnline()) {
                return;
            }
            if (input.isEmpty()) {
                open(player);
                return;
            }
            String id = input.get().strip().toLowerCase(Locale.ROOT);
            if (!KitCatalog.ID.matcher(id).matches()) {
                plugin.messages().send(player, "admin.bad-id", Placeholders.of("kit", input.get()));
                open(player);
                return;
            }
            ItemStack hand = player.getInventory().getItemInMainHand();
            if (!plugin.catalog().create(id, hand.getType().isAir() || !hand.getType().isItem() ? Material.CHEST : hand.getType())) {
                plugin.messages().send(player, "admin.exists", Placeholders.of("kit", id));
                open(player);
                return;
            }
            plugin.messages().send(player, "editor.created", Placeholders.of("kit", id));
            new KitEditMenu(plugin, id).parent(this).open(player);
        });
    }
}
