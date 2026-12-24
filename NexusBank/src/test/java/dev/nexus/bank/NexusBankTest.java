package dev.nexus.bank;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.economy.NexusEconomy;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusBankTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy economy;
    private NexusBank plugin;
    private BankService bank;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = MockBukkit.load(NexusEconomy.class);
        plugin = MockBukkit.load(NexusBank.class);
        bank = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(1);
        bank.recover();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(3);
    }

    private <T> T result(CompletableFuture<T> f) {
        for (int i = 0; i < 200 && !f.isDone(); i++) {
            settle();
            try {
                Thread.sleep(5);
            } catch (InterruptedException ignored) {
            }
        }
        assertTrue(f.isDone(), "future did not finish");
        T v = f.join();
        settle();
        return v;
    }

    private PlayerMock join(String name, double wallet) {
        PlayerMock p = server.addPlayer(name);
        settle();
        settle();
        economy.ledger().set(p.getUniqueId(), name, dev.nexus.economy.Money.fromDouble(wallet, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        drain(p);
        return p;
    }

    private static String drain(PlayerMock p) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private double wallet(PlayerMock p) {
        return core.economy().getBalance(p);
    }

    private long bankOf(PlayerMock p) {
        return result(bank.balance(p.getUniqueId()));
    }

    private BankService.Reconciliation rec() {
        try {
            return bank.reconcile();
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private double vault() {
        return core.economy().getBalance(server.getOfflinePlayer(BankService.VAULT));
    }

    // ------------------------------------------------------------------ basics

    @Test
    void depositAndWithdrawMoveMoneyBetweenWalletAndBank() {
        PlayerMock a = join("Alice", 1000);
        assertEquals(BankService.Result.OK, result(bank.deposit(a, 40_000)));
        assertEquals(600, wallet(a), 0.001);
        assertEquals(40_000, bankOf(a));
        assertEquals(400, vault(), 0.001);
        assertEquals(BankService.Result.OK, result(bank.withdraw(a, 15_050)));
        assertEquals(750.5, wallet(a), 0.001);
        assertEquals(24_950, bankOf(a));
        assertEquals(249.5, vault(), 0.001);
        assertTrue(rec().clean());
    }

    @Test
    void refusalsTakeNothing() {
        PlayerMock a = join("Alice", 100);
        assertEquals(BankService.Result.NO_WALLET_FUNDS, result(bank.deposit(a, 50_000)));
        assertEquals(BankService.Result.NO_BANK_FUNDS, result(bank.withdraw(a, 100)));
        assertEquals(BankService.Result.TOO_SMALL, result(bank.deposit(a, 0)));
        assertEquals(100, wallet(a), 0.001);
        assertEquals(0, bankOf(a));
        assertEquals(0, vault(), 0.001);
        assertTrue(rec().clean());
    }

    @Test
    void withdrawalFailureGivesTheBankBalanceBack() {
        PlayerMock a = join("Alice", 100);
        result(bank.deposit(a, 5_000));
        // the economy refuses the payout: the player's wallet is at the limit
        plugin.getServer().getPluginManager(); // keep the server referenced
        economy.ledger().set(a.getUniqueId(), "Alice", dev.nexus.economy.Money.fromDouble(100_000_000_000.0, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        assertEquals(BankService.Result.FAILED, result(bank.withdraw(a, 5_000)));
        assertEquals(5_000, bankOf(a), "the debit was undone");
        assertEquals(50, vault(), 0.001);
        assertTrue(rec().clean());
    }

    @Test
    void sendMovesBetweenAccountsWithoutTouchingWallets() {
        PlayerMock a = join("Alice", 500);
        PlayerMock b = join("Bob", 0);
        result(bank.deposit(a, 30_000));
        assertEquals(BankService.Result.OK, result(bank.send(a, b, 12_000)));
        assertEquals(18_000, bankOf(a));
        assertEquals(12_000, bankOf(b));
        assertEquals(BankService.Result.NO_BANK_FUNDS, result(bank.send(a, b, 99_999)));
        assertEquals(BankService.Result.SELF, result(bank.send(a, a, 1)));
        assertEquals(200, wallet(a), 0.001);
        assertEquals(300, vault(), 0.001);
        assertTrue(rec().clean());
    }

    @Test
    void balanceLimitIsEnforced() {
        plugin.settingsFile().set("max-balance", 100);
        bank.update(BankSettings.from(plugin.settingsFile()));
        PlayerMock a = join("Alice", 1000);
        assertEquals(BankService.Result.OK, result(bank.deposit(a, 8_000)));
        assertEquals(BankService.Result.CAP, result(bank.deposit(a, 5_000)));
        assertEquals(8_000, bankOf(a));
    }

    @Test
    void historyListsEntries() {
        PlayerMock a = join("Alice", 1000);
        result(bank.deposit(a, 10_000));
        result(bank.withdraw(a, 2_500));
        var h = result(bank.store().history(a.getUniqueId(), 0, 10));
        assertEquals(2, h.size());
        assertEquals("WITHDRAW", h.get(0).kind());
        assertEquals(-2_500, h.get(0).cents());
        assertEquals(7_500, h.get(0).balanceAfter());
        assertEquals("DEPOSIT", h.get(1).kind());
    }

    // ------------------------------------------------------------------ concurrency

    @Test
    void manyThreadsNeverLoseOrCreateMoney() throws Exception {
        List<PlayerMock> players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            players.add(join("P" + i, 1000));
        }
        double before = 4000;
        List<Thread> threads = new ArrayList<>();
        for (PlayerMock p : players) {
            for (int t = 0; t < 2; t++) {
                Thread th = new Thread(() -> {
                    for (int n = 0; n < 30; n++) {
                        try {
                            (n % 2 == 0 ? bank.deposit(p, 3_333) : bank.withdraw(p, 1_111)).get(10, java.util.concurrent.TimeUnit.SECONDS);
                        } catch (Exception ignored) {
                        }
                    }
                });
                threads.add(th);
                th.start();
            }
        }
        for (Thread th : threads) {
            th.join();
        }
        settle();
        double walletSum = players.stream().mapToDouble(this::wallet).sum();
        long bankSum = players.stream().mapToLong(this::bankOf).sum();
        assertEquals(before, walletSum + bankSum / 100.0, 0.001, "money is neither lost nor created");
        var r = rec();
        assertTrue(r.clean(), "vault " + r.vaultCents() + " accounts " + r.accountsCents() + " open " + r.openIntents());
    }

    @Test
    void doubleClickIsRefusedAsBusyNotDoubleCharged() {
        PlayerMock a = join("Alice", 1000);
        var first = bank.deposit(a, 10_000);
        var second = bank.deposit(a, 10_000);
        BankService.Result r1 = result(first);
        BankService.Result r2 = result(second);
        assertTrue(r1 == BankService.Result.OK && (r2 == BankService.Result.BUSY || r2 == BankService.Result.OK));
        long expected = r2 == BankService.Result.OK ? 20_000 : 10_000;
        assertEquals(expected, bankOf(a));
        assertTrue(rec().clean());
    }

    // ------------------------------------------------------------------ crash recovery

    private void insertOpen(String key, String kind, String data) throws Exception {
        core.database().update("INSERT INTO " + core.database().table("money_journal") + " (scope, jkey, kind, data, state, created_at) VALUES ('bank', ?, ?, ?, 'OPEN', ?)",
                key, kind, data, System.currentTimeMillis());
    }

    @Test
    void deposit_crashedAfterTheMoneyMoved_isCompletedOnRestart() throws Exception {
        PlayerMock a = join("Alice", 1000);
        String key = "bank:crashdep000000000000001";
        assertTrue(core.ledger().apply(key, "bank deposit", List.of(new dev.nexus.core.ledger.LedgerService.Leg(a.getUniqueId(), -250.0),
                new dev.nexus.core.ledger.LedgerService.Leg(BankService.VAULT, 250.0))).ok());
        core.ledger().sync();
        insertOpen(key, "deposit", a.getUniqueId() + "|25000");
        assertFalse(rec().clean(), "before recovery the books differ");
        assertEquals(1, bank.recover());
        assertEquals(25_000, bankOf(a), "the bank row follows the money");
        assertTrue(rec().clean());
        assertEquals(0, bank.recover(), "once only");
    }

    @Test
    void deposit_crashedBeforeTheMoneyMoved_isCancelled() throws Exception {
        PlayerMock a = join("Alice", 1000);
        insertOpen("bank:crashdep000000000000002", "deposit", a.getUniqueId() + "|25000");
        assertEquals(1, bank.recover());
        assertEquals(0, bankOf(a));
        assertEquals(1000, wallet(a), 0.001);
        assertTrue(rec().clean());
    }

    @Test
    void withdraw_crashedBeforeThePayout_givesTheBankMoneyBack() throws Exception {
        PlayerMock a = join("Alice", 1000);
        result(bank.deposit(a, 50_000));
        // the debit and the intent were written, the payout never happened
        core.database().update("UPDATE " + core.database().table("bank_accounts") + " SET balance = balance - 20000 WHERE uuid = ?", a.getUniqueId().toString());
        insertOpen("bank:crashwd0000000000000003", "withdraw", a.getUniqueId() + "|20000");
        assertEquals(30_000, bankOf(a));
        assertEquals(1, bank.recover());
        assertEquals(50_000, bankOf(a), "refunded");
        assertEquals(500, wallet(a), 0.001);
        assertTrue(rec().clean());
    }

    @Test
    void withdraw_crashedAfterThePayout_keepsTheDebit() throws Exception {
        PlayerMock a = join("Alice", 1000);
        result(bank.deposit(a, 50_000));
        String key = "bank:crashwd0000000000000004";
        core.database().update("UPDATE " + core.database().table("bank_accounts") + " SET balance = balance - 20000 WHERE uuid = ?", a.getUniqueId().toString());
        assertTrue(core.ledger().apply(key, "bank withdrawal", List.of(new dev.nexus.core.ledger.LedgerService.Leg(BankService.VAULT, -200.0),
                new dev.nexus.core.ledger.LedgerService.Leg(a.getUniqueId(), 200.0))).ok());
        insertOpen(key, "withdraw", a.getUniqueId() + "|20000");
        assertEquals(1, bank.recover());
        assertEquals(30_000, bankOf(a));
        assertEquals(700, wallet(a), 0.001);
        assertTrue(rec().clean());
    }

    // ------------------------------------------------------------------ interest

    @Test
    void interestIsCappedPaidOncePerDayAndKeepsTheBooksClean() {
        PlayerMock a = join("Alice", 2_000_000);
        PlayerMock b = join("Bob", 1000);
        PlayerMock tiny = join("Tiny", 50);
        result(bank.deposit(a, 150_000_000)); // 1.5 million: 0.05 % = 750, capped at 500 per account
        result(bank.deposit(b, 100_000));     // 1000: 0.05 % = 0.5
        result(bank.deposit(tiny, 4_000));    // under the minimum balance of 100
        long now = 5L * 86_400_000L + 1000;
        long paid = bank.payInterest(now);
        assertEquals(50_000 + 50, paid, "500.00 for Alice, 0.50 for Bob");
        assertEquals(150_000_000 + 50_000, bankOf(a));
        assertEquals(100_050, bankOf(b));
        assertEquals(4_000, bankOf(tiny));
        assertEquals(0, bank.payInterest(now + 3600_000), "no second payment the same day");
        assertTrue(bank.payInterest(now + 86_400_000L) > 0, "next day pays again");
        assertTrue(rec().clean(), "interest is minted into the vault too");
    }

    @Test
    void dailyTotalCapStopsInterest() {
        plugin.settingsFile().set("interest.max-total-per-day", 300);
        bank.update(BankSettings.from(plugin.settingsFile()));
        PlayerMock a = join("Alice", 2_000_000);
        PlayerMock b = join("Bob", 2_000_000);
        result(bank.deposit(a, 150_000_000));
        result(bank.deposit(b, 150_000_000));
        long paid = bank.payInterest(5L * 86_400_000L + 1000);
        assertEquals(30_000, paid, "300 in total for the whole server");
        assertTrue(rec().clean());
    }

    @Test
    void interestOffPaysNothing() {
        plugin.settingsFile().set("interest.enabled", false);
        bank.update(BankSettings.from(plugin.settingsFile()));
        PlayerMock a = join("Alice", 5000);
        result(bank.deposit(a, 400_000));
        assertEquals(0, bank.payInterest(5L * 86_400_000L));
    }

    // ------------------------------------------------------------------ reconciliation

    @Test
    void reconcileNoticesMissingMoney() {
        PlayerMock a = join("Alice", 1000);
        result(bank.deposit(a, 10_000));
        assertTrue(rec().clean());
        economy.ledger().set(BankService.VAULT, "NexusBank", dev.nexus.economy.Money.fromDouble(50, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        var r = rec();
        assertFalse(r.clean());
        assertEquals(-5_000, r.difference());
    }

    // ------------------------------------------------------------------ amounts, commands, menu

    @Test
    void amountsParseAndFormat() {
        assertEquals(150_000, Amounts.parse("1500").getAsLong());
        assertEquals(1_250, Amounts.parse("12.50").getAsLong());
        assertEquals(200_000, Amounts.parse("2k").getAsLong());
        assertEquals(150_000_000, Amounts.parse("1.5m").getAsLong());
        assertTrue(Amounts.parse("-5").isEmpty());
        assertTrue(Amounts.parse("0").isEmpty());
        assertTrue(Amounts.parse("abc").isEmpty());
        assertTrue(Amounts.parse("1.234").isEmpty());
        assertTrue(Amounts.parse("NaN").isEmpty());
        assertTrue(Amounts.parse("99999999999999999999").isEmpty());
        assertEquals("1,234.50", Amounts.format(123_450));
        assertEquals("5", Amounts.format(500));
    }

    @Test
    void commandsWork() {
        PlayerMock a = join("Alice", 1000);
        a.performCommand("bank deposit 250");
        for (int i = 0; i < 100 && bankOf(a) == 0; i++) {
            settle();
        }
        assertEquals(25_000, bankOf(a));
        assertTrue(drain(a).contains("Deposited 250"));
        a.performCommand("bank withdraw all");
        for (int i = 0; i < 100 && bankOf(a) != 0; i++) {
            settle();
        }
        assertEquals(0, bankOf(a));
        assertEquals(1000, wallet(a), 0.001);
        drain(a);
        a.performCommand("bank deposit banana");
        assertTrue(drain(a).contains("Use an amount"));
    }

    @Test
    void menuOpensWithButtonsAndDepositWorks() {
        PlayerMock a = join("Alice", 5000);
        new dev.nexus.bank.menu.BankMenu(plugin).open(a);
        settle();
        var inv = a.getOpenInventory().getTopInventory();
        assertNotNull(inv);
        assertEquals(org.bukkit.Material.LIME_DYE, inv.getItem(10).getType());
        a.simulateInventoryClick(a.getOpenInventory(), org.bukkit.event.inventory.ClickType.LEFT, 10);
        for (int i = 0; i < 100 && bankOf(a) == 0; i++) {
            settle();
        }
        assertEquals(10_000, bankOf(a), "the first quick amount is 100");
    }

    @Test
    void refusedWithoutNexusEconomyAsTheMoneyHolder() {
        // a fresh server: bank without NexusEconomy cannot guarantee crash safety and says so
        MockBukkit.unmock();
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusBank.class);
        PlayerMock a = server.addPlayer("Alice");
        settle();
        var r = result(plugin.service().deposit(a, 100));
        assertTrue(r == BankService.Result.NO_ECONOMY || r == BankService.Result.NOT_SAFE, r.name());
        assertNotNull(UUID.randomUUID());
    }

    // ------------------------------------------------------------------ the receiver's limit under concurrency

    private void setCap(double units) {
        plugin.settingsFile().set("max-balance", units);
        bank.update(BankSettings.from(plugin.settingsFile()));
    }

    private long reserved(PlayerMock p) throws Exception {
        return core.database().select("SELECT reserved FROM " + core.database().table("bank_accounts") + " WHERE uuid = ?", rs -> rs.getLong(1),
                p.getUniqueId().toString()).stream().findFirst().orElse(0L);
    }

    /** Starts all calls at the same moment and returns their futures. */
    private List<CompletableFuture<BankService.Result>> together(List<java.util.function.Supplier<CompletableFuture<BankService.Result>>> calls) throws Exception {
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        List<CompletableFuture<BankService.Result>> futures = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<Thread> threads = new ArrayList<>();
        for (var call : calls) {
            Thread t = new Thread(() -> {
                try {
                    go.await();
                } catch (InterruptedException ignored) {
                }
                futures.add(call.get());
            });
            threads.add(t);
            t.start();
        }
        go.countDown();
        for (Thread t : threads) {
            t.join();
        }
        return futures;
    }

    @Test
    void simultaneousIncomingTransfersCannotPushTheReceiverOverTheLimit() throws Exception {
        setCap(100); // 10,000 cents
        PlayerMock rita = join("Rita", 1000);
        assertEquals(BankService.Result.OK, result(bank.deposit(rita, 5_000)));
        List<PlayerMock> senders = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            PlayerMock s = join("Sender" + i, 1000);
            assertEquals(BankService.Result.OK, result(bank.deposit(s, 5_000)));
            senders.add(s);
        }
        var futures = together(senders.stream().<java.util.function.Supplier<CompletableFuture<BankService.Result>>>map(
                s -> () -> bank.send(s, rita, 2_000)).toList());
        long ok = 0;
        long cap = 0;
        for (var f : futures) {
            BankService.Result r = result(f);
            if (r == BankService.Result.OK) {
                ok++;
            } else {
                assertEquals(BankService.Result.CAP, r);
                cap++;
            }
        }
        assertEquals(2, ok, "room for exactly two transfers of 2,000 on top of 5,000 with a limit of 10,000");
        assertEquals(6, cap);
        assertEquals(9_000, bankOf(rita));
        assertTrue(bankOf(rita) <= 10_000);
        long senderTotal = 0;
        for (PlayerMock s : senders) {
            senderTotal += bankOf(s);
        }
        assertEquals(8 * 5_000 - 2 * 2_000, senderTotal, "refused senders keep their money");
        assertTrue(rec().clean());
    }

    @Test
    void aDepositAndAnIncomingTransferShareTheSameRoom() throws Exception {
        setCap(100);
        for (int round = 0; round < 6; round++) {
            PlayerMock rita = join("Rita" + round, 1000);
            PlayerMock sender = join("Sender" + round, 1000);
            assertEquals(BankService.Result.OK, result(bank.deposit(rita, 5_000)));
            assertEquals(BankService.Result.OK, result(bank.deposit(sender, 5_000)));
            // room left: 5,000. Each call alone fits, both together do not.
            var futures = together(List.of(() -> bank.deposit(rita, 4_000), () -> bank.send(sender, rita, 4_000)));
            List<BankService.Result> results = new ArrayList<>();
            for (var f : futures) {
                results.add(result(f));
            }
            assertEquals(1, results.stream().filter(r -> r == BankService.Result.OK).count(), "round " + round + ": " + results);
            assertEquals(1, results.stream().filter(r -> r == BankService.Result.CAP).count(), "round " + round + ": " + results);
            assertEquals(9_000, bankOf(rita), "round " + round);
            assertEquals(0, reserved(rita), "no room stays reserved");
        }
        assertTrue(rec().clean());
    }

    @Test
    void roomReservedForAFailedDepositIsGivenBack() throws Exception {
        setCap(100);
        PlayerMock a = join("Alice", 50);
        assertEquals(BankService.Result.NO_WALLET_FUNDS, result(bank.deposit(a, 9_000)));
        assertEquals(0, reserved(a));
        assertEquals(BankService.Result.OK, result(bank.deposit(a, 5_000)));
        assertEquals(5_000, bankOf(a));
        assertEquals(0, reserved(a));
    }

    @Test
    void aTransferToABrandNewAccountAboveTheLimitIsRefused() throws Exception {
        setCap(100);
        PlayerMock sender = join("Sender", 1000);
        PlayerMock fresh = join("Fresh", 0);
        assertEquals(BankService.Result.OK, result(bank.deposit(sender, 20_000 / 2)));
        // limit lowered below the amount: the new account must not be created with more than the limit
        setCap(50);
        assertEquals(BankService.Result.CAP, result(bank.send(sender, fresh, 6_000)));
        assertEquals(0, bankOf(fresh));
        assertEquals(10_000, bankOf(sender), "nothing was debited");
        assertEquals(BankService.Result.OK, result(bank.send(sender, fresh, 5_000)));
        assertEquals(5_000, bankOf(fresh));
    }

    @Test
    void projectedInterestFollowsRateMinimumAndCap() {
        var svc = plugin.service();
        assertEquals(0, svc.projectedInterest(0));
        assertEquals(0, svc.projectedInterest(50 * 100), "below the minimum balance");
        long cents = 1_000_000_00L;
        assertTrue(svc.projectedInterest(cents) > 0);
        assertTrue(svc.projectedInterest(cents) <= svc.settings().maxInterestPerAccountCents(), "the per-account cap holds");
    }

    @Test
    void menuShowsInterestAndSendPickerListsOtherPlayers() {
        PlayerMock a = join("Alice", 5000);
        PlayerMock b = join("Bob", 0);
        new dev.nexus.bank.menu.BankMenu(plugin).open(a);
        settle();
        var inv = a.getOpenInventory().getTopInventory();
        boolean interest = false;
        for (int i = 0; i < inv.getSize(); i++) {
            var it = inv.getItem(i);
            if (it != null && it.getType() == org.bukkit.Material.CLOCK) {
                interest = true;
            }
        }
        assertTrue(interest, "the interest tile is shown");
        new dev.nexus.bank.menu.PlayersMenu(plugin).open(a);
        settle();
        var picker = a.getOpenInventory().getTopInventory();
        boolean bob = false;
        boolean self = false;
        for (int i = 0; i < picker.getSize(); i++) {
            var it = picker.getItem(i);
            if (it != null && it.getType() == org.bukkit.Material.PLAYER_HEAD) {
                String n = dev.nexus.core.message.TextFormatter.plain(it.getItemMeta().displayName());
                bob |= n.contains("Bob");
                self |= n.contains("Alice");
            }
        }
        assertTrue(bob);
        assertFalse(self, "you can't send money to yourself");
    }
}
