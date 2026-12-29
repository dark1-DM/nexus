package dev.nexus.holograms.menu;

import dev.nexus.menus.MenuItem;
import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.holograms.Hologram;
import dev.nexus.holograms.HologramService;
import dev.nexus.holograms.Line;
import dev.nexus.holograms.NexusHolograms;
import dev.nexus.holograms.command.HologramCommands;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Edits one hologram. Line items: left-click changes the text, right-click removes the line, shift-left and
 * shift-right move it up or down. Everything is saved at once.
 */
public final class HologramEditorMenu extends Menu {

    private static final int[] INTERVALS = {0, 10, 20, 40, 100, 200, 600};

    private final NexusHolograms plugin;
    private final MenuTemplate template;
    private final String name;

    public HologramEditorMenu(NexusHolograms plugin, String name) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("editor")), name);
    }

    private HologramEditorMenu(NexusHolograms plugin, MenuTemplate template, String name) {
        super(plugin, template.title(Placeholders.of("name", name)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.name = name;
        template.configure(this);
        permission("nexusholograms.admin.edit");
    }

    private HologramService svc() {
        return plugin.holograms();
    }

    private void ask(Player player, String promptKey, Function<String, HologramService.Result> apply) {
        player.closeInventory();
        String prompt = plugin.messages().text("editor.prompt-" + promptKey, "Type a value:", player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(text -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (text.isPresent()) {
                var r = apply.apply(text.get().trim());
                plugin.messages().send(player, r == HologramService.Result.OK ? "editor.saved" : "editor.bad-value");
            }
            if (player.isOnline()) {
                open(player);
            }
        }));
    }

    @Override
    protected void render() {
        Hologram h = svc().get(name);
        if (h == null) {
            return;
        }
        Placeholders ph = HologramCommands.info(h);
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("add-text", c -> ask(c.player(), "line", t -> svc().addLine(name, Line.text(t))));
        actions.put("add-item", c -> {
            Material m = c.player().getInventory().getItemInMainHand().getType();
            if (m.isAir()) {
                plugin.messages().send(c.player(), "editor.hold-item");
                return;
            }
            svc().addLine(name, Line.item(m.name()));
            refresh();
        });
        actions.put("move-here", c -> {
            svc().move(name, c.player().getLocation());
            refresh();
        });
        actions.put("personal", c -> {
            svc().setPersonal(name, !h.personal());
            refresh();
        });
        actions.put("enabled", c -> {
            svc().setEnabled(name, !h.enabled());
            refresh();
        });
        actions.put("interval", c -> {
            int next = INTERVALS[0];
            for (int i = 0; i < INTERVALS.length; i++) {
                if (INTERVALS[i] == h.updateTicks()) {
                    next = INTERVALS[(i + 1) % INTERVALS.length];
                    break;
                }
            }
            svc().setInterval(name, next);
            refresh();
        });
        actions.put("permission", c -> ask(c.player(), "permission",
                t -> svc().setPermission(name, t.equalsIgnoreCase("none") || t.equals("-") ? "" : t)));
        actions.put("teleport", c -> {
            if (h.location().isWorldLoaded()) {
                c.player().closeInventory();
                c.player().teleportAsync(h.location().toLocation());
            }
        });
        actions.put("delete", c -> ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("editor.confirm-delete", "Delete <name>?"))
                .placeholders(ph)
                .parent(this)
                .onConfirm(p -> {
                    svc().delete(name);
                    plugin.nexus().audit().record(p, plugin, "holograms-deleted", name, "");
                    new HologramListMenu(plugin).open(p);
                })
                .open(c.player()));
        template.apply(this, ph, actions);
        List<Integer> slots = template.slots('.');
        for (int i = 0; i < h.lines().size() && i < slots.size(); i++) {
            final int index = i;
            Line line = h.lines().get(i);
            Placeholders lp = Placeholders.of("n", String.valueOf(i + 1)).add("content", dev.nexus.core.message.TextFormatter.escape(line.content()));
            var item = ItemBuilder.of(line.type() == Line.Type.TEXT ? Material.PAPER : Material.ITEM_FRAME)
                    .name(template.text("line-item.name", "<white>Line <n>"), lp)
                    .lore(template.lines("line-item.lore"), lp).build();
            set(slots.get(i), item, MenuItem.clicks(c -> {
                if (c.isShift()) {
                    svc().swapLines(name, index, c.isRight() ? index + 1 : index - 1);
                } else if (c.isRight()) {
                    svc().removeLine(name, index);
                } else if (line.type() == Line.Type.TEXT) {
                    ask(c.player(), "line", t -> svc().setLine(name, index, Line.text(t)));
                    return;
                } else {
                    return;
                }
                refresh();
            }, ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT));
        }
    }
}
