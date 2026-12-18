package dev.nexus.store.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.store.NexusStore;
import dev.nexus.store.StoreCategory;
import dev.nexus.store.StoreEditor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** The store's main menu: one button per category and the buyer's coin balance. In editor mode it also adds categories. */
public final class StoreMenu extends Menu {

    private final NexusStore plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final boolean editing;

    public StoreMenu(NexusStore plugin, Player viewer) {
        this(plugin, viewer, false);
    }

    public StoreMenu(NexusStore plugin, Player viewer, boolean editing) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("main")), viewer, editing);
    }

    private StoreMenu(NexusStore plugin, MenuTemplate template, Player viewer, boolean editing) {
        super(plugin, editing ? plugin.messages().get("editor.title") : template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.editing = editing;
        template.configure(this);
        permission(editing ? StoreEditor.PERMISSION : "nexusstore.use");
    }

    @Override
    protected void render() {
        var store = plugin.store();
        Placeholders ph = Placeholders.create()
                .add("balance", store.format(store.balance(viewer)))
                .add("currency", store.currencyId())
                .add("categories", store.catalog().categories().size())
                .add("products", store.catalog().productCount());
        Map<String, Consumer<MenuClick>> handlers = new HashMap<>();
        handlers.put("history", c -> HistoryMenu.open(plugin, c.player(), this));
        if (editing) {
            handlers.put("add-category", this::addCategory);
        }
        template.apply(this, ph, handlers);
        List<Integer> free = new ArrayList<>(template.slots('.'));
        for (StoreCategory category : store.catalog().categories()) {
            if (!editing && !store.canSee(viewer, category)) {
                continue;
            }
            int slot = category.slot();
            if (slot < 0 || slot >= size()) {
                if (free.isEmpty()) {
                    continue;
                }
                slot = free.removeFirst();
            } else {
                free.remove((Integer) slot);
            }
            Placeholders cph = Placeholders.create().parsed("category", category.name()).add("products", category.products().size());
            var builder = ItemBuilder.from(ItemBuilder.retype(template.item("category-item", cph), category.icon()))
                    .addLore(category.description(), cph);
            if (editing) {
                builder.addLore(plugin.menus().getStringList("editor.category-lines"), cph.add("id", category.id()));
            }
            set(slot, builder.build(), click -> {
                new CategoryMenu(plugin, viewer, category.id(), editing).parent(this).open(click.player());
            });
        }
    }

    private void addCategory(MenuClick click) {
        ChatPrompt.ask(plugin, plugin.messages(), click.player(), "editor.prompt-category-id", this, text -> {
            String id = text.strip().toLowerCase(Locale.ROOT);
            if (plugin.editor().addCategory(id, null)) {
                plugin.messages().send(click.player(), "editor.category-added", Placeholders.of("category", id));
            } else {
                plugin.messages().send(click.player(), "editor.failed");
            }
            return true;
        });
    }

}
