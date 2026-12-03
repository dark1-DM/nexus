package dev.nexus.cosmetics.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.cosmetics.Cosmetic;
import dev.nexus.cosmetics.CosmeticType;
import dev.nexus.cosmetics.NexusCosmetics;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** The main cosmetics menu: one button per type with what is equipped, the hide switch and "take everything off". */
public final class CosmeticsMenu extends Menu {

    private final NexusCosmetics plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public CosmeticsMenu(NexusCosmetics plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("cosmetics")), viewer);
    }

    private CosmeticsMenu(NexusCosmetics plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(Placeholders.of("player", viewer.getName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
    }

    @Override
    protected void render() {
        var service = plugin.cosmetics();
        String none = plugin.messages().file().getString("none", "none");
        Placeholders ph = Placeholders.create().add("player", viewer.getName())
                .add("owned", service.ownedCount(viewer)).add("total", plugin.catalog().size())
                .add("hidden", service.hidesOthers(viewer) ? "hidden" : "shown");
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        for (CosmeticType type : CosmeticType.values()) {
            Cosmetic c = service.active(viewer, type);
            ph.parsed(type.id() + "_equipped", c == null ? none : plugin.displayName(c))
                    .add(type.id() + "_owned", service.ownedCount(viewer, type))
                    .add(type.id() + "_total", plugin.catalog().of(type).size());
            actions.put("open-" + type.id(), click -> new CategoryMenu(plugin, viewer, type).parent(this).open(viewer));
        }
        actions.put("toggle-hide", click -> {
            boolean hidden = service.toggleHide(viewer);
            plugin.messages().send(viewer, hidden ? "hide.hidden" : "hide.shown");
            plugin.nexus().sounds().play(viewer, "click");
            refresh();
        });
        actions.put("unequip-all", click -> {
            service.unequipAll(viewer);
            plugin.messages().send(viewer, "equip.unequipped-all");
            plugin.nexus().sounds().play(viewer, "success");
            refresh();
        });
        template.apply(this, ph, actions);
    }
}
