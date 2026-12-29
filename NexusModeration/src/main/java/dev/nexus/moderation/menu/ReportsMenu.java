package dev.nexus.moderation.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.moderation.NexusModeration;
import dev.nexus.moderation.Report;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Open reports, oldest first. Left click resolves one, right click opens the history of the reported player. */
public final class ReportsMenu extends PaginatedMenu {

    private final NexusModeration plugin;
    private final MenuTemplate template;
    private volatile List<Report> loaded = List.of();
    private volatile boolean isLoaded;

    public ReportsMenu(NexusModeration plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("reports")));
    }

    private ReportsMenu(NexusModeration plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.service().store().openReports(200).thenAccept(list -> {
            loaded = list;
            isLoaded = true;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                    refresh();
                }
            });
        });
    }

    public boolean loaded() {
        return isLoaded;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT);
        for (Report r : loaded) {
            Placeholders ph = Placeholders.create().add("id", r.id()).add("target", r.targetName()).add("reporter", r.reporterName())
                    .add("reason", r.reason()).add("date", fmt.format(new Date(r.createdAt())));
            out.add(MenuItem.of(template.item("report-item", ph), MenuItem.clicks(click -> {
                if (click.isRight()) {
                    new HistoryMenu(plugin, r.target(), r.targetName()).open(click.player());
                    return;
                }
                plugin.service().store().resolveReport(r.id(), click.player().getName(), System.currentTimeMillis()).thenRun(() ->
                        plugin.getServer().getScheduler().runTask(plugin, () -> {
                            if (click.player().isOnline()) {
                                new ReportsMenu(plugin).open(click.player());
                            }
                        }));
            }, ClickType.RIGHT)));
        }
        if (out.isEmpty() && isLoaded) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
