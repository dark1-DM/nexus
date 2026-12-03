package dev.nexus.crates.menu.editor;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.crates.Crate;
import dev.nexus.crates.CrateReward;
import dev.nexus.crates.NexusCrates;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Edits one prize. Plugin actions: weight-down-10, weight-down-1, weight-up-1, weight-up-10, set-weight (chat),
 * rarity (cycle through config.yml rarities), broadcast (toggle), set-icon (item in hand), rename (chat), remove.
 */
public final class RewardEditorMenu extends Menu {

    private final NexusCrates plugin;
    private final MenuTemplate template;
    private final String crateId;
    private final String rewardId;

    public RewardEditorMenu(NexusCrates plugin, String crateId, String rewardId) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("prize-editor")), crateId, rewardId);
    }

    private RewardEditorMenu(NexusCrates plugin, MenuTemplate template, String crateId, String rewardId) {
        super(plugin, template.title(Placeholders.of("crate_id", crateId, "reward_id", rewardId)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.crateId = crateId;
        this.rewardId = rewardId;
        template.configure(this);
        permission(EditorMenus.PERMISSION);
    }

    @Override
    protected void render() {
        Crate crate = plugin.catalog().get(crateId);
        CrateReward r = crate == null ? null : crate.reward(rewardId);
        if (r == null) {
            return;
        }
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("weight-down-10", c -> weight(c.player(), r.weight() - 10));
        actions.put("weight-down-1", c -> weight(c.player(), r.weight() - 1));
        actions.put("weight-up-1", c -> weight(c.player(), r.weight() + 1));
        actions.put("weight-up-10", c -> weight(c.player(), r.weight() + 10));
        actions.put("set-weight", c -> EditorMenus.ask(plugin, c.player(), "weight", text -> {
            try {
                double w = Double.parseDouble(text.replace(',', '.'));
                return Double.isFinite(w) && w >= 0 && w <= 1_000_000 && change(c.player(), "weight", w);
            } catch (NumberFormatException e) {
                return false;
            }
        }, this));
        actions.put("rarity", c -> {
            var section = plugin.settingsFile().getSection("rarities");
            List<String> ids = section == null ? List.of() : new ArrayList<>(section.getKeys(false));
            if (!ids.isEmpty()) {
                int i = ids.indexOf(r.rarity());
                change(c.player(), "rarity", ids.get((i + 1) % ids.size()));
            }
            refresh();
        });
        actions.put("broadcast", c -> {
            change(c.player(), "broadcast", !r.broadcast());
            refresh();
        });
        actions.put("set-icon", c -> {
            ItemStack hand = c.player().getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.messages().send(c.player(), "admin.hold-item");
                return;
            }
            if (plugin.catalog().setRewardIcon(crateId, rewardId, hand)) {
                plugin.nexus().audit().record(c.player(), plugin, "crate.prize.edit", crateId + "/" + rewardId, "icon");
            }
            refresh();
        });
        actions.put("rename", c -> EditorMenus.ask(plugin, c.player(), "prize-name",
                text -> !text.isBlank() && text.length() <= 200 && change(c.player(), "name", text), this));
        actions.put("remove", c -> ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("editor.confirm-remove-prize", "Remove <reward>?"))
                .placeholders(RewardListEditorMenu.placeholders(plugin, crate, r))
                .parent(this)
                .onConfirm(p -> {
                    plugin.catalog().removeReward(crateId, rewardId);
                    plugin.nexus().audit().record(p, plugin, "crate.prize.remove", crateId + "/" + rewardId, "");
                    plugin.messages().send(p, "admin.reward-removed", Placeholders.of("reward", rewardId, "crate_id", crateId));
                    new RewardListEditorMenu(plugin, crateId).parent(new CrateEditorMenu(plugin, crateId)).open(p);
                })
                .open(c.player()));
        Placeholders ph = RewardListEditorMenu.placeholders(plugin, crate, r);
        template.apply(this, ph, actions);
        for (int slot : template.slots('i')) {
            set(slot, ItemBuilder.from(r.iconCopy()).name(r.name())
                    .addLore(template.section().getStringList("info-lore"), ph).build());
        }
    }

    private void weight(Player player, double value) {
        change(player, "weight", Math.max(0, Math.round(value * 1000) / 1000.0));
        refresh();
    }

    private boolean change(Player player, String path, Object value) {
        boolean ok = plugin.catalog().setRewardValue(crateId, rewardId, path, value);
        if (ok) {
            plugin.nexus().audit().record(player, plugin, "crate.prize.edit", crateId + "/" + rewardId, path + " = " + value);
        }
        return ok;
    }
}
