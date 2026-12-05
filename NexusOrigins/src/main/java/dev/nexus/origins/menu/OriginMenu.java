package dev.nexus.origins.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.ProgressBar;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.origins.NexusOrigins;
import dev.nexus.origins.OriginActions;
import dev.nexus.origins.Origin;
import dev.nexus.origins.OriginService;
import dev.nexus.origins.PlayerOrigin;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One origin: description, strengths, weaknesses, the player's level in it, its abilities (click to use when it is
 * your origin) and upcoming level rewards, with a Choose button (confirmed, shows the cost).
 */
public final class OriginMenu extends PaginatedMenu {

    private final NexusOrigins plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final String originId;

    public OriginMenu(NexusOrigins plugin, Player viewer, Origin origin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("origin")), viewer, origin);
    }

    private OriginMenu(NexusOrigins plugin, MenuTemplate template, Player viewer, Origin origin) {
        super(plugin, template.title(Placeholders.create().parsed("origin", origin.name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.originId = origin.id();
        template.configure(this);
    }

    private Origin origin() {
        return plugin.catalog().get(originId);
    }

    private boolean isCurrent() {
        Origin c = plugin.origins().origin(viewer.getUniqueId());
        return c != null && c.id().equals(originId);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        Origin o = origin();
        if (o == null) {
            return List.of();
        }
        List<MenuItem> out = new ArrayList<>();
        PlayerOrigin d = plugin.origins().data(viewer.getUniqueId());
        PlayerOrigin.Progress p = d == null ? null : d.progress.get(o.id());
        int level = p == null ? 1 : p.level;
        var msgs = plugin.messages().file();
        for (Origin.Ability a : o.abilities()) {
            boolean unlocked = level >= a.unlockLevel();
            long cd = isCurrent() ? plugin.origins().abilityCooldown(viewer, a) : 0;
            String state = !unlocked ? msgs.getString("ability-state.locked", "").replace("<level>", String.valueOf(a.unlockLevel()))
                    : !isCurrent() ? msgs.getString("ability-state.preview", "")
                    : cd > 0 ? msgs.getString("ability-state.cooldown", "").replace("<time>", plugin.nexus().time().formatMillis(cd))
                    : msgs.getString("ability-state.ready", "");
            Placeholders ph = Placeholders.create().parsed("ability", a.name()).add("cooldown", a.cooldownSeconds())
                    .add("unlock_level", a.unlockLevel()).parsed("state", state)
                    .parsed("bar", isCurrent() && unlocked ? plugin.origins().cooldownBar(viewer, a) : "")
                    .add("type", msgs.getString("ability-types." + a.type().name(), a.type().name()));
            var item = template.item(unlocked ? "ability-item" : "ability-locked-item", ph);
            var meta = item.getItemMeta();
            List<Component> lore = new ArrayList<>();
            a.description().forEach(l -> lore.add(plugin.messages().format(l, ph, viewer)));
            if (meta.lore() != null) {
                lore.addAll(meta.lore());
            }
            meta.lore(lore);
            item.setItemMeta(meta);
            out.add(MenuItem.of(item, c -> {
                if (isCurrent() && unlocked) {
                    viewer.closeInventory();
                    plugin.origins().useAbility(viewer, a.id());
                }
            }));
        }
        List<String> rewardLines = new ArrayList<>();
        for (int lv = level + 1; lv <= o.maxLevel() && lv <= level + 50 && rewardLines.size() < 12; lv++) {
            for (String line : o.rewards().display(lv)) {
                rewardLines.add(msgs.getString("menu.reward-line", "<line>").replace("<line>", "<gray>Lv " + lv + ": </gray>" + line));
            }
        }
        if (!rewardLines.isEmpty()) {
            var item = template.item("level-rewards-item", null);
            var meta = item.getItemMeta();
            List<Component> lore = new ArrayList<>();
            rewardLines.forEach(l -> lore.add(plugin.messages().format(l, null, viewer)));
            meta.lore(lore);
            item.setItemMeta(meta);
            out.add(MenuItem.display(item));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Origin o = origin();
        if (o == null) {
            return;
        }
        Placeholders ph = SelectMenu.originPlaceholders(plugin, viewer, o);
        PlayerOrigin d = plugin.origins().data(viewer.getUniqueId());
        PlayerOrigin.Progress p = d == null ? null : d.progress.get(o.id());
        int pct = Integer.parseInt(plugin.origins().percent(o, p));
        int level = p == null ? 1 : p.level;
        ph.add("xp", OriginService.format(p == null ? 0 : p.xp)).add("needed", level >= o.maxLevel() ? "-" : String.valueOf(o.xpFor(level)))
                .add("percent", pct).parsed("bar", ProgressBar.render(plugin.settingsFile(), pct));
        template.apply(this, ph, Map.of());
        for (int slot : template.slots('I')) {
            set(slot, MenuItem.display(SelectMenu.describe(plugin, viewer, ItemBuilder.retype(template.item("info-item", ph), o.icon()),
                    o, ph, template.section().getStringList("info-item.lore"))));
        }
        for (int slot : template.slots('H')) {
            boolean current = isCurrent();
            set(slot, MenuItem.of(template.item(current ? "current-item" : "choose-item", ph), c -> {
                if (!current) {
                    confirmChoose(o);
                }
            }));
        }
    }

    private void confirmChoose(Origin o) {
        Placeholders ph = SelectMenu.originPlaceholders(plugin, viewer, o);
        ConfirmMenu.builder(plugin).question(plugin.messages().file().getString("choose.question", "Become <origin>?"))
                .placeholders(ph)
                .infoItem(ItemBuilder.of(o.icon() == Material.AIR ? Material.PLAYER_HEAD : o.icon()).name(o.name()).build())
                .onConfirm(pl -> {
                    if (OriginActions.choose(plugin, pl, o)) {
                        pl.closeInventory();
                    } else {
                        open(pl);
                    }
                })
                .onCancel(this::open)
                .open(viewer);
    }
}
