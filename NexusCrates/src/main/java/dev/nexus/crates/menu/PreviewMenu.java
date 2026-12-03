package dev.nexus.crates.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import dev.nexus.crates.Crate;
import dev.nexus.crates.CrateReward;
import dev.nexus.crates.NexusCrates;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Every prize of a crate with its chance and rarity, rarest last. Display only. */
public final class PreviewMenu extends PaginatedMenu {

    private final NexusCrates plugin;
    private final MenuTemplate template;
    private final Crate crate;
    private final Player viewer;

    public PreviewMenu(NexusCrates plugin, Crate crate, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("preview")), crate, viewer);
    }

    private PreviewMenu(NexusCrates plugin, MenuTemplate template, Crate crate, Player viewer) {
        super(plugin, template.title(plugin.crates().placeholders(crate)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.crate = crate;
        this.viewer = viewer;
        template.configure(this);
    }

    private Placeholders ph() {
        return plugin.crates().placeholders(crate)
                .add("virtual_keys", plugin.crates().virtualKeys(viewer.getUniqueId(), crate.id()))
                .add("physical_keys", plugin.crates().physicalKeys(viewer, crate));
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<CrateReward> rewards = new ArrayList<>(crate.rewards());
        rewards.sort(Comparator.comparingDouble(CrateReward::weight).reversed());
        List<MenuItem> out = new ArrayList<>();
        for (CrateReward r : rewards) {
            Placeholders ph = ph().parsed("reward", r.name()).parsed("rarity", plugin.crates().rarity(r.rarity()))
                    .add("chance", plugin.crates().formatChance(crate.chance(r)));
            ItemBuilder b = ItemBuilder.from(r.iconCopy()).name(template.section().getString("reward-name", "<reward>"), ph)
                    .addLore(template.section().getStringList("reward-lore"), ph);
            out.add(MenuItem.display(b.build()));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, ph(), Map.of("open", click -> {
            click.player().closeInventory();
            plugin.openFromMenu(click.player(), crate);
        }));
    }
}
