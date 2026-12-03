package dev.nexus.crates.menu.editor;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import dev.nexus.crates.Animation;
import dev.nexus.crates.Crate;
import dev.nexus.crates.KeyMode;
import dev.nexus.crates.NexusCrates;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Edits one crate. Plugin actions: rename, set-icon (item in hand), key-mode, animation (click to cycle),
 * preview (toggle), set-permission, get-key, prizes, stats, delete. Every change is saved to crates.yml at once.
 */
public final class CrateEditorMenu extends Menu {

    private final NexusCrates plugin;
    private final MenuTemplate template;
    private final String crateId;

    public CrateEditorMenu(NexusCrates plugin, String crateId) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("crate-editor")), crateId);
    }

    private CrateEditorMenu(NexusCrates plugin, MenuTemplate template, String crateId) {
        super(plugin, template.title(Placeholders.of("crate_id", crateId)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.crateId = crateId;
        template.configure(this);
        permission(EditorMenus.PERMISSION);
    }

    static Placeholders placeholders(NexusCrates plugin, Crate crate) {
        String none = plugin.messages().file().getString("editor.none", "none");
        return plugin.crates().placeholders(crate)
                .add("mode", crate.keyMode().name().toLowerCase(Locale.ROOT))
                .add("animation", crate.animation().name().toLowerCase(Locale.ROOT))
                .add("preview", EditorMenus.yesNo(plugin, crate.preview()))
                .add("permission", crate.permission().isEmpty() ? none : crate.permission())
                .add("rewards", crate.rewards().size())
                .add("blocks", crate.blocks().size())
                .add("icon", crate.icon().getType().name().toLowerCase(Locale.ROOT));
    }

    private Crate crate() {
        return plugin.catalog().get(crateId);
    }

    @Override
    protected void render() {
        Crate crate = crate();
        if (crate == null) {
            return;
        }
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("rename", c -> EditorMenus.ask(plugin, c.player(), "crate-name",
                text -> !text.isBlank() && text.length() <= 200 && change(c.player(), "name", text), this));
        actions.put("set-icon", c -> {
            ItemStack hand = c.player().getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.messages().send(c.player(), "admin.hold-item");
                return;
            }
            change(c.player(), "icon", hand.getType().name());
            refresh();
        });
        actions.put("key-mode", c -> {
            KeyMode[] all = KeyMode.values();
            change(c.player(), "key-mode", all[(crate.keyMode().ordinal() + 1) % all.length].name().toLowerCase(Locale.ROOT));
            refresh();
        });
        actions.put("animation", c -> {
            Animation[] all = Animation.values();
            change(c.player(), "animation", all[(crate.animation().ordinal() + 1) % all.length].name().toLowerCase(Locale.ROOT));
            refresh();
        });
        actions.put("preview", c -> {
            change(c.player(), "preview", !crate.preview());
            refresh();
        });
        actions.put("set-permission", c -> EditorMenus.ask(plugin, c.player(), "crate-permission", text -> {
            String value = text.equalsIgnoreCase("none") || text.equals("-") ? "" : text.toLowerCase(Locale.ROOT);
            return value.matches("[a-z0-9_.*-]{0,100}") && change(c.player(), "permission", value);
        }, this));
        actions.put("get-key", c -> {
            plugin.crates().givePhysical(c.player(), crate, 1);
            plugin.messages().send(c.player(), "keys.received", plugin.crates().placeholders(crate).add("amount", 1));
        });
        actions.put("prizes", c -> new RewardListEditorMenu(plugin, crateId).parent(this).open(c.player()));
        actions.put("stats", c -> new dev.nexus.crates.menu.StatsMenu(plugin, c.player(), crateId).parent(this).open(c.player()));
        actions.put("delete", c -> ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("editor.confirm-delete-crate", "Delete <crate>?"))
                .placeholders(plugin.crates().placeholders(crate))
                .parent(this)
                .onConfirm(p -> {
                    plugin.catalog().deleteCrate(crateId);
                    plugin.holograms().respawnAll();
                    plugin.nexus().audit().record(p, plugin, "crate.delete", crateId, "");
                    plugin.messages().send(p, "editor.crate-deleted", Placeholders.of("crate_id", crateId));
                    new CrateListEditorMenu(plugin).open(p);
                })
                .open(c.player()));
        template.apply(this, placeholders(plugin, crate), actions);
        for (int slot : template.slots('i')) {
            set(slot, ItemBuilder.from(crate.icon()).name(crate.displayName())
                    .addLore(template.section().getStringList("info-lore"), placeholders(plugin, crate)).build());
        }
        for (int slot : template.slots('k')) {
            set(slot, ItemBuilder.from(plugin.crates().keyItem(crate, 1))
                    .addLore(template.section().getStringList("key-lore"), placeholders(plugin, crate)).build(),
                    actions.get("get-key"));
        }
    }

    private boolean change(Player player, String path, Object value) {
        boolean ok = plugin.catalog().setCrateValue(crateId, path, value);
        if (ok) {
            plugin.holograms().respawnAll();
            plugin.nexus().audit().record(player, plugin, "crate.edit", crateId, path + " = " + value);
        }
        return ok;
    }

    static boolean validMaterial(String name) {
        Material m = ItemParser.parseMaterial(name);
        return m != null && m.isItem();
    }
}
