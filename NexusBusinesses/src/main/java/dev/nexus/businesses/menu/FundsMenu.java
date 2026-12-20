package dev.nexus.businesses.menu;

import dev.nexus.bank.BankService;
import dev.nexus.businesses.Amounts;
import dev.nexus.businesses.Business;
import dev.nexus.businesses.BusinessService;
import dev.nexus.businesses.NexusBusinesses;
import dev.nexus.businesses.Result;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** The business account: balance, quick transfers from your Bank balance in, and (owner) out again. */
public final class FundsMenu extends Menu {

    private final NexusBusinesses plugin;
    private final MenuTemplate template;
    private volatile long balance;
    private volatile long own;

    public FundsMenu(NexusBusinesses plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("funds")));
    }

    private FundsMenu(NexusBusinesses plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.titleWith(p -> {
            Business b = plugin.service().of(p.getUniqueId());
            return Placeholders.of("business", b == null ? "-" : b.name());
        });
        template.configure(this);
    }

    private List<Long> amounts() {
        List<Long> out = new ArrayList<>();
        for (double d : plugin.settingsFile().raw().getDoubleList("menu-amounts")) {
            out.add(Math.round(d * 100));
        }
        while (out.size() < 3) {
            out.add(out.isEmpty() ? 10_000L : out.get(out.size() - 1) * 5);
        }
        return out;
    }

    @Override
    protected void onOpen(Player player) {
        Business b = plugin.service().of(player.getUniqueId());
        if (b == null) {
            return;
        }
        plugin.service().balance(b).thenCombine(plugin.service().bank().balance(player.getUniqueId()), (a, mine) -> {
            balance = a;
            own = mine;
            return 0;
        }).thenAccept(x -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (player.isOnline() && player.getOpenInventory().getTopInventory() != null && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                refresh();
            }
        }));
    }

    private void after(Player p, CompletableFuture<Result> f) {
        f.thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            plugin.messages().send(p, r.key());
            onOpen(p);
        }));
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        BusinessService svc = plugin.service();
        Business b = viewer == null ? null : svc.of(viewer.getUniqueId());
        if (b == null) {
            template.apply(this, Placeholders.of("balance", "0"), Map.of());
            return;
        }
        boolean owner = b.owner().equals(viewer.getUniqueId());
        List<Long> a = amounts();
        Placeholders ph = Placeholders.create().add("balance", Amounts.format(balance)).add("own", Amounts.format(own)).add("business", b.name())
                .add("a1", Amounts.format(a.get(0))).add("a2", Amounts.format(a.get(1))).add("a3", Amounts.format(a.get(2)));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        for (int i = 0; i < 3; i++) {
            long cents = a.get(i);
            actions.put("in" + (i + 1), c -> after(c.player(), svc.fund(c.player(), cents)));
            if (owner) {
                actions.put("out" + (i + 1), c -> after(c.player(), svc.withdraw(c.player(), cents)));
            }
        }
        actions.put("in-custom", c -> ChatPrompt.ask(plugin, plugin.messages(), c.player(), "prompt.amount", this, text -> {
            var cents = Amounts.parse(text);
            if (cents.isEmpty()) {
                plugin.messages().send(c.player(), "error.bad-amount");
            } else {
                svc.fund(c.player(), cents.getAsLong()).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> plugin.messages().send(c.player(), r.key())));
            }
            return true;
        }));
        template.apply(this, ph, actions);
    }
}
