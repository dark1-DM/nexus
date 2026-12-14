package dev.nexus.relationships.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.relationships.Link;
import dev.nexus.relationships.NexusRelationships;
import dev.nexus.relationships.RelService;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Your partner: teleport, home, a kiss, the teleport switch and the way out. */
public final class PartnerMenu extends Menu {

    private final NexusRelationships plugin;
    private final MenuTemplate template;

    public PartnerMenu(NexusRelationships plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("partner")));
    }

    private PartnerMenu(NexusRelationships plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void render() {
        Player p = viewer();
        RelService service = plugin.service();
        Link link = service.linkOf(p.getUniqueId()).orElse(null);
        if (link == null) {
            template.apply(this, Placeholders.of("player", "-", "since", "-", "home", "-"), Map.of("proposals", c -> new ProposalsMenu(plugin).open(c.player())));
            return;
        }
        Placeholders ph = Placeholders.of("player", link.otherName(p.getUniqueId()), "since", new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new java.util.Date(link.since())),
                "home", link.homeName() == null ? "-" : link.homeName());
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("tp", c -> run(c.player(), service.teleportToPartner(c.player()), true));
        actions.put("home", c -> run(c.player(), service.goHome(c.player()), true));
        actions.put("kiss", c -> {
            RelService.Result r = service.kiss(c.player());
            plugin.messages().send(c.player(), "result." + name(r));
            refresh();
        });
        actions.put("toggle", c -> service.toggleTeleport(c.player()).thenAccept(on -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            plugin.messages().send(c.player(), on ? "info.tp-on" : "info.tp-off");
            refresh();
        })));
        actions.put("proposals", c -> new ProposalsMenu(plugin).open(c.player()));
        actions.put("divorce", c -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.divorce", "End the relationship?", c.player()))
                .placeholders(ph).parent(this).onConfirm(who -> service.divorce(who).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                    plugin.messages().send(who, r == RelService.Result.OK ? "info.you-ended" : "result." + name(r));
                    who.closeInventory();
                }))).open(c.player()));
        template.apply(this, ph, actions);
    }

    private void run(Player p, java.util.concurrent.CompletableFuture<RelService.Result> f, boolean close) {
        f.thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (r != RelService.Result.OK) {
                plugin.messages().send(p, "result." + name(r));
            }
        }));
        if (close) {
            p.closeInventory();
        }
    }

    public static String name(RelService.Result r) {
        return r.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
