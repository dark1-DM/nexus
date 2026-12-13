package dev.nexus.towns.menu;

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
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Treasury balance, tax and the deposit buttons (the mayor also gets withdraw and tax). */
public final class TreasuryMenu extends Menu {

    private final NexusTowns plugin;
    private final MenuTemplate template;

    public TreasuryMenu(NexusTowns plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("treasury")));
    }

    private TreasuryMenu(NexusTowns plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    private List<Long> amounts() {
        List<Long> out = new java.util.ArrayList<>();
        for (double d : plugin.settingsFile().raw().getDoubleList("menu-amounts")) {
            out.add(Math.round(d * 100));
        }
        while (out.size() < 3) {
            out.add(out.isEmpty() ? 10_000L : out.get(out.size() - 1) * 5);
        }
        return out;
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
        Town t = viewer == null ? null : svc.town(viewer.getUniqueId());
        if (t == null) {
            template.apply(this, Placeholders.of("treasury", "0"), Map.of());
            return;
        }
        boolean mayor = t.mayor().equals(viewer.getUniqueId());
        List<Long> a = amounts();
        Placeholders ph = Placeholders.create().add("treasury", Amounts.format(t.treasuryCents())).add("tax", Amounts.format(t.taxCents()))
                .add("a1", Amounts.format(a.get(0))).add("a2", Amounts.format(a.get(1))).add("a3", Amounts.format(a.get(2)))
                .add("max", Amounts.format(svc.settings().maxTaxCents()));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        for (int i = 0; i < 3; i++) {
            long cents = a.get(i);
            actions.put("dep" + (i + 1), c -> after(c.player(), svc.deposit(c.player(), cents)));
            if (mayor) {
                actions.put("wd" + (i + 1), c -> after(c.player(), svc.withdraw(c.player(), cents)));
            }
        }
        actions.put("dep-custom", c -> ChatPrompt.ask(plugin, plugin.messages(), c.player(), "prompt.amount", this, text -> {
            var cents = Amounts.parse(text);
            if (cents.isEmpty()) {
                plugin.messages().send(c.player(), "error.bad-amount");
                return true;
            }
            svc.deposit(c.player(), cents.getAsLong()).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> plugin.messages().send(c.player(), r.key())));
            return true;
        }));
        if (mayor) {
            actions.put("tax", c -> ChatPrompt.ask(plugin, plugin.messages(), c.player(), "prompt.amount", this, text -> {
                var cents = text.trim().equals("0") ? java.util.OptionalLong.of(0) : Amounts.parse(text);
                TownCommands.report(plugin, c.player(), cents.isEmpty() ? Result.BAD_AMOUNT : svc.setTax(c.player(), cents.getAsLong()));
                return true;
            }));
        }
        template.apply(this, ph, actions);
    }
}
