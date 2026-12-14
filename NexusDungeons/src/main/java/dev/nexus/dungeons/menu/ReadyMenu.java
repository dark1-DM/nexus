package dev.nexus.dungeons.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.dungeons.NexusDungeons;
import dev.nexus.dungeons.ReadyCheck;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** The lobby: who is ready, and the buttons to answer. The menu refreshes itself while it is open. */
public final class ReadyMenu extends PaginatedMenu {

    private final NexusDungeons plugin;
    private final MenuTemplate template;
    private final ReadyCheck check;

    public static void open(NexusDungeons plugin, Player player) {
        plugin.service().checkOf(player.getUniqueId()).ifPresent(check -> {
            ReadyMenu menu = new ReadyMenu(plugin, MenuTemplate.from(plugin.menus().getSection("ready")), check);
            menu.open(player);
        });
    }

    private ReadyMenu(NexusDungeons plugin, MenuTemplate template, ReadyCheck check) {
        super(plugin, template.title(Placeholders.create().parsed("dungeon", check.definition().display().replaceAll("<[^>]*>", ""))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.check = check;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Map.Entry<UUID, String> e : check.members().entrySet()) {
            boolean ready = check.isReady(e.getKey());
            String state = e.getKey().equals(check.leader()) ? "<#9d8cff>Leader" : ready ? "<#7CE08A>Ready" : "<#FFB84D>Waiting";
            Placeholders ph = Placeholders.create().add("name", e.getValue()).parsed("state", state).parsed("dungeon", check.definition().display());
            out.add(MenuItem.display(ItemBuilder.retype(template.item("entry-item", ph), ready ? Material.LIME_DYE : Material.GRAY_DYE)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("entry-item", Placeholders.create().add("name", "-").add("state", "-").add("dungeon", "")));
    }

    @Override
    protected void renderFrame() {
        Map<String, Consumer<MenuClick>> handlers = Map.of(
                "ready-yes", c -> answer(c, true),
                "ready-no", c -> answer(c, false),
                "ready-leave", c -> {
                    c.player().closeInventory();
                    plugin.service().leave(c.player());
                });
        template.apply(this, Placeholders.create(), handlers);
    }

    private void answer(MenuClick c, boolean value) {
        plugin.service().ready(c.player(), value);
        refresh();
    }
}
