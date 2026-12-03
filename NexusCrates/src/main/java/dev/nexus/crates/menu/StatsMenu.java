package dev.nexus.crates.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.crates.Crate;
import dev.nexus.crates.CrateReward;
import dev.nexus.crates.NexusCrates;
import dev.nexus.crates.OpeningLog;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Crate statistics from the openings log (a loading icon shows while it is read). Without a crate: every crate with
 * its number of openings (click one). With a crate: each prize with how often it was won next to its configured
 * chance, and the total openings, players and top openers.
 */
public final class StatsMenu extends PaginatedMenu {

    public static final String PERMISSION = "nexuscrates.admin.stats";

    private final NexusCrates plugin;
    private final MenuTemplate template;
    private final String crateId;
    private Map<String, Integer> totals;
    private OpeningLog.Stats stats;
    private List<OpeningLog.Opener> top;
    private boolean loaded;

    public StatsMenu(NexusCrates plugin, Player viewer, String crateId) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("stats")), crateId);
    }

    private StatsMenu(NexusCrates plugin, MenuTemplate template, String crateId) {
        super(plugin, template.title(crateId == null ? Placeholders.create().add("crate", "")
                : plugin.catalog().get(crateId) != null ? plugin.crates().placeholders(plugin.catalog().get(crateId))
                : Placeholders.create().add("crate", crateId)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.crateId = crateId;
        template.configure(this);
        permission(PERMISSION);
        load();
    }

    public boolean loaded() {
        return loaded;
    }

    private void load() {
        OpeningLog log = plugin.crates().log();
        var future = crateId == null
                ? log.totals().thenAccept(t -> totals = t)
                : log.stats(crateId).thenCombine(log.topOpeners(crateId, Math.max(1, template.section().getInt("top-openers", 5))),
                (s, t) -> {
                    stats = s;
                    top = t;
                    return null;
                });
        future.whenComplete((v, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().warning("Could not read crate statistics: " + error.getMessage());
            }
            loaded = true;
            refresh();
        }));
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        if (!loaded) {
            return out;
        }
        if (crateId == null) {
            for (Crate crate : plugin.catalog().all()) {
                int opens = totals == null ? 0 : totals.getOrDefault(crate.id(), 0);
                Placeholders ph = plugin.crates().placeholders(crate).add("opens", opens);
                out.add(MenuItem.of(ItemBuilder.from(crate.icon()).name(crate.displayName())
                        .addLore(template.section().getStringList("crate-lore"), ph).build(),
                        click -> new StatsMenu(plugin, click.player(), crate.id()).parent(this).open(click.player())));
            }
            return out;
        }
        Crate crate = plugin.catalog().get(crateId);
        if (crate == null || stats == null) {
            return out;
        }
        for (CrateReward r : crate.rewards()) {
            int wins = stats.wins().getOrDefault(r.id(), 0);
            Placeholders ph = plugin.crates().placeholders(crate).parsed("reward", r.name())
                    .add("wins", wins)
                    .add("actual", plugin.crates().formatChance(stats.opens() == 0 ? 0 : wins * 100.0 / stats.opens()))
                    .add("chance", plugin.crates().formatChance(crate.chance(r)));
            out.add(MenuItem.display(ItemBuilder.from(r.iconCopy()).name(r.name())
                    .addLore(template.section().getStringList("prize-lore"), ph).build()));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item(loaded ? "empty-item" : "loading-item", null));
    }

    @Override
    protected void renderFrame() {
        Placeholders ph = Placeholders.create();
        Crate crate = crateId == null ? null : plugin.catalog().get(crateId);
        if (crate != null) {
            ph = plugin.crates().placeholders(crate);
        } else {
            ph.add("crate", crateId == null ? "" : crateId).add("crate_id", crateId == null ? "" : crateId);
        }
        int total = 0;
        if (totals != null) {
            for (int n : totals.values()) {
                total += n;
            }
        }
        ph.add("opens", stats != null ? stats.opens() : total)
                .add("players", stats == null ? 0 : stats.players())
                .add("since", stats == null || stats.first() <= 0 ? "-" : plugin.nexus().time().formatDate(stats.first()));
        template.apply(this, ph, Map.of());
        if (crateId != null) {
            String line = template.section().getString("top-line", "<gray><rank>. <white><player></white> <dark_gray>- <gray><opens>");
            List<String> lines = new ArrayList<>(template.section().getStringList("info-lore"));
            if (top != null) {
                for (int i = 0; i < top.size(); i++) {
                    lines.add(line.replace("<rank>", String.valueOf(i + 1)).replace("<player>", top.get(i).name())
                            .replace("<opens>", String.valueOf(top.get(i).opens())));
                }
            }
            for (int slot : template.slots('i')) {
                set(slot, ItemBuilder.from(template.item("info-item", ph)).addLore(lines, ph).build());
            }
        }
    }
}
