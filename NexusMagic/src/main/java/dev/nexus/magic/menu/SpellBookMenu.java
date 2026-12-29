package dev.nexus.magic.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.magic.MagicService;
import dev.nexus.magic.NexusMagic;
import dev.nexus.magic.SpellDef;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The spells a player knows. Left click casts, right click puts the spell in the selected wand slot. */
public final class SpellBookMenu extends PaginatedMenu {

    private final NexusMagic plugin;
    private final MenuTemplate template;

    public SpellBookMenu(NexusMagic plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("book")));
    }

    private SpellBookMenu(NexusMagic plugin, MenuTemplate template) {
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
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        if (viewer == null) {
            return out;
        }
        MagicService svc = plugin.service();
        for (SpellDef spell : svc.spellsOf(viewer.getUniqueId())) {
            int level = svc.masteryLevel(viewer.getUniqueId(), spell.id());
            Placeholders ph = Placeholders.create().parsed("spell", spell.name()).parsed("description", spell.description()).add("school", spell.school())
                    .add("cost", svc.costOf(viewer.getUniqueId(), spell)).add("cooldown", spell.cooldownSeconds()).add("level", level)
                    .add("casts", svc.castsOf(viewer.getUniqueId(), spell.id()));
            var stack = ItemBuilder.retype(template.item("entry-item", ph), spell.icon());
            out.add(MenuItem.of(stack, MenuItem.clicks(click -> {
                if (click.isRight()) {
                    if (svc.bind(click.player(), svc.selected(click.player().getUniqueId()), spell.id())) {
                        plugin.messages().send(click.player(), "bound", Placeholders.create().add("slot", svc.selected(click.player().getUniqueId()) + 1).parsed("spell", spell.name()));
                    }
                } else {
                    click.player().closeInventory();
                    plugin.listener().report(click.player(), svc.cast(click.player(), spell.id()));
                }
            }, ClickType.RIGHT)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Player viewer = viewer();
        Placeholders ph = Placeholders.create();
        if (viewer != null) {
            ph.add("mana", (int) plugin.service().mana(viewer.getUniqueId())).add("max", (int) plugin.service().maxMana(viewer.getUniqueId()));
        }
        template.apply(this, ph, Map.of());
    }
}
