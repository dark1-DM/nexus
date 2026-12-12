package dev.nexus.contracts;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.event.DealCompletedEvent;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.ledger.MoneyJournal;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.logging.Level;

/**
 * Contracts with escrow. The reward leaves the creator's wallet when the contract is made and sits on a system account until it is paid out
 * (to the taker, minus tax) or refunded (cancel or expiry). Every money move runs through the money journal, so a crash cannot lose or duplicate it.
 */
public final class ContractService {

    public enum Result { OK, INVALID, BANNED_ITEM, REWARD, LIMIT, SELF, NOT_FOUND, NOT_OPEN, NOT_YOURS, MISSING_ITEMS, NO_FUNDS, NOT_SAFE, BUSY, FAILED }

    public static final String SCOPE = "contracts";
    public static final UUID ESCROW = UUID.nameUUIDFromBytes("nexus-contracts-escrow".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final ContractStore store;
    private volatile ContractSettings settings;
    private volatile boolean ready;
    private final Map<UUID, Semaphore> busy = new ConcurrentHashMap<>();
    private final Map<String, Long> bountyCooldown = new ConcurrentHashMap<>();

    public ContractService(Plugin plugin, NexusAPI nexus, ContractStore store, ContractSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.settings = settings;
        nexus.journal().register(SCOPE, "create", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                if (!store.transition(c, e.data().split("\\|", -1)[0], Contract.State.PENDING, Contract.State.OPEN, null)) {
                    throw new SQLException("contract " + e.data() + " is not pending");
                }
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                try {
                    nexus.database().transaction(c -> {
                        store.delete(c, e.data().split("\\|", -1)[0], Contract.State.PENDING);
                        return null;
                    });
                } catch (SQLException ex) {
                    plugin.getLogger().log(Level.SEVERE, "Could not drop the unpaid contract " + e.data(), ex);
                }
            }
        });
        nexus.journal().register(SCOPE, "pay", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                Pay p = Pay.parse(e.data());
                if (p.to == Contract.State.DONE) {
                    Contract ct = store.byRef(c, p.ref);
                    if (ct != null && ct.item() != null && ct.type() != Contract.Type.BOUNTY) {
                        UUID receiver = ct.type() == Contract.Type.DELIVERY ? ct.target() : ct.creator();
                        store.addDelivery(c, receiver, ContractStore.encode(ct.item()), ct.amount(), "contract", System.currentTimeMillis());
                    }
                }
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                Pay p = Pay.parse(e.data());
                try {
                    nexus.database().transaction(c -> store.transition(c, p.ref, p.to, p.from, null));
                } catch (SQLException ex) {
                    plugin.getLogger().log(Level.SEVERE, "Could not reopen contract " + p.ref, ex);
                }
            }
        });
    }

    /** A payout from escrow: {@code gross} leaves escrow, {@code payee} gets gross minus tax. */
    record Pay(String ref, UUID payee, long gross, long tax, Contract.State from, Contract.State to) {
        String format() {
            return ref + "|" + payee + "|" + gross + "|" + tax + "|" + from + "|" + to;
        }

        static Pay parse(String s) {
            String[] p = s.split("\\|", -1);
            return new Pay(p[0], UUID.fromString(p[1]), Long.parseLong(p[2]), Long.parseLong(p[3]), Contract.State.valueOf(p[4]), Contract.State.valueOf(p[5]));
        }
    }

    public ContractStore store() {
        return store;
    }

    public ContractSettings settings() {
        return settings;
    }

    public void update(ContractSettings s) {
        this.settings = s;
    }

    // ---- start-up and checks ----

    /** Settles intents a crash left open and makes sure the escrow account starts at zero. Blocking. */
    public int recover() {
        provisionEscrow();
        int n = nexus.journal().recover(SCOPE);
        ready = nexus.economy().isAvailable();
        return n;
    }

    private void provisionEscrow() {
        if (!nexus.economy().isAvailable()) {
            return;
        }
        OfflinePlayer escrow = plugin.getServer().getOfflinePlayer(ESCROW);
        if (nexus.economy().getBalance(escrow) != 0) {
            return;
        }
        if (!nexus.ledger().apply(null, "contract escrow", List.of(new Leg(ESCROW, 0.01))).ok()) {
            return;
        }
        double now = nexus.economy().getBalance(escrow);
        if (now > 0) {
            nexus.ledger().apply(null, "contract escrow", List.of(new Leg(ESCROW, -now)));
            nexus.ledger().sync();
        }
    }

    public boolean ready() {
        return ready && (nexus.journal().durable() || !settings.requireAtomic());
    }

    public record Reconciliation(long escrowedCents, long escrowCents, int openIntents) {
        public boolean clean() {
            return escrowedCents == escrowCents && openIntents == 0;
        }
    }

    public Reconciliation reconcile() throws SQLException {
        nexus.ledger().sync(); // balances of accounts that are not cached are read from storage
        long held = Math.round(nexus.economy().getBalance(plugin.getServer().getOfflinePlayer(ESCROW)) * 100);
        return new Reconciliation(store.escrowedBlocking(), held, nexus.journal().open(SCOPE).size());
    }

    private Semaphore gate(UUID id) {
        return busy.computeIfAbsent(id, k -> new Semaphore(1));
    }

    public void forget(UUID id) {
        busy.remove(id);
    }

    public long tax(long gross) {
        return gross * settings.taxPercent() / 100;
    }

    private static String newRef() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 24);
    }

    // ---- creating ----

    /** Creates a contract. For COMMISSION/DELIVERY {@code item} is the wanted item (one piece as template) and {@code amount} how many; for BOUNTY {@code target} is the player. */
    public CompletableFuture<Result> create(Player creator, Contract.Type type, UUID target, String targetName, ItemStack item, int amount, long rewardCents, int days) {
        ContractSettings s = settings;
        if (!ready()) {
            return CompletableFuture.completedFuture(Result.NOT_SAFE);
        }
        if (rewardCents < s.minRewardCents() || rewardCents > s.maxRewardCents()) {
            return CompletableFuture.completedFuture(Result.REWARD);
        }
        if (type == Contract.Type.BOUNTY) {
            if (target == null) {
                return CompletableFuture.completedFuture(Result.INVALID);
            }
            if (target.equals(creator.getUniqueId())) {
                return CompletableFuture.completedFuture(Result.SELF);
            }
            item = null;
            amount = 0;
        } else {
            if (item == null || item.getType().isAir() || amount < 1 || amount > s.maxItemAmount()) {
                return CompletableFuture.completedFuture(Result.INVALID);
            }
            if (s.bannedItems().contains(item.getType())) {
                return CompletableFuture.completedFuture(Result.BANNED_ITEM);
            }
            if (type == Contract.Type.DELIVERY && (target == null || target.equals(creator.getUniqueId()))) {
                return CompletableFuture.completedFuture(type == Contract.Type.DELIVERY && target != null ? Result.SELF : Result.INVALID);
            }
            if (type == Contract.Type.COMMISSION) {
                target = null;
                targetName = "";
            }
        }
        long now = System.currentTimeMillis();
        long expires = now + Math.max(1, Math.min(days, s.maxDays())) * 86_400_000L;
        Semaphore g = gate(creator.getUniqueId());
        if (!g.tryAcquire()) {
            return CompletableFuture.completedFuture(Result.BUSY);
        }
        String ref = newRef();
        UUID fTarget = target;
        String fTargetName = targetName;
        ItemStack fItem = item == null ? null : item.asOne();
        int fAmount = amount;
        return store.countActive(creator.getUniqueId()).thenCompose(n -> {
            if (n >= s.maxActive()) {
                return CompletableFuture.completedFuture(Result.LIMIT);
            }
            List<Leg> legs = List.of(new Leg(creator.getUniqueId(), -rewardCents / 100.0), new Leg(ESCROW, rewardCents / 100.0));
            return nexus.journal().run(SCOPE, "create", ref + "|" + creator.getUniqueId() + "|" + rewardCents, "contract escrow", legs, c -> {
                store.insertPending(c, ref, type, creator.getUniqueId(), creator.getName(), fTarget, fTargetName, fItem, fAmount, rewardCents, now, expires);
                return true;
            }).thenApply(o -> o.ok() ? Result.OK : o.error() != null && o.error().toLowerCase().contains("insufficient") ? Result.NO_FUNDS : Result.FAILED);
        }).whenComplete((r, t) -> g.release());
    }

    // ---- paying out ----

    private CompletableFuture<Result> pay(Contract ct, UUID payee, long tax, Contract.State from, Contract.State to) {
        Pay p = new Pay(ct.ref(), payee, ct.rewardCents(), tax, from, to);
        List<Leg> legs = List.of(new Leg(ESCROW, -ct.rewardCents() / 100.0), new Leg(payee, (ct.rewardCents() - tax) / 100.0));
        return nexus.journal().run(SCOPE, "pay", p.format(), "contract payout", legs, c -> store.transition(c, ct.ref(), from, to, to == Contract.State.DONE ? payee : null))
                .thenApply(o -> o.ok() ? Result.OK : "refused".equals(o.error()) ? Result.NOT_OPEN : Result.FAILED);
    }

    /** A player hands in the items of a COMMISSION or DELIVERY. The caller takes the items first and gives them back unless this returns OK. */
    public CompletableFuture<Result> fulfill(Player taker, long id) {
        if (!ready()) {
            return CompletableFuture.completedFuture(Result.NOT_SAFE);
        }
        Semaphore g = gate(taker.getUniqueId());
        if (!g.tryAcquire()) {
            return CompletableFuture.completedFuture(Result.BUSY);
        }
        return store.contract(id).thenCompose(o -> {
            if (o.isEmpty()) {
                return CompletableFuture.completedFuture(Result.NOT_FOUND);
            }
            Contract ct = o.get();
            if (ct.state() != Contract.State.OPEN || ct.type() == Contract.Type.BOUNTY) {
                return CompletableFuture.completedFuture(Result.NOT_OPEN);
            }
            if (ct.creator().equals(taker.getUniqueId())) {
                return CompletableFuture.completedFuture(Result.SELF);
            }
            return pay(ct, taker.getUniqueId(), tax(ct.rewardCents()), Contract.State.OPEN, Contract.State.DONE).thenApply(r -> {
                if (r == Result.OK) {
                    plugin.getServer().getScheduler().runTask(plugin, () -> plugin.getServer().getPluginManager().callEvent(
                            new DealCompletedEvent(taker.getUniqueId(), ct.creator(), "contracts", ct.rewardCents())));
                }
                return r;
            });
        }).whenComplete((r, t) -> g.release());
    }

    /** The contract the player would hand items in for, so the caller can take them first. */
    public CompletableFuture<java.util.Optional<Contract>> lookup(long id) {
        return store.contract(id);
    }

    public CompletableFuture<Result> cancel(UUID by, boolean admin, long id) {
        return store.contract(id).thenCompose(o -> {
            if (o.isEmpty()) {
                return CompletableFuture.completedFuture(Result.NOT_FOUND);
            }
            Contract ct = o.get();
            if (!admin && !ct.creator().equals(by)) {
                return CompletableFuture.completedFuture(Result.NOT_YOURS);
            }
            return pay(ct, ct.creator(), 0, Contract.State.OPEN, Contract.State.CANCELLED);
        });
    }

    /** Refunds every open contract past its end. Blocking; returns how many were refunded. */
    public int expireDue(long now) {
        int n = 0;
        try {
            for (Contract ct : store.expired(now)) {
                if (pay(ct, ct.creator(), 0, Contract.State.OPEN, Contract.State.EXPIRED).join() == Result.OK) {
                    n++;
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not expire contracts", e);
        }
        return n;
    }

    /** The killer collects the open bounties on the victim, within the anti-abuse rules. Returns the number paid. */
    public CompletableFuture<Integer> bountyKill(UUID killer, UUID victim) {
        if (killer == null || killer.equals(victim) || !ready()) {
            return CompletableFuture.completedFuture(0);
        }
        String pair = killer + ">" + victim;
        long now = System.currentTimeMillis();
        Long last = bountyCooldown.get(pair);
        if (last != null && now - last < settings.bountyPairCooldownMs()) {
            return CompletableFuture.completedFuture(0);
        }
        return store.openBountiesOn(victim).thenCompose(list -> {
            CompletableFuture<Integer> chain = CompletableFuture.completedFuture(0);
            for (Contract ct : list) {
                if (ct.creator().equals(killer)) {
                    continue;
                }
                chain = chain.thenCompose(n -> pay(ct, killer, tax(ct.rewardCents()), Contract.State.OPEN, Contract.State.DONE).thenApply(r -> r == Result.OK ? n + 1 : n));
            }
            return chain.thenApply(n -> {
                if (n > 0) {
                    bountyCooldown.put(pair, System.currentTimeMillis());
                }
                return n;
            });
        });
    }

    // ---- deliveries ----

    public CompletableFuture<Integer> collect(Player p) {
        return store.deliveriesOf(p.getUniqueId()).thenCompose(list -> {
            CompletableFuture<Integer> chain = CompletableFuture.completedFuture(0);
            for (ContractStore.Delivery d : list) {
                chain = chain.thenCompose(done -> store.claim(d.id()).thenCompose(won -> {
                    if (!won) {
                        return CompletableFuture.completedFuture(done);
                    }
                    CompletableFuture<Integer> give = new CompletableFuture<>();
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        int left = d.amount();
                        if (p.isOnline()) {
                            int max = d.item().getMaxStackSize();
                            while (left > 0) {
                                int n = Math.min(left, max);
                                var rest = p.getInventory().addItem(d.item().asQuantity(n));
                                if (!rest.isEmpty()) {
                                    left = left - n + rest.values().stream().mapToInt(ItemStack::getAmount).sum();
                                    break;
                                }
                                left -= n;
                            }
                        }
                        final int remaining = left;
                        if (remaining > 0) {
                            store.returnDelivery(d.owner(), d.item(), remaining, d.reason()).whenComplete((x, t) -> give.complete(done + d.amount() - remaining));
                        } else {
                            give.complete(done + d.amount());
                        }
                    });
                    return give;
                }));
            }
            return chain;
        });
    }

    public NexusAPI nexus() {
        return nexus;
    }
}
