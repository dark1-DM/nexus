package dev.nexus.classes.menu;

import dev.nexus.classes.ClassDef;
import dev.nexus.classes.ClassStore;
import dev.nexus.classes.NexusClasses;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** For admins: how many players use each class, their average level and the casts so far, with the multipliers in effect. */
public final class BalanceMenu extends PaginatedMenu {

    private final NexusClasses plugin;
    private final MenuTemplate template;
    private volatile List<ClassStore.Usage> usage = List.of();
    private volatile boolean loaded;

    public BalanceMenu(NexusClasses plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("balance")));
    }

    private BalanceMenu(NexusClasses plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.service().store().usage().thenAccept(list -> {
            usage = list;
            loaded = true;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                    refresh();
                }
            });
        });
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (ClassDef def : plugin.service().catalog().all()) {
            ClassStore.Usage u = usage.stream().filter(x -> x.classId().equals(def.id())).findFirst().orElse(new ClassStore.Usage(def.id(), 0, 0, 0));
            Placeholders ph = Placeholders.create().parsed("class", def.name()).add("role", def.role().name().toLowerCase(Locale.ROOT)).add("players", u.players())
                    .add("avg_level", String.format(Locale.ROOT, "%.1f", u.avgLevel())).add("casts", u.casts())
                    .add("damage", String.format(Locale.ROOT, "%.2f", def.damageMultiplier())).add("heal", String.format(Locale.ROOT, "%.2f", def.healMultiplier()));
            out.add(MenuItem.display(ItemBuilder.retype(template.item("entry-item", ph), def.icon())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item(loaded ? "empty-item" : "loading-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }
}
