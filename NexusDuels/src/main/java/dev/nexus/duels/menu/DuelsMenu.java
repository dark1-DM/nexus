package dev.nexus.duels.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.duels.DuelService;
import dev.nexus.duels.DuelStore;
import dev.nexus.duels.NexusDuels;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Your rating, the ladder, the arenas and an open challenge. */
public final class DuelsMenu extends Menu {

    private final NexusDuels plugin;
    private final MenuTemplate template;
    private final DuelStore.Rating mine;

    public DuelsMenu(NexusDuels plugin, DuelStore.Rating mine) {
        this(plugin, mine, MenuTemplate.from(plugin.menus().getSection("main")));
    }

    private DuelsMenu(NexusDuels plugin, DuelStore.Rating mine, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.mine = mine;
        template.configure(this);
    }

    @Override
    protected void render() {
        Player p = viewer();
        DuelService s = plugin.service();
        int free = (int) s.arenas().stream().filter(a -> a.complete() && !s.arenaBusy(a.id())).count();
        DuelService.Challenge open = s.challengeFor(p.getUniqueId());
        Placeholders ph = Placeholders.of("rating", mine.rating(), "wins", mine.wins(), "losses", mine.losses()).add("streak", mine.streak()).add("best", mine.bestStreak())
                .add("free", free).add("arenas", s.arenas().size()).add("running", s.running().size())
                .add("from", open == null ? "-" : open.fromName()).add("wager", open == null ? "-" : plugin.nexus().economy().format(open.wagerCents() / 100.0)).add("bestof", open == null ? "-" : String.valueOf(open.bestOf()));
        Map<String, Consumer<MenuClick>> a = new HashMap<>();
        a.put("ladder", c -> s.store().top(100, s.settings().placementGames()).thenAccept(list -> plugin.getServer().getScheduler().runTask(plugin, () -> new LadderMenu(plugin, list, this).open(p))));
        a.put("accept", c -> {
            p.closeInventory();
            plugin.accept(p);
        });
        a.put("deny", c -> {
            plugin.messages().send(p, s.deny(p) ? "challenge.denied" : "challenge.none");
            refresh();
        });
        template.apply(this, ph, a);
    }
}
