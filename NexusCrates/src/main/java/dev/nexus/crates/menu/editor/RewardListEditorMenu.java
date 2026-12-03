package dev.nexus.crates.menu.editor;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.crates.Crate;
import dev.nexus.crates.CrateReward;
import dev.nexus.crates.NexusCrates;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The prizes of one crate with their chances (click to edit) and a button that adds the held item as a prize. */
public final class RewardListEditorMenu extends PaginatedMenu {

    private final NexusCrates plugin;
    private final MenuTemplate template;
    private final String crateId;

    public RewardListEditorMenu(NexusCrates plugin, String crateId) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("prize-list-editor")), crateId);
    }

    private RewardListEditorMenu(NexusCrates plugin, MenuTemplate template, String crateId) {
        super(plugin, template.title(Placeholders.of("crate_id", crateId)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.crateId = crateId;
        template.configure(this);
        permission(EditorMenus.PERMISSION);
    }

    static Placeholders placeholders(NexusCrates plugin, Crate crate, CrateReward r) {
        return plugin.crates().placeholders(crate).add("reward_id", r.id()).parsed("reward", r.name())
                .parsed("rarity", plugin.crates().rarity(r.rarity()))
                .add("weight", formatWeight(r.weight()))
                .add("chance", plugin.crates().formatChance(crate.chance(r)))
                .add("broadcast", EditorMenus.yesNo(plugin, r.broadcast()));
    }

    static String formatWeight(double w) {
        return w == Math.rint(w) ? String.valueOf((long) w) : String.valueOf(w);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        Crate crate = plugin.catalog().get(crateId);
        List<MenuItem> out = new ArrayList<>();
        if (crate == null) {
            return out;
        }
        for (CrateReward r : crate.rewards()) {
            Placeholders ph = placeholders(plugin, crate, r);
            out.add(MenuItem.of(ItemBuilder.from(r.iconCopy()).name(r.name())
                    .addLore(template.section().getStringList("prize-lore"), ph).build(),
                    click -> new RewardEditorMenu(plugin, crateId, r.id()).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Crate crate = plugin.catalog().get(crateId);
        if (crate == null) {
            return;
        }
        template.apply(this, plugin.crates().placeholders(crate).add("rewards", crate.rewards().size()), Map.of(
                "add-held", click -> {
                    ItemStack hand = click.player().getInventory().getItemInMainHand();
                    if (hand.getType().isAir()) {
                        plugin.messages().send(click.player(), "admin.hold-item");
                        return;
                    }
                    String id = plugin.catalog().nextRewardId(crateId, hand);
                    double weight = plugin.settingsFile().getDouble("editor.default-weight", 10);
                    if (plugin.catalog().addItemReward(crateId, id, hand, weight)) {
                        plugin.nexus().audit().record(click.player(), plugin, "crate.prize.add", crateId + "/" + id, "");
                        Crate updated = plugin.catalog().get(crateId);
                        plugin.messages().send(click.player(), "admin.reward-added", plugin.crates().placeholders(updated)
                                .add("reward_id", id).add("chance", plugin.crates().formatChance(updated.chance(updated.reward(id)))));
                    }
                    refresh();
                }));
    }
}
