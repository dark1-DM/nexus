package dev.nexus.towns.menu;

import dev.nexus.claims.ChunkPos;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.towns.Amounts;
import dev.nexus.towns.NexusTowns;
import dev.nexus.towns.Result;
import dev.nexus.towns.Town;
import dev.nexus.towns.TownService;
import dev.nexus.towns.command.TownCommands;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** The plot you stand in: buy it when it is for sale, give it back, or (staff) put it on sale or take it back. */
public final class PlotMenu extends Menu {

    private final NexusTowns plugin;
    private final MenuTemplate template;

    public PlotMenu(NexusTowns plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("plot")));
    }

    private PlotMenu(NexusTowns plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.titleWith(p -> {
            Town t = plugin.service().townAt(p.getLocation());
            ChunkPos pos = ChunkPos.of(p.getLocation());
            return Placeholders.of("chunk", t == null ? "no town land here" : t.name() + " " + pos.x() + "," + pos.z());
        });
        template.configure(this);
    }

    private void after(Player p, java.util.concurrent.CompletableFuture<Result> f) {
        f.thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            plugin.messages().send(p, r.key());
            if (p.isOnline() && p.getOpenInventory().getTopInventory().getHolder(false) == this) {
                refresh();
            }
        }));
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        TownService svc = plugin.service();
        Town t = viewer == null ? null : svc.townAt(viewer.getLocation());
        Town mine = viewer == null ? null : svc.town(viewer.getUniqueId());
        if (t == null) {
            template.apply(this, Placeholders.of("chunk", "no town land here", "owner", "-", "price", "-"), Map.of());
            return;
        }
        ChunkPos pos = ChunkPos.of(viewer.getLocation());
        Town.Plot plot = t.plots().get(TownService.key(pos));
        String ownerName = plot == null || plot.owner() == null ? "nobody" : t.resident(plot.owner()) != null ? t.resident(plot.owner()).name()
                : plugin.getServer().getOfflinePlayer(plot.owner()).getName();
        Placeholders ph = Placeholders.create().add("chunk", t.name() + " " + pos.x() + "," + pos.z()).add("owner", String.valueOf(ownerName))
                .add("price", plot != null && plot.priceCents() > 0 ? Amounts.format(plot.priceCents()) : "not for sale");
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        boolean resident = mine == t;
        boolean staff = resident && t.roleOf(viewer.getUniqueId()).atLeast(Town.Role.ASSISTANT);
        boolean forSale = plot != null && plot.owner() == null && plot.priceCents() > 0;
        if (resident && forSale) {
            actions.put("buy", c -> after(c.player(), svc.buyPlot(c.player())));
        }
        if (plot != null && viewer.getUniqueId().equals(plot.owner())) {
            actions.put("sell", c -> {
                TownCommands.report(plugin, c.player(), svc.sellPlot(c.player()));
                refresh();
            });
        }
        if (staff && (plot == null || plot.owner() == null)) {
            actions.put("price", c -> ChatPrompt.ask(plugin, plugin.messages(), c.player(), "prompt.price", this, text -> {
                var cents = text.trim().equals("0") ? java.util.OptionalLong.of(0) : Amounts.parse(text);
                TownCommands.report(plugin, c.player(), cents.isEmpty() ? Result.BAD_AMOUNT : svc.setPlotPrice(c.player(), cents.getAsLong()));
                return true;
            }));
        }
        if (staff && plot != null) {
            actions.put("clear", c -> {
                TownCommands.report(plugin, c.player(), svc.assignPlot(c.player(), null));
                refresh();
            });
        }
        template.apply(this, ph, actions);
    }
}
