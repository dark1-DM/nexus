package dev.nexus.bosses.menu;

import dev.nexus.bosses.BossDefinition;
import dev.nexus.bosses.BossFight;
import dev.nexus.bosses.BossStore;
import dev.nexus.bosses.NexusBosses;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every boss with its state: alive (health, phase), waiting (time until it returns) or dungeon-only. Clicking one opens its ranking. */
public final class BossListMenu extends PaginatedMenu {

    private final NexusBosses plugin;
    private final MenuTemplate template;

    public BossListMenu(NexusBosses plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("list")));
    }

    private BossListMenu(NexusBosses plugin, MenuTemplate template) {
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
        for (BossDefinition d : plugin.service().definitions().values()) {
            Placeholders ph = Placeholders.create().parsed("display", d.display()).parsed("status", status(d)).add("kills", kills(d))
                    .add("last", lastKill(d));
            var stack = ItemBuilder.retype(template.item("boss-item", ph), d.icon());
            out.add(MenuItem.of(stack, c -> {
                Player p = c.player();
                BossRankMenu.open(plugin, p, d, this);
            }));
        }
        return out;
    }

    private String status(BossDefinition d) {
        var f = plugin.service().fight(d.id());
        if (f.isPresent()) {
            return "<#7CE08A>Alive <gray>- " + f.get().phaseName();
        }
        var st = plugin.service().state(d.id());
        if (st.isPresent() && BossStore.State.WAITING.equals(st.get().status())) {
            if (st.get().nextSpawn() == Long.MAX_VALUE) {
                return "<gray>Does not return";
            }
            long left = Math.max(0, st.get().nextSpawn() - System.currentTimeMillis());
            return "<#FFB84D>Returns in <white>" + plugin.nexus().time().formatMillis(left);
        }
        return d.spawn().world().isBlank() ? "<gray>Appears in dungeons" : "<gray>No spawn point set";
    }

    private String kills(BossDefinition d) {
        try {
            return String.valueOf(plugin.service().store().killCount(d.id()));
        } catch (java.sql.SQLException e) {
            return "?";
        }
    }

    private String lastKill(BossDefinition d) {
        var k = plugin.service().lastKill(d.id());
        return k.isEmpty() ? "never" : plugin.nexus().time().formatDateTime(k.get().killedAt()) + (k.get().topName().isBlank() ? "" : " (" + k.get().topName() + ")");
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
