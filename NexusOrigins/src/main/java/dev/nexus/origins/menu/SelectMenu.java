package dev.nexus.origins.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.origins.NexusOrigins;
import dev.nexus.origins.Origin;
import dev.nexus.origins.OriginService;
import dev.nexus.origins.PlayerOrigin;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Origin selection: every origin with its description, strengths and weaknesses. Clicking one opens its details with
 * a Choose button. Players without an origin see this menu on join; with {@code selection.force} it opens again when
 * they close it without choosing.
 */
public final class SelectMenu extends PaginatedMenu {

    private final NexusOrigins plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public SelectMenu(NexusOrigins plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("select")), viewer);
    }

    private SelectMenu(NexusOrigins plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(Placeholders.of("player", viewer.getName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Origin current = plugin.origins().origin(viewer.getUniqueId());
        for (Origin o : plugin.catalog().all()) {
            Placeholders ph = originPlaceholders(plugin, viewer, o);
            ItemBuilder b = template.itemBuilder("origin-item", ph);
            if (current != null && current.id().equals(o.id())) {
                b.glow(true);
            }
            ItemStack item = describe(plugin, viewer, ItemBuilder.retype(b.build(), o.icon()), o, ph,
                    template.section().getStringList("origin-item.lore"));
            out.add(MenuItem.of(item, c -> new OriginMenu(plugin, viewer, o).parent(this).open(viewer)));
        }
        return out;
    }

    /** Placeholders for one origin seen by a player. */
    static Placeholders originPlaceholders(NexusOrigins plugin, Player viewer, Origin o) {
        OriginService s = plugin.origins();
        PlayerOrigin d = s.data(viewer.getUniqueId());
        PlayerOrigin.Progress p = d == null ? null : d.progress.get(o.id());
        int level = p == null ? 1 : p.level;
        var msgs = plugin.messages().file();
        String status;
        if (d != null && o.id().equals(d.origin)) {
            status = msgs.getString("status.current", "");
        } else if (!s.canUse(viewer, o)) {
            status = msgs.getString("status.locked", "");
        } else {
            status = msgs.getString("status.can-pick", "");
        }
        double cost = d == null ? 0 : s.cost(d);
        return s.placeholders(o, level).parsed("status", status).add("members", s.onlineMembers(o.id()))
                .add("abilities", o.abilities().size())
                .add("cost", cost <= 0 ? msgs.getString("menu.free", "free") : plugin.nexus().economy().format(cost));
    }

    /**
     * Builds the lore: the template lore, with the lines {@code <description>}, {@code <strengths>} and
     * {@code <weaknesses>} replaced by the origin's lines (and dropped when it has none).
     */
    static ItemStack describe(NexusOrigins plugin, Player viewer, ItemStack item, Origin o, Placeholders ph, List<String> loreTemplate) {
        var meta = item.getItemMeta();
        List<Component> lore = new ArrayList<>();
        var msgs = plugin.messages().file();
        for (String line : loreTemplate) {
            List<String> block = switch (line.trim()) {
                case "<description>" -> o.description();
                case "<strengths>" -> prefixed(o.strengths(), msgs.getString("menu.strength-line", "<line>"),
                        msgs.getStringList("menu.strengths-header"));
                case "<weaknesses>" -> prefixed(o.weaknesses(), msgs.getString("menu.weakness-line", "<line>"),
                        msgs.getStringList("menu.weaknesses-header"));
                default -> null;
            };
            if (block == null) {
                lore.add(plugin.messages().format(line, ph, viewer));
            } else {
                block.forEach(l -> lore.add(plugin.messages().format(l, ph, viewer)));
            }
        }
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private static List<String> prefixed(List<String> lines, String format, List<String> header) {
        if (lines.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(header);
        lines.forEach(l -> out.add(format.replace("<line>", l)));
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Origin current = plugin.origins().origin(viewer.getUniqueId());
        Placeholders ph = Placeholders.create().add("player", viewer.getName()).add("count", plugin.catalog().size())
                .parsed("current", current == null ? plugin.messages().file().getString("placeholder.none", "none") : current.name());
        template.apply(this, ph, Map.of(
                "stats", c -> new StatsMenu(plugin, viewer, viewer.getUniqueId(), viewer.getName()).parent(this).open(viewer)));
    }

    @Override
    protected void onClose(Player player) {
        super.onClose(player);
        if (!plugin.settingsFile().getBoolean("selection.force", true) || plugin.origins().origin(player.getUniqueId()) != null) {
            return;
        }
        long delay = Math.max(1, plugin.settingsFile().getLong("selection.reopen-delay-ticks", 20));
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline() || plugin.origins().origin(player.getUniqueId()) != null || !plugin.isEnabled()) {
                return;
            }
            var openTop = player.getOpenInventory().getTopInventory();
            if (openTop != null && openTop.getHolder(false) instanceof Menu m && m.owner() == plugin) {
                return; // moved on to another origin menu
            }
            plugin.openSelection(player);
        }, delay);
    }
}
