package dev.nexus.mounts.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.mounts.MountData;
import dev.nexus.mounts.MountKind;
import dev.nexus.mounts.MountService;
import dev.nexus.mounts.NexusMounts;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** One mount: call it, rename it, upgrade speed, jump and health, release it. */
public final class MountMenu extends Menu {

    private final NexusMounts plugin;
    private final MenuTemplate template;
    private final MountData mount;

    public MountMenu(NexusMounts plugin, MountData mount) {
        this(plugin, mount, MenuTemplate.from(plugin.menus().getSection("mount")));
    }

    private MountMenu(NexusMounts plugin, MountData mount, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("name", mount.name)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.mount = mount;
        template.configure(this);
    }

    @Override
    protected void render() {
        MountService s = plugin.service();
        MountKind k = s.kind(mount.kind);
        if (k == null) {
            return;
        }
        Placeholders ph = GarageMenu.describe(plugin, mount).add("speed-cost", (long) s.upgradeCost(mount, MountService.Stat.SPEED))
                .add("jump-cost", (long) s.upgradeCost(mount, MountService.Stat.JUMP)).add("health-cost", (long) s.upgradeCost(mount, MountService.Stat.HEALTH));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("call", c -> {
            if (s.outOf(c.player().getUniqueId()).filter(o -> o.mount().id == mount.id).isPresent()) {
                s.dismiss(c.player().getUniqueId());
            } else {
                MountService.Result r = s.summon(c.player(), mount);
                if (r != MountService.Result.OK) {
                    plugin.messages().send(c.player(), "summon." + r.name().toLowerCase());
                } else {
                    c.player().closeInventory();
                    return;
                }
            }
            refresh();
        });
        actions.put("rename", c -> {
            Player p = c.player();
            p.closeInventory();
            plugin.nexus().chatInput().request(p, plugin.messages().text("rename.prompt", "Type the new name.", p)).thenAccept(input -> org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (input.isPresent()) {
                    plugin.messages().send(p, s.rename(p, mount, input.get()) ? "rename.ok" : "rename.bad", Placeholders.of("name", input.get()));
                }
            }));
        });
        for (MountService.Stat stat : MountService.Stat.values()) {
            actions.put("upgrade-" + stat.name().toLowerCase(), c -> {
                plugin.messages().send(c.player(), "upgrade." + s.upgrade(c.player(), mount, stat).name().toLowerCase());
                refresh();
            });
        }
        actions.put("release", c -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.release", "Release <name> for good?", c.player()))
                .placeholders(Placeholders.of("name", mount.name)).parent(this).onConfirm(p -> s.release(p, mount.id).thenAccept(ok -> org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                    plugin.messages().send(p, "released", Placeholders.of("name", mount.name));
                    new GarageMenu(plugin).open(p);
                }))).open(c.player()));
        template.apply(this, ph, actions);
        for (int slot : template.slots('i')) {
            set(slot, ItemBuilder.retype(template.item("info-item", ph), k.icon() == null ? Material.SADDLE : k.icon()), null);
        }
    }
}
