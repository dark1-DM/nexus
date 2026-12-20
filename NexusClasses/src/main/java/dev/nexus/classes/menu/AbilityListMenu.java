package dev.nexus.classes.menu;

import dev.nexus.classes.ClassDef;
import dev.nexus.classes.ClassService;
import dev.nexus.classes.NexusClasses;
import dev.nexus.classes.command.ClassCommands;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The abilities of the viewer's class. Opened for a loadout slot, a click puts the ability in that slot. */
public final class AbilityListMenu extends PaginatedMenu {

    private final NexusClasses plugin;
    private final MenuTemplate template;
    private final int slot;

    /** @param slot the loadout slot a click fills, or -1 to only look */
    public AbilityListMenu(NexusClasses plugin, int slot) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("abilities")), slot);
    }

    private AbilityListMenu(NexusClasses plugin, MenuTemplate template, int slot) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.slot = slot;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        if (viewer == null) {
            return out;
        }
        ClassService svc = plugin.service();
        ClassDef def = svc.classOf(viewer.getUniqueId());
        if (def == null) {
            return out;
        }
        for (ClassDef.AbilityDef a : svc.abilitiesOf(viewer.getUniqueId())) {
            boolean open = svc.unlocked(viewer.getUniqueId(), a);
            long cd = svc.cooldownLeft(viewer, def, a);
            Placeholders ph = Placeholders.create().parsed("ability", a.name()).parsed("description", a.description()).add("level", a.unlockLevel())
                    .add("cooldown", a.cooldownSeconds()).add("type", a.action().type().name().toLowerCase(java.util.Locale.ROOT))
                    .parsed("state", open ? (cd > 0 ? template.text("state-cooldown", "Ready in <time>").replace("<time>", plugin.nexus().time().formatMillis(cd))
                            : template.text("state-ready", "Unlocked")) : template.text("state-locked", "Unlocks at level <level>").replace("<level>", String.valueOf(a.unlockLevel())));
            var stack = ItemBuilder.retype(template.item(open ? "entry-item" : "locked-item", ph), open ? Material.NETHER_STAR : Material.GRAY_DYE);
            out.add(MenuItem.of(stack, click -> {
                if (slot < 0) {
                    return;
                }
                ClassCommands.reportResult(plugin, click.player(), svc.assign(click.player(), slot, a.id()), a.name());
                if (hasParent()) {
                    parent().refresh();
                    back(click.player());
                }
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }
}
