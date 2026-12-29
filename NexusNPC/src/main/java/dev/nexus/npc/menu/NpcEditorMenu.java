package dev.nexus.npc.menu;

import dev.nexus.menus.MenuItem;
import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.npc.NexusNPC;
import dev.nexus.npc.Npc;
import dev.nexus.npc.NpcService;
import dev.nexus.npc.command.NpcCommands;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Edits one NPC. The action list is shown as paper items: right-click removes a line. New actions are typed in chat in
 * the same {@code [type] argument} form the command uses.
 */
public final class NpcEditorMenu extends Menu {

    private final NexusNPC plugin;
    private final MenuTemplate template;
    private final String id;

    public NpcEditorMenu(NexusNPC plugin, String id) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("editor")), id);
    }

    private NpcEditorMenu(NexusNPC plugin, MenuTemplate template, String id) {
        super(plugin, template.title(Placeholders.of("id", id)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.id = id;
        template.configure(this);
        permission("nexusnpc.admin.edit");
    }

    private NpcService svc() {
        return plugin.npcs();
    }

    private void ask(Player player, String key, Function<String, NpcService.Result> apply) {
        player.closeInventory();
        String prompt = plugin.messages().text("editor.prompt-" + key, "Type a value:", player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(text -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (text.isPresent()) {
                var r = apply.apply(text.get().trim());
                plugin.messages().send(player, r == NpcService.Result.OK ? "editor.saved" : "editor.bad-value");
            }
            if (player.isOnline()) {
                open(player);
            }
        }));
    }

    @Override
    protected void render() {
        Npc n = svc().get(id);
        if (n == null) {
            return;
        }
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("rename", c -> ask(c.player(), "name", t -> svc().setDisplayName(id, t)));
        actions.put("skin", c -> ask(c.player(), "skin", t -> svc().setSkin(id, t.equalsIgnoreCase("none") ? "" : t)));
        actions.put("move", c -> {
            svc().move(id, c.player().getLocation());
            refresh();
        });
        actions.put("look", c -> {
            svc().setLook(id, !n.lookAtPlayers());
            refresh();
        });
        actions.put("animation", c -> {
            Npc.Animation[] all = Npc.Animation.values();
            svc().setAnimation(id, all[(n.animation().ordinal() + 1) % all.length], 0);
            refresh();
        });
        actions.put("enabled", c -> {
            svc().setEnabled(id, !n.enabled());
            refresh();
        });
        actions.put("permission", c -> ask(c.player(), "permission", t -> svc().setPermission(id, t.equalsIgnoreCase("none") || t.equals("-") ? "" : t)));
        actions.put("add-action", c -> ask(c.player(), "action", t -> svc().addAction(id, t)));
        actions.put("clear-actions", c -> {
            svc().clearActions(id);
            refresh();
        });
        actions.put("equip", c -> {
            var inv = c.player().getInventory();
            var pieces = new org.bukkit.inventory.ItemStack[]{inv.getItemInMainHand(), inv.getHelmet(), inv.getChestplate(), inv.getLeggings(), inv.getBoots()};
            for (int i = 0; i < pieces.length; i++) {
                svc().setGear(id, i, pieces[i] == null || pieces[i].getType() == Material.AIR ? "" : pieces[i].getType().name());
            }
            refresh();
        });
        actions.put("teleport", c -> {
            if (n.location().isWorldLoaded()) {
                c.player().closeInventory();
                c.player().teleportAsync(n.location().toLocation());
            }
        });
        actions.put("delete", c -> ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("editor.confirm-delete", "Delete <id>?"))
                .placeholders(NpcCommands.info(n))
                .parent(this)
                .onConfirm(p -> {
                    svc().delete(id);
                    plugin.nexus().audit().record(p, plugin, "npc-deleted", id, "");
                    new NpcListMenu(plugin).open(p);
                })
                .open(c.player()));
        template.apply(this, NpcCommands.info(n), actions);
        List<Integer> slots = template.slots('.');
        for (int i = 0; i < n.actions().size() && i < slots.size(); i++) {
            final int index = i;
            Placeholders lp = Placeholders.of("n", i + 1).add("line", dev.nexus.core.message.TextFormatter.escape(n.actions().get(i)));
            var item = ItemBuilder.of(Material.PAPER).name(template.text("action-item.name", "<white>Action <n>"), lp)
                    .lore(template.lines("action-item.lore"), lp).build();
            set(slots.get(i), item, MenuItem.clicks(c -> {
                if (c.isRight()) {
                    svc().removeAction(id, index);
                    refresh();
                }
            }, ClickType.RIGHT));
        }
    }
}
