package dev.nexus.economy;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.economy.importer.Importer;
import dev.nexus.economy.menu.EconomyMenu;
import dev.nexus.economy.menu.PlayersMenu;
import dev.nexus.menus.ConfirmMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusEconomyTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusEconomy.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(1);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static long u(double amount) {
        return Money.fromDouble(amount, 2);
    }

    private void settle() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        drain(p);
        return p;
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private static String drain(ConsoleCommandSenderMock console) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private static InventoryHolder holder(PlayerMock p) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        return inv == null ? null : inv.getHolder();
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private static int slotNamed(PlayerMock p, String text) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    private static void click(PlayerMock p, int slot) {
        assertTrue(slot >= 0, "slot not found");
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
    }

    // ---- money maths ----

    @Test
    void parsesAndFormatsAmounts() {
        assertEquals(u(250), Money.parse("250", 2, true).orElseThrow());
        assertEquals(u(1250.5), Money.parse("1,250.50", 2, true).orElseThrow());
        assertEquals(u(1500), Money.parse("1.5k", 2, true).orElseThrow());
        assertEquals(u(2_000_000), Money.parse("2m", 2, true).orElseThrow());
        assertEquals(u(0.13), Money.parse("0.125", 2, true).orElseThrow(), "rounded half-up to 2 decimals");
        assertTrue(Money.parse("1k", 2, false).isEmpty(), "suffixes can be turned off");
        for (String bad : List.of("-5", "0", "abc", "NaN", "1e5", "Infinity", "", "1..2", "99999999999999999999999")) {
            assertTrue(Money.parse(bad, 2, true).isEmpty(), bad);
        }
        CurrencyFormat f = new CurrencyFormat("$", false, 2);
        assertEquals("$1,250.50", f.format(u(1250.5)));
        assertEquals("1250.50", f.plain(u(1250.5)));
        assertEquals("1.250 €".replace(".", ","), new CurrencyFormat("€", true, 0).format(Money.fromDouble(1250, 0)).replace(".", ","));
        assertEquals(-1, Money.fromDouble(Double.NaN, 2));
        // The shipped max-balance fits (a too-large value used to be rejected and silently became "no limit").
        assertEquals(u(100_000_000_000L), plugin.settings().maxBalance());
        plugin.settingsFile().set("max-balance", 5e15);
        plugin.settingsFile().save();
        plugin.reload();
        assertEquals(Money.MAX_UNITS, plugin.settings().maxBalance(), "too-large values are capped");
    }

    // ---- ledger ----

    @Test
    void newAccountsGetTheStartingBalanceOnce() throws Exception {
        PlayerMock p = join("Alice");
        assertEquals(u(100), plugin.ledger().balance(p.getUniqueId()));
        plugin.ledger().ensure(p.getUniqueId(), "Alice");
        assertEquals(u(100), plugin.ledger().balance(p.getUniqueId()));
        assertTrue(plugin.isNexusActive(), "without Vault, NexusEconomy is the economy");
        assertEquals("NexusEconomy", core.economy().providerName());
    }

    @Test
    void transfersAreAllOrNothing() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        Ledger l = plugin.ledger();
        LedgerResult tooMuch = l.transfer(a.getUniqueId(), b.getUniqueId(), "Bob", u(150), 0, Ledger.Cause.NONE);
        assertFalse(tooMuch.success());
        assertEquals(LedgerResult.Reason.INSUFFICIENT_FUNDS, tooMuch.reason());
        assertEquals(u(100), l.balance(a.getUniqueId()));
        assertEquals(u(100), l.balance(b.getUniqueId()));

        LedgerResult ok = l.transfer(a.getUniqueId(), b.getUniqueId(), "Bob", u(40), u(4), Ledger.Cause.NONE);
        assertTrue(ok.success());
        assertEquals(u(60), l.balance(a.getUniqueId()));
        assertEquals(u(136), l.balance(b.getUniqueId()), "receiver gets amount minus tax");
        assertFalse(l.transfer(a.getUniqueId(), a.getUniqueId(), "Alice", u(1), 0, Ledger.Cause.NONE).success(), "no self-pay");
    }

    @Test
    void coreLedgerMovesSeveralAccountsAllOrNothing() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        var ledger = core.ledger();
        assertTrue(ledger.atomic());
        assertTrue(core.capabilities().has("ledger.atomic"));
        var A = new dev.nexus.core.ledger.LedgerService.Leg(a.getUniqueId(), -60);
        var B = new dev.nexus.core.ledger.LedgerService.Leg(b.getUniqueId(), 40);
        var C = new dev.nexus.core.ledger.LedgerService.Leg(c.getUniqueId(), 20);
        assertTrue(ledger.apply("split-1", "test split", List.of(A, B, C)).ok());
        assertEquals(u(40), plugin.ledger().balance(a.getUniqueId()));
        assertEquals(u(140), plugin.ledger().balance(b.getUniqueId()));
        assertEquals(u(120), plugin.ledger().balance(c.getUniqueId()));
        // same key again: nothing moves
        var again = ledger.apply("split-1", "test split", List.of(A, B, C));
        assertTrue(again.ok() && again.replayed());
        assertEquals(u(40), plugin.ledger().balance(a.getUniqueId()));
        // a shortage on one leg: nobody is changed, and the key can be used again
        var tooMuch = new dev.nexus.core.ledger.LedgerService.Leg(a.getUniqueId(), -500);
        var r = ledger.apply("split-2", "too much", List.of(tooMuch, B));
        assertFalse(r.ok());
        assertEquals(u(40), plugin.ledger().balance(a.getUniqueId()));
        assertEquals(u(140), plugin.ledger().balance(b.getUniqueId()), "the deposit leg was not applied");
        assertFalse(ledger.apply("split-2", "retry", List.of(tooMuch, B)).replayed());
    }

    @Test
    void balanceLimitIsEnforced() throws Exception {
        plugin.settingsFile().set("max-balance", 500);
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        assertEquals(LedgerResult.Reason.MAX_BALANCE,
                plugin.ledger().deposit(a.getUniqueId(), "Alice", u(450), TxType.DEPOSIT, Ledger.Cause.NONE).reason());
        plugin.ledger().deposit(b.getUniqueId(), "Bob", u(380), TxType.DEPOSIT, Ledger.Cause.NONE);
        LedgerResult r = plugin.ledger().transfer(a.getUniqueId(), b.getUniqueId(), "Bob", u(50), 0, Ledger.Cause.NONE);
        assertEquals(LedgerResult.Reason.MAX_BALANCE, r.reason());
        assertEquals(u(100), plugin.ledger().balance(a.getUniqueId()), "sender keeps the money when the receiver is full");
    }

    @Test
    void concurrentChangesNeverLoseOrCreateMoney() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        Ledger l = plugin.ledger();
        int threads = 8;
        int each = 500;
        CountDownLatch done = new CountDownLatch(threads);
        java.util.concurrent.atomic.AtomicLong net = new java.util.concurrent.atomic.AtomicLong();
        List<Thread> list = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            boolean forward = t % 2 == 0;
            Thread th = new Thread(() -> {
                for (int i = 0; i < each; i++) {
                    UUID from = forward ? a.getUniqueId() : b.getUniqueId();
                    UUID to = forward ? b.getUniqueId() : a.getUniqueId();
                    l.transfer(from, to, null, u(1), 0, Ledger.Cause.NONE);
                    if (l.deposit(from, null, u(1), TxType.DEPOSIT, Ledger.Cause.NONE).success()) {
                        net.addAndGet(u(1));
                    }
                    if (l.withdraw(from, u(1), TxType.WITHDRAW, Ledger.Cause.NONE).success()) {
                        net.addAndGet(-u(1));
                    }
                }
                done.countDown();
            });
            list.add(th);
            th.start();
        }
        assertTrue(done.await(30, TimeUnit.SECONDS));
        assertEquals(u(200) + net.get(), l.balance(a.getUniqueId()) + l.balance(b.getUniqueId()),
                "money only changes by the deposits and withdrawals that succeeded");
        assertTrue(l.balance(a.getUniqueId()) >= 0 && l.balance(b.getUniqueId()) >= 0);
    }

    @Test
    void balancesAndHistorySurviveARestart() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        plugin.ledger().transfer(a.getUniqueId(), b.getUniqueId(), "Bob", u(25), 0, Ledger.Cause.actor("Alice"));
        plugin.ledger().flush();
        assertFalse(plugin.ledger().hasPendingWrites());

        List<Account> stored = plugin.repository().loadAll();
        Ledger fresh = new Ledger(plugin, plugin.repository());
        fresh.configure(plugin.settings());
        fresh.load(stored);
        assertEquals(u(75), fresh.balance(a.getUniqueId()));
        assertEquals(u(125), fresh.balance(b.getUniqueId()));

        List<Transaction> history = plugin.repository().history(b.getUniqueId(), 0, 10).get(5, TimeUnit.SECONDS);
        assertEquals(TxType.PAY_RECEIVED, history.getFirst().type());
        assertEquals(u(25), history.getFirst().amount());
        assertEquals("Alice", history.getFirst().otherName());
        assertEquals(TxType.START, history.getLast().type());
    }

    @Test
    void otherNexusPluginsUseNexusEconomyThroughCore() throws Exception {
        PlayerMock a = join("Alice");
        assertTrue(core.economy().withdraw(a, 30).success());
        assertEquals(70.0, core.economy().getBalance(a), 0.0001);
        assertFalse(core.economy().withdraw(a, 1000).success());
        assertTrue(core.economy().deposit(a, 5.555).success());
        assertEquals(75.56, core.economy().getBalance(a), 0.0001, "rounded to the configured decimals");
        assertEquals("$75.56", core.economy().format(75.56));
    }

    // ---- commands ----

    @Test
    void payCommandMovesMoneyAndTellsBothPlayers() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        a.performCommand("pay Bob 30");
        assertTrue(drain(a).contains("Sent $30.00 to Bob"));
        assertTrue(drain(b).contains("You received $30.00 from Alice"));
        assertEquals(u(70), plugin.ledger().balance(a.getUniqueId()));
        assertEquals(u(130), plugin.ledger().balance(b.getUniqueId()));

        a.performCommand("pay Bob 5");
        assertTrue(drain(a).contains("Wait"), "cooldown between payments");
        a.performCommand("pay Alice 5");
        assertTrue(drain(a).contains("can't pay yourself"));
        a.performCommand("pay Bob -5");
        assertTrue(drain(a).contains("isn't a valid amount"));
        assertEquals(u(70), plugin.ledger().balance(a.getUniqueId()));
    }

    @Test
    void largePaymentsAskForConfirmationAndRecheckFunds() throws Exception {
        plugin.settingsFile().set("pay.confirm-above", 50);
        plugin.settingsFile().set("pay.cooldown-seconds", 0);
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        a.performCommand("pay Bob 60");
        ConfirmMenu confirm = assertInstanceOf(ConfirmMenu.class, holder(a));
        assertEquals(u(100), plugin.ledger().balance(a.getUniqueId()), "nothing moves before confirming");
        // Meanwhile Alice spends money elsewhere: the confirmation must not overdraw.
        plugin.ledger().withdraw(a.getUniqueId(), u(50), TxType.WITHDRAW, Ledger.Cause.NONE);
        confirm.confirm(a);
        assertTrue(drain(a).contains("You only have"));
        assertEquals(u(50), plugin.ledger().balance(a.getUniqueId()));
        assertEquals(u(100), plugin.ledger().balance(b.getUniqueId()));
        confirm.confirm(a);
        assertEquals(u(50), plugin.ledger().balance(a.getUniqueId()), "a confirm screen can only be used once");
    }

    @Test
    void taxIsTakenFromPaymentsUnlessBypassed() throws Exception {
        plugin.settingsFile().set("pay.tax-percent", 10);
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        a.performCommand("pay Bob 50");
        assertTrue(drain(a).contains("they received $45.00, tax $5.00"));
        assertEquals(u(50), plugin.ledger().balance(a.getUniqueId()));
        assertEquals(u(145), plugin.ledger().balance(b.getUniqueId()));
    }

    @Test
    void balanceBaltopAndAdminCommands() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        ConsoleCommandSenderMock console = server.getConsoleSender();
        server.dispatchCommand(console, "eco give Bob 900");
        assertTrue(drain(console).contains("Gave $900.00 to Bob"));
        assertTrue(drain(b).contains("changed by staff"));
        server.dispatchCommand(console, "eco take Alice 1000");
        assertTrue(drain(console).contains("not enough money"));
        server.dispatchCommand(console, "eco set Alice 0");
        assertEquals(0, plugin.ledger().balance(a.getUniqueId()));
        server.dispatchCommand(console, "eco reset Alice");
        assertEquals(u(100), plugin.ledger().balance(a.getUniqueId()));

        a.performCommand("balance");
        assertTrue(drain(a).contains("Balance: $100.00"));
        a.performCommand("bal Bob");
        assertTrue(drain(a).contains("Bob's balance: $1,000.00"));
        plugin.ledger().rebuildTop();
        a.performCommand("baltop");
        String top = drain(a);
        assertTrue(top.indexOf("Bob") < top.indexOf("Alice"), top);
        assertTrue(top.contains("your rank: 2"), top);

        a.performCommand("eco give Alice 1000");
        assertTrue(drain(a).contains("permission"), "players can't use admin commands");
        settle();
        List<dev.nexus.core.audit.AuditEntry> log = core.audit().recent(10, null).get(5, TimeUnit.SECONDS);
        assertTrue(log.stream().anyMatch(e -> e.action().equals("economy.give")), "admin actions go to the admin log");
    }

    @Test
    void historyCommandShowsTransactions() throws Exception {
        PlayerMock a = join("Alice");
        join("Bob");
        a.performCommand("pay Bob 12");
        drain(a);
        plugin.ledger().flush();
        a.performCommand("eco history 1");
        settle();
        String out = drain(a);
        assertTrue(out.contains("-$12.00") && out.contains("paid Bob"), out);
        assertTrue(out.contains("starting balance"), out);
    }

    @Test
    void largeTransactionsRaiseAnAlert() throws Exception {
        PlayerMock staff = join("Staff");
        staff.setOp(true);
        PlayerMock a = join("Alice");
        plugin.ledger().deposit(a.getUniqueId(), "Alice", u(2_000_000), TxType.DEPOSIT, Ledger.Cause.source("Test"));
        server.getScheduler().performTicks(1);
        assertTrue(drain(staff).contains("Alice received 2000000"));
    }

    // ---- menus ----

    @Test
    void payFromTheMenuWithAChatAmount() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        a.performCommand("eco");
        assertInstanceOf(EconomyMenu.class, holder(a));
        assertEquals(-1, slotNamed(a, "Manage accounts"), "staff button hidden for players");
        click(a, slotNamed(a, "Pay a player"));
        assertInstanceOf(PlayersMenu.class, holder(a));
        click(a, slotNamed(a, "Bob"));
        assertTrue(core.chatInput().submit(a, "20"));
        server.getScheduler().performTicks(1);
        assertEquals(u(80), plugin.ledger().balance(a.getUniqueId()));
        assertEquals(u(120), plugin.ledger().balance(b.getUniqueId()));
    }

    @Test
    void staffCanManageAnAccountFromTheMenu() throws Exception {
        PlayerMock staff = join("Staff");
        staff.setOp(true);
        PlayerMock a = join("Alice");
        staff.performCommand("eco");
        click(staff, slotNamed(staff, "Manage accounts"));
        click(staff, slotNamed(staff, "Alice"));
        click(staff, slotNamed(staff, "Give money"));
        assertTrue(core.chatInput().submit(staff, "1.5k"));
        server.getScheduler().performTicks(1);
        assertEquals(u(1600), plugin.ledger().balance(a.getUniqueId()));
    }

    // ---- import ----

    @Test
    void importsEssentialsBalancesWithoutOverwritingEarnedMoney() throws Exception {
        PlayerMock a = join("Alice");
        plugin.ledger().deposit(a.getUniqueId(), "Alice", u(5), TxType.DEPOSIT, Ledger.Cause.NONE); // earned: 105
        File userdata = new File(plugin.getDataFolder().getParentFile(), "Essentials/userdata");
        Files.createDirectories(userdata.toPath());
        UUID carol = UUID.randomUUID();
        Files.writeString(new File(userdata, carol + ".yml").toPath(), "money: '1234.5'\nlast-account-name: Carol\n");
        Files.writeString(new File(userdata, a.getUniqueId() + ".yml").toPath(), "money: '9999'\nlast-account-name: Alice\n");
        Files.writeString(new File(userdata, UUID.randomUUID() + ".yml").toPath(), "money: '50'\nnpc: true\n");
        Files.writeString(new File(userdata, "not-a-uuid.yml").toPath(), "money: '50'\n");

        List<Importer.Entry> read = Importer.readEssentials(userdata, 2);
        assertEquals(2, read.size());
        int[] counts = plugin.importer().apply(read, "EssentialsX", false);
        assertEquals(1, counts[0]);
        assertEquals(1, counts[1]);
        assertEquals(u(1234.5), plugin.ledger().balance(carol));
        assertEquals(u(105), plugin.ledger().balance(a.getUniqueId()), "existing balance kept without overwrite");
        plugin.importer().apply(read, "EssentialsX", true);
        assertEquals(u(9999), plugin.ledger().balance(a.getUniqueId()));
    }

    @Test
    void sharedModeKeepsMoneyWhenTwoServersChangeTheSameAccountAtOnce() throws Exception {
        PlayerMock a = join("Alice");
        java.util.UUID id = a.getUniqueId();
        plugin.ledger().set(id, "Alice", u(1000), TxType.ADMIN_SET, Ledger.Cause.NONE);
        plugin.ledger().flush();
        // "server two": its own ledger over the same database, both in shared mode
        Ledger one = plugin.ledger();
        Ledger two = new Ledger(plugin, plugin.repository());
        one.shared(true);
        two.shared(true);
        two.load(java.util.List.of(plugin.repository().loadOne(id)));
        one.deposit(id, "Alice", u(50), TxType.DEPOSIT, Ledger.Cause.NONE);
        assertTrue(two.withdraw(id, u(30), TxType.WITHDRAW, Ledger.Cause.NONE).success());
        one.flush();
        two.flush();
        assertEquals(u(1020), plugin.repository().loadOne(id).balance(), "both changes are in the database");
        one.refreshShared();
        two.refreshShared();
        assertEquals(u(1020), one.balance(id));
        assertEquals(u(1020), two.balance(id));
        // many interleaved changes
        for (int i = 0; i < 40; i++) {
            one.deposit(id, "Alice", u(3), TxType.DEPOSIT, Ledger.Cause.NONE);
            two.withdraw(id, u(2), TxType.WITHDRAW, Ledger.Cause.NONE);
            if (i % 7 == 0) {
                one.flush();
            }
            if (i % 5 == 0) {
                two.flush();
                one.refreshShared();
            }
        }
        one.flush();
        two.flush();
        one.refreshShared();
        two.refreshShared();
        long expected = u(1020) + 40 * u(3) - 40 * u(2);
        assertEquals(expected, plugin.repository().loadOne(id).balance());
        assertEquals(expected, one.balance(id));
        assertEquals(expected, two.balance(id));
    }

    @Test
    void sharedModeAdminSetReplacesTheStoredBalance() throws Exception {
        PlayerMock a = join("Alice");
        java.util.UUID id = a.getUniqueId();
        plugin.ledger().shared(true);
        plugin.ledger().deposit(id, "Alice", u(10), TxType.DEPOSIT, Ledger.Cause.NONE);
        plugin.ledger().flush();
        plugin.ledger().set(id, "Alice", u(5), TxType.ADMIN_SET, Ledger.Cause.NONE);
        plugin.ledger().flush();
        assertEquals(u(5), plugin.repository().loadOne(id).balance());
        assertEquals(u(5), plugin.ledger().balance(id));
    }
}
