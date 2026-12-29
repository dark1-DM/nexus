package dev.nexus.trade;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.ledger.MoneyJournal;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.InventoryUtil;
import dev.nexus.trade.TradeEscrowStore.Delivery;
import dev.nexus.trade.TradeEscrowStore.Outcome;
import dev.nexus.trade.TradeEscrowStore.Row;
import dev.nexus.trade.TradeEscrowStore.State;
import dev.nexus.trade.TradeEscrowStore.Take;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Runs a trade through the persistent escrow and finishes whatever a crash left open.
 * <p>
 * The order of a trade: the row is written first, the money of both players goes to the escrow account (a
 * {@link MoneyJournal} entry, so the money move and the row flag are one unit), the offered items are taken and the
 * players' data saved, and only then the outcome is decided. Paying out, giving the items and logging happen from the row,
 * one flagged step at a time. After a crash {@link #advance} repeats exactly the steps whose flag is not set, and every
 * step can tell whether it already happened (the ledger knows its keys, the receiving inventory knows its item counts),
 * so nothing is given twice and nothing is dropped.
 * <p>
 * It all runs on the main thread: items can only be touched there, and a tick cannot be interrupted by an autosave. The
 * assumption that makes the item part safe is that player data is only written by the server thread. A crash inside one
 * tick therefore leaves the inventories as the last save had them, and the row says what the save did or did not contain.
 */
final class TradeSettler {

    static final String SCOPE = "trade";
    static final UUID ESCROW = UUID.nameUUIDFromBytes("nexus-trade-escrow".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    /** Thrown when the escrow row could not be written: nothing has moved, the trade can simply be cancelled. */
    static final class NotStarted extends SQLException {
        NotStarted(SQLException cause) {
            super("the trade could not be recorded", cause);
        }
    }

    /** What {@link #start} reports to the trade window. */
    record Run(Row row, String failKey) {
        boolean completed() {
            return row.state() == State.DONE && row.outcome() == Outcome.COMPLETE;
        }

        boolean refunded() {
            return row.outcome() == Outcome.REFUND;
        }

        boolean unfinished() {
            return row.state() != State.DONE;
        }
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final TradeEscrowStore store;
    private final TradeRepository repo;
    private final String node = UUID.randomUUID().toString().replace("-", "");

    /** Writes the player's data to disk. Replaced in tests, which cannot save. */
    Consumer<Player> saver = Player::saveData;
    /** Called between the steps with a short name; tests throw from here to simulate a crash. */
    Consumer<String> hook = step -> {
    };
    /** Sends a message key to a player (set by the service). */
    java.util.function.BiConsumer<Player, String> notifier = (p, key) -> {
    };
    private final java.util.Map<UUID, Long> spaceWarned = new java.util.HashMap<>();

    TradeSettler(Plugin plugin, NexusAPI nexus, TradeEscrowStore store, TradeRepository repo) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.repo = repo;
    }

    String node() {
        return node;
    }

    void register() {
        String table = store.table();
        nexus.journal().register(SCOPE, "hold", new MoneyJournal.Handler() {
            @Override
            public void commit(java.sql.Connection c, MoneyJournal.Entry entry) throws SQLException {
                TradeEscrowStore.markHeld(c, table, entry.data());
            }
        });
        nexus.journal().register(SCOPE, "settle", new MoneyJournal.Handler() {
            @Override
            public void commit(java.sql.Connection c, MoneyJournal.Entry entry) throws SQLException {
                TradeEscrowStore.markMoneyDone(c, table, entry.data());
            }
        });
    }

    void unregister() {
        nexus.journal().unregister(SCOPE);
    }

    // ------------------------------------------------------------------ item counts

    private static long countOf(Inventory inv, ItemStack like) {
        long n = 0;
        for (ItemStack s : inv.getContents()) {
            if (s != null && s.isSimilar(like)) {
                n += s.getAmount();
            }
        }
        return n;
    }

    /** How many of each offered stack (by similarity) the inventory holds, as "a,b,c". */
    static String counts(Inventory inv, List<ItemStack> stacks) {
        StringBuilder sb = new StringBuilder();
        for (ItemStack s : stacks) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(countOf(inv, s));
        }
        return sb.toString();
    }

    private static long[] parse(String csv) {
        if (csv == null || csv.isBlank()) {
            return new long[0];
        }
        String[] parts = csv.split(",");
        long[] out = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = Long.parseLong(parts[i].trim());
        }
        return out;
    }

    /** The total amount of the offer that looks like stack {@code i} (two slots of the same item count together). */
    private static long offered(List<ItemStack> stacks, int i) {
        long n = 0;
        for (ItemStack s : stacks) {
            if (s.isSimilar(stacks.get(i))) {
                n += s.getAmount();
            }
        }
        return n;
    }

    /** True when the receiver holds at least what they held before plus the whole offer. */
    private static boolean arrived(Inventory inv, List<ItemStack> stacks, String beforeCsv) {
        long[] before = parse(beforeCsv);
        if (before.length != stacks.size()) {
            return false;
        }
        for (int i = 0; i < stacks.size(); i++) {
            if (countOf(inv, stacks.get(i)) < before[i] + offered(stacks, i)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ a new trade

    /**
     * Moves a confirmed trade into escrow and carries it as far as it can go right now. The caller has already checked that
     * both players hold their offered items and can pay; this method checks again where it matters (the money move and the
     * item take are all-or-nothing).
     */
    Run start(Player pa, Player pb, TradeSide sa, TradeSide sb, double totalA, double totalB, double netToA, double netToB) throws SQLException {
        String ref = UUID.randomUUID().toString().replace("-", "");
        List<ItemStack> aStacks = new ArrayList<>();
        sa.items().values().forEach(s -> aStacks.add(s.clone()));
        List<ItemStack> bStacks = new ArrayList<>();
        sb.items().values().forEach(s -> bStacks.add(s.clone()));
        try {
            store.insert(ref, node, sa.id(), sa.name(), sb.id(), sb.name(), sa.money(), sb.money(), totalA, totalB, netToA, netToB,
                    TradeEscrowStore.encode(aStacks), TradeEscrowStore.encode(bStacks), !aStacks.isEmpty(), !bStacks.isEmpty(),
                    counts(pa.getInventory(), aStacks), counts(pb.getInventory(), bStacks));
        } catch (SQLException e) {
            throw new NotStarted(e);
        }
        hook.accept("inserted");

        if (totalA + totalB > 0) {
            List<Leg> legs = new ArrayList<>();
            if (totalA > 0) {
                legs.add(new Leg(sa.id(), -totalA));
            }
            if (totalB > 0) {
                legs.add(new Leg(sb.id(), -totalB));
            }
            legs.add(new Leg(ESCROW, totalA + totalB));
            var out = nexus.journal().runNow(SCOPE, "hold", ref, "trade escrow", legs);
            if (!out.ok()) {
                return refundNow(ref, "trade.fail-money");
            }
            hook.accept("money-held");
        }
        if (!aStacks.isEmpty() && !InventoryUtil.takeSlots(pa.getInventory(), sa.items())) {
            return refundNow(ref, "trade.fail-items");
        }
        if (!bStacks.isEmpty() && !InventoryUtil.takeSlots(pb.getInventory(), sb.items())) {
            return refundNow(ref, "trade.fail-items");
        }
        hook.accept("items-taken");
        saver.accept(pa);
        saver.accept(pb);
        hook.accept("saved");
        if (!aStacks.isEmpty()) {
            store.markItemsTaken(ref, true);
        }
        if (!bStacks.isEmpty()) {
            store.markItemsTaken(ref, false);
        }
        store.escrowed(ref);
        hook.accept("escrowed");
        if (!InventoryUtil.fitsAll(pa.getInventory(), bStacks) || !InventoryUtil.fitsAll(pb.getInventory(), aStacks)) {
            return refundNow(ref, "trade.fail-space");
        }
        store.decide(ref, Outcome.COMPLETE);
        hook.accept("decided");
        return new Run(advance(ref), null);
    }

    private Run refundNow(String ref, String failKey) throws SQLException {
        store.decide(ref, Outcome.REFUND);
        hook.accept("decided");
        return new Run(advance(ref), failKey);
    }

    // ------------------------------------------------------------------ moving a row forward

    private Player online(UUID id) {
        return plugin.getServer().getPlayer(id);
    }

    private boolean hasOpenIntent(String ref) {
        try {
            for (MoneyJournal.Entry e : nexus.journal().open(SCOPE)) {
                if (e.data().equals(ref)) {
                    return true;
                }
            }
            return false;
        } catch (SQLException e) {
            return true;
        }
    }

    /**
     * Does every step of the row that is not done yet and can be done now. Safe to call again at any time, on any server:
     * the steps are flagged in the row and each one first checks whether it already happened.
     */
    Row advance(String ref) throws SQLException {
        Row row = store.find(ref).orElseThrow();
        if (row.state() == State.DONE) {
            return row;
        }
        if (row.state() == State.PENDING || row.state() == State.ESCROWED) {
            // nobody decided: the crash came before the outcome. Everybody gets their own back.
            if (hasOpenIntent(ref)) {
                return row;
            }
            store.decide(ref, Outcome.REFUND);
            row = store.find(ref).orElseThrow();
        }
        // items whose take was not confirmed: the receiving inventory tells whether the take reached the disk
        for (boolean a : new boolean[]{true, false}) {
            if (row.take(a) == Take.TAKING) {
                resolveTake(row, a);
            }
        }
        row = store.find(ref).orElseThrow();
        if (!row.moneyDone()) {
            settleMoney(row);
            row = store.find(ref).orElseThrow();
        }
        // a refund can give the items back at once; a completed trade only delivers once the payout is stored
        if (row.moneyDone() || row.outcome() == Outcome.REFUND) {
            for (boolean a : new boolean[]{true, false}) {
                deliver(row, a);
                row = store.find(ref).orElseThrow();
            }
        }
        if (row.moneyDone() && row.aDelivery() == Delivery.DONE && row.bDelivery() == Delivery.DONE) {
            final Row done = row;
            if (store.finish(ref, c -> {
                if (done.outcome() == Outcome.COMPLETE) {
                    repo.insertIn(c, entryOf(done));
                }
            })) {
                hook.accept("done");
            }
            row = store.find(ref).orElseThrow();
        }
        return row;
    }

    private TradeRepository.Entry entryOf(Row row) {
        return new TradeRepository.Entry(0, System.currentTimeMillis(), row.aId(), row.aName(), row.bId(), row.bName(),
                row.aMoney(), row.bMoney(), TradeService.summary(TradeEscrowStore.decode(row.aItems())), TradeService.summary(TradeEscrowStore.decode(row.bItems())));
    }

    /** Decides from the owner's inventory whether the take of {@code a}'s items was saved. Needs the owner online. */
    private void resolveTake(Row row, boolean a) {
        Player owner = online(row.player(a));
        if (owner == null) {
            return;
        }
        List<ItemStack> stacks = TradeEscrowStore.decode(row.items(a));
        long[] before = parse(a ? row.aTakeBefore() : row.bTakeBefore());
        long[] now = parse(counts(owner.getInventory(), stacks));
        boolean untouched = before.length == stacks.size();
        boolean taken = before.length == stacks.size();
        for (int i = 0; i < stacks.size() && before.length == stacks.size(); i++) {
            untouched &= now[i] == before[i];
            taken &= now[i] == before[i] - offered(stacks, i);
        }
        if (taken && !untouched) {
            store.resolveTake(row.ref(), a, Take.TAKEN);
        } else {
            if (!untouched) {
                plugin.getLogger().severe("Trade " + row.ref() + ": cannot tell whether the items of " + row.name(a) + " were taken (inventory counts "
                        + java.util.Arrays.toString(now) + ", before " + java.util.Arrays.toString(before) + "); treating them as not taken. Offered items:\n" + row.items(a));
            }
            store.resolveTake(row.ref(), a, Take.NONE);
        }
    }

    private void settleMoney(Row row) {
        if (row.outcome() == Outcome.NONE) {
            return;
        }
        double total = row.aHold() + row.bHold();
        boolean complete = row.outcome() == Outcome.COMPLETE;
        if (!complete && !row.moneyHeld()) {
            if (!hasOpenIntent(row.ref())) {
                store.noMoneyToMove(row.ref()); // the hold never happened, so there is nothing to give back
            }
            return;
        }
        if (total <= 0) {
            store.noMoneyToMove(row.ref());
            return;
        }
        List<Leg> legs = legsFor(row, complete);
        var out = nexus.journal().runNow(SCOPE, "settle", row.ref(), complete ? "trade payout" : "trade refund", legs,
                c -> TradeEscrowStore.settleGuard(c, store.table(), row.ref()));
        hook.accept("money-settled");
        boolean lostRace = !out.ok() && "refused".equals(out.error()); // another server settled it between our read and the guard
        if (!out.ok() && !lostRace && complete && store.switchToRefund(row.ref())) {
            plugin.getLogger().warning("Trade " + row.ref() + ": the payout failed (" + out.error() + "); paying everybody back instead.");
            nexus.journal().runNow(SCOPE, "settle", row.ref(), "trade refund", legsFor(row, false),
                    c -> TradeEscrowStore.settleGuard(c, store.table(), row.ref()));
        } else if (!out.ok() && !lostRace) {
            plugin.getLogger().log(Level.SEVERE, "Trade " + row.ref() + ": the money could not be moved (" + out.error() + "); it stays in escrow and is retried.");
        }
    }

    private List<Leg> legsFor(Row row, boolean complete) {
        double total = row.aHold() + row.bHold();
        List<Leg> legs = new ArrayList<>();
        legs.add(new Leg(ESCROW, -total));
        // aNet/bNet are what each player receives after tax; a refund gives back what each paid in (offer plus fee)
        double toA = complete ? row.aNet() : row.aHold();
        double toB = complete ? row.bNet() : row.bHold();
        if (toA > 0) {
            legs.add(new Leg(row.aId(), toA));
        }
        if (toB > 0) {
            legs.add(new Leg(row.bId(), toB));
        }
        return legs;
    }

    /** Gives the items of bundle {@code a} to whoever they belong to after the outcome. */
    private void deliver(Row row, boolean a) {
        if (row.delivery(a) == Delivery.DONE) {
            return;
        }
        if (row.take(a) == Take.NONE) {
            store.skipDelivery(row.ref(), a);
            return;
        }
        if (row.take(a) == Take.TAKING) {
            return; // the owner is offline: resolved when they join
        }
        UUID target = row.outcome() == Outcome.COMPLETE ? row.player(!a) : row.player(a);
        Player p = online(target);
        if (p == null) {
            return;
        }
        List<ItemStack> stacks = TradeEscrowStore.decode(row.items(a));
        if (row.delivery(a) == Delivery.DELIVERING && arrived(p.getInventory(), stacks, a ? row.aDeliveryBefore() : row.bDeliveryBefore())) {
            store.finishDelivery(row.ref(), a); // the give reached the disk before the crash
            notifier.accept(p, row.outcome() == Outcome.COMPLETE ? "trade.settled-late" : "trade.refunded-late");
            return;
        }
        if (!InventoryUtil.fitsAll(p.getInventory(), stacks)) {
            long now = System.currentTimeMillis();
            if (now - spaceWarned.getOrDefault(target, 0L) > 60_000L) {
                spaceWarned.put(target, now);
                notifier.accept(p, "trade.waiting-space");
            }
            return;
        }
        store.startDelivery(row.ref(), a, counts(p.getInventory(), stacks));
        hook.accept("delivering");
        for (ItemStack s : stacks) {
            InventoryUtil.give(p.getInventory(), s, s.getAmount());
        }
        hook.accept("given");
        saver.accept(p);
        hook.accept("delivery-saved");
        store.finishDelivery(row.ref(), a);
        hook.accept("delivered");
    }

    // ------------------------------------------------------------------ recovery

    /** Makes sure the escrow account exists and starts empty on a fresh install. */
    private void provisionEscrow() {
        if (!nexus.economy().isAvailable()) {
            return;
        }
        OfflinePlayer escrow = plugin.getServer().getOfflinePlayer(ESCROW);
        if (nexus.economy().getBalance(escrow) != 0) {
            return;
        }
        if (!nexus.ledger().apply(null, "trade escrow", List.of(new Leg(ESCROW, 0.01))).ok()) {
            return;
        }
        double now = nexus.economy().getBalance(escrow);
        if (now > 0) {
            nexus.ledger().apply(null, "trade escrow", List.of(new Leg(ESCROW, -now)));
            try {
                nexus.ledger().sync();
            } catch (IllegalStateException e) {
                plugin.getLogger().warning("Trade escrow account not saved yet: " + e.getMessage());
            }
        }
    }

    /** Settles money intents first, then every unfinished row this server can claim. Returns how many rows were touched. */
    int recoverAll() {
        provisionEscrow();
        nexus.journal().recover(SCOPE);
        int touched = 0;
        try {
            for (Row row : store.unfinished()) {
                touched += recoverRow(row.ref()) ? 1 : 0;
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read the open trades", e);
        }
        return touched;
    }

    /** Rows that involve one player, run when they join (their inventory is now loaded). */
    int recoverFor(UUID player) {
        int touched = 0;
        try {
            for (Row row : store.unfinishedFor(player)) {
                touched += recoverRow(row.ref()) ? 1 : 0;
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read the open trades of " + player, e);
        }
        return touched;
    }

    private boolean recoverRow(String ref) {
        if (!store.claim(ref, node)) {
            return false;
        }
        try {
            Row row = advance(ref);
            if (row.state() != State.DONE) {
                store.release(ref, node);
            } else {
                plugin.getLogger().info("Trade " + ref + " was finished after a restart (" + row.outcome().name().toLowerCase(java.util.Locale.ROOT) + ").");
            }
            return true;
        } catch (SQLException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Trade " + ref + " could not be advanced; it is retried", e);
            return false;
        }
    }

    int unfinishedCount() {
        try {
            return store.unfinished().size();
        } catch (SQLException e) {
            return -1;
        }
    }
}
