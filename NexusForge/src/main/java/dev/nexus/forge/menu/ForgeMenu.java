package dev.nexus.forge.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.forge.ForgeService;
import dev.nexus.forge.ForgeSettings;
import dev.nexus.forge.ForgeState;
import dev.nexus.forge.NexusForge;
import dev.nexus.forge.command.ForgeCommands;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The forge station. It works on the item in the player's main hand and shows odds and costs before every attempt.
 * Each button remembers the item's revision from when the menu was drawn: if the item changed since (another menu,
 * another session, a trade), the click is refused and the menu draws again.
 */
public final class ForgeMenu extends Menu {

    private final NexusForge plugin;
    private final MenuTemplate template;

    public ForgeMenu(NexusForge plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("forge")));
    }

    private ForgeMenu(NexusForge plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        if (viewer == null) {
            template.apply(this, Placeholders.create(), Map.of());
            return;
        }
        ForgeService svc = plugin.service();
        ForgeSettings s = svc.settings();
        ItemStack held = viewer.getInventory().getItemInMainHand();
        boolean forgeable = svc.forgeable(held);
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        Placeholders ph = Placeholders.create().add("fails", svc.fails(viewer.getUniqueId())).add("charms", svc.charmCount(viewer));
        if (forgeable) {
            ForgeState state = svc.appraise(held);
            viewer.getInventory().setItemInMainHand(held);
            held = viewer.getInventory().getItemInMainHand();
            String rev = state.rev();
            ForgeService.Odds odds = svc.odds(viewer, held);
            ForgeSettings.Quality q = s.quality(state.quality());
            ph.add("level", state.level()).add("max_level", s.maxLevel()).add("chance", String.format(Locale.ROOT, "%.0f", odds.chance()))
                    .add("pity", String.format(Locale.ROOT, "%.0f", odds.pityBonus())).add("money", svc.settings().moneyAt(state.level()))
                    .add("materials", odds.materials()).add("material", pretty(s.upgradeMaterial()))
                    .parsed("failure", plugin.messages().text("failure." + odds.failure().name().toLowerCase(Locale.ROOT), odds.failure().name(), viewer))
                    .parsed("quality", q.color() + q.name()).add("sockets", state.sockets()).add("free", state.freeSockets())
                    .add("reforge_cost", s.reforgeCost()).add("socket_cost", s.socketCost()).add("extract_cost", s.extractCost())
                    .add("repair_cost", svc.repairCost(held)).add("extract_keep", String.format(Locale.ROOT, "%.0f", s.extractKeep() * 100));
            actions.put("upgrade", c -> act(c, svc.upgrade(c.player(), rev, false)));
            actions.put("upgrade-protected", c -> act(c, svc.upgrade(c.player(), rev, true)));
            actions.put("reforge", c -> act(c, svc.reforge(c.player(), rev)));
            actions.put("socket", c -> act(c, svc.socket(c.player(), rev)));
            actions.put("extract", c -> act(c, svc.extract(c.player(), rev)));
            actions.put("repair", c -> act(c, svc.repair(c.player(), rev)));
            actions.put("salvage", c -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.salvage", "Salvage this item?", c.player()))
                    .infoItem(c.player().getInventory().getItemInMainHand().clone()).parent(this)
                    .onConfirm(p -> ForgeCommands.report(plugin, p, svc.salvage(p, rev))).open(c.player()));
        } else {
            ph.add("level", 0).add("max_level", s.maxLevel()).add("chance", "-").add("pity", "0").add("money", "-").add("materials", "-")
                    .add("material", pretty(s.upgradeMaterial())).add("failure", "-").add("quality", "-").add("sockets", 0).add("free", 0)
                    .add("reforge_cost", "-").add("socket_cost", "-").add("extract_cost", "-").add("repair_cost", "-").add("extract_keep", "-");
        }
        template.apply(this, ph, actions);
        ItemStack shown = forgeable ? held.clone() : template.item("no-item", ph);
        for (int slot : template.slots('I')) {
            set(slot, shown, null);
        }
    }

    private void act(MenuClick click, ForgeService.Attempt attempt) {
        ForgeCommands.report(plugin, click.player(), attempt);
        refresh();
    }

    private static String pretty(Material m) {
        return m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
