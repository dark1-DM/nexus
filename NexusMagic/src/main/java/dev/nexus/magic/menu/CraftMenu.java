package dev.nexus.magic.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.magic.MagicService;
import dev.nexus.magic.NexusMagic;
import dev.nexus.magic.SpellDef;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Spellbook recipes the player has unlocked by knowing the spells they build on. */
public final class CraftMenu extends PaginatedMenu {

    private final NexusMagic plugin;
    private final MenuTemplate template;

    public CraftMenu(NexusMagic plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("craft")));
    }

    private CraftMenu(NexusMagic plugin, MenuTemplate template) {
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
        for (SpellDef spell : svc.catalog().all()) {
            if (!svc.visible(viewer.getUniqueId(), spell)) {
                continue;
            }
            String parts = spell.recipe().components().entrySet().stream().map(e -> e.getValue() + "x " + nice(e.getKey())).collect(Collectors.joining(", "));
            Placeholders ph = Placeholders.create().parsed("spell", spell.name()).parsed("description", spell.description()).add("components", parts)
                    .add("price", spell.recipe().cost() > 0 ? plugin.nexus().economy().format(spell.recipe().cost()) : "free");
            var stack = ItemBuilder.retype(template.item("entry-item", ph), spell.icon());
            out.add(MenuItem.of(stack, click -> {
                MagicService.Craft result = svc.craft(click.player(), spell.id());
                plugin.messages().send(click.player(), "craft." + result.name().toLowerCase(Locale.ROOT), Placeholders.create().parsed("spell", spell.name()));
                plugin.nexus().sounds().play(click.player(), result == MagicService.Craft.OK ? "success" : "error");
            }));
        }
        return out;
    }

    private static String nice(Material m) {
        return m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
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
