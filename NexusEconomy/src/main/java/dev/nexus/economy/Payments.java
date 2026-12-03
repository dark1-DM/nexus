package dev.nexus.economy;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Player-to-player payments, shared by /pay and the menu: limits, cooldown, confirmation for large amounts, tax,
 * and the messages to both players. Every check runs again at the moment the money moves, so a confirmation screen
 * left open can't be used to pay twice or pay money the player no longer has.
 */
public final class Payments {

    public static final String BYPASS_COOLDOWN = "nexuseconomy.bypass.pay-cooldown";
    public static final String BYPASS_TAX = "nexuseconomy.bypass.pay-tax";

    private final NexusEconomy plugin;
    private final Map<UUID, Long> lastPayment = new ConcurrentHashMap<>();

    public Payments(NexusEconomy plugin) {
        this.plugin = plugin;
    }

    /** Validates and pays, asking for confirmation first when the amount is large. {@code parent} may be null. */
    public void request(Player from, UUID to, String toName, long amount, Menu parent) {
        if (!check(from, to, toName, amount)) {
            return;
        }
        EconomySettings s = plugin.settings();
        if (s.payConfirmAbove() > 0 && amount >= s.payConfirmAbove()) {
            ConfirmMenu.builder(plugin)
                    .question(plugin.messages().file().getString("pay.confirm-question", "Pay <amount> to <player>?"))
                    .placeholders(Placeholders.of("amount", plugin.bank().format(amount), "player", toName))
                    .parent(parent)
                    .onConfirm(p -> execute(p, to, toName, amount))
                    .onCancel(p -> {
                        plugin.messages().send(p, "pay.cancelled");
                        if (parent != null) {
                            parent.open(p);
                        } else {
                            p.closeInventory();
                        }
                    })
                    .open(from);
            return;
        }
        execute(from, to, toName, amount);
    }

    private boolean check(Player from, UUID to, String toName, long amount) {
        EconomySettings s = plugin.settings();
        Placeholders ph = Placeholders.of("player", toName);
        if (from.getUniqueId().equals(to)) {
            plugin.messages().send(from, "pay.self");
            return false;
        }
        if (amount < s.payMin()) {
            plugin.messages().send(from, "pay.too-small", ph.add("amount", plugin.bank().format(s.payMin())));
            return false;
        }
        if (s.payMax() > 0 && amount > s.payMax()) {
            plugin.messages().send(from, "pay.too-large", ph.add("amount", plugin.bank().format(s.payMax())));
            return false;
        }
        if (!s.payOffline() && plugin.getServer().getPlayer(to) == null) {
            plugin.messages().send(from, "pay.offline-disabled", ph);
            return false;
        }
        long wait = cooldownLeft(from);
        if (wait > 0) {
            plugin.messages().send(from, "pay.cooldown", ph.add("time", plugin.nexus().time().formatMillis(wait)));
            return false;
        }
        long balance = plugin.bank().balance(from.getUniqueId());
        if (balance < amount) {
            plugin.messages().send(from, "pay.not-enough", ph.add("balance", plugin.bank().format(balance)));
            return false;
        }
        return true;
    }

    private long cooldownLeft(Player p) {
        long cd = plugin.settings().payCooldownMillis();
        if (cd <= 0 || p.hasPermission(BYPASS_COOLDOWN)) {
            return 0;
        }
        Long last = lastPayment.get(p.getUniqueId());
        return last == null ? 0 : Math.max(0, last + cd - System.currentTimeMillis());
    }

    private void execute(Player from, UUID to, String toName, long amount) {
        if (!from.isOnline() || !check(from, to, toName, amount)) {
            return;
        }
        long tax = from.hasPermission(BYPASS_TAX) ? 0 : plugin.settings().taxFor(amount);
        LedgerResult r = plugin.bank().pay(from.getUniqueId(), from.getName(), to, toName, amount, tax);
        Placeholders ph = Placeholders.of("player", toName, "amount", plugin.bank().format(amount))
                .add("received", plugin.bank().format(amount - tax)).add("tax", plugin.bank().format(tax));
        if (!r.success()) {
            String key = switch (r.reason()) {
                case INSUFFICIENT_FUNDS -> "pay.not-enough";
                case MAX_BALANCE -> "pay.receiver-full";
                default -> "pay.failed";
            };
            plugin.messages().send(from, key, ph.add("balance", plugin.bank().format(r.balance()))
                    .add("reason", plugin.reason(r.reason())));
            plugin.nexus().sounds().play(from, "error");
            return;
        }
        lastPayment.put(from.getUniqueId(), System.currentTimeMillis());
        plugin.messages().send(from, tax > 0 ? "pay.sent-taxed" : "pay.sent", ph);
        plugin.nexus().sounds().play(from, "purchase");
        Player receiver = plugin.getServer().getPlayer(to);
        if (receiver != null) {
            plugin.messages().send(receiver, "pay.received", Placeholders.of("player", from.getName(),
                    "received", plugin.bank().format(amount - tax)));
        }
    }

    public void forget(UUID uuid) {
        lastPayment.remove(uuid);
    }
}
