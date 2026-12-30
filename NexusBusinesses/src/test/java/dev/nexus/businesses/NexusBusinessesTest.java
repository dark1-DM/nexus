package dev.nexus.businesses;

import dev.nexus.bank.BankService;
import dev.nexus.bank.NexusBank;
import dev.nexus.core.NexusCore;
import dev.nexus.core.event.DealCompletedEvent;
import dev.nexus.economy.NexusEconomy;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.*;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(180)
class NexusBusinessesTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy economy;
    private NexusBank bankPlugin;
    private BankService bank;
    private NexusBusinesses plugin;
    private BusinessService svc;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = MockBukkit.load(NexusEconomy.class);
        bankPlugin = MockBukkit.load(NexusBank.class);
        bank = bankPlugin.service();
        plugin = MockBukkit.load(NexusBusinesses.class);
        svc = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        // Let the recovery the plugin runs 40 ticks after start, and the load it then hands to the main thread, finish now.
        server.getScheduler().performTicks(41);
        server.getScheduler().waitAsyncTasksFinished();
        server.getScheduler().performTicks(1);
        bank.recover();
        svc.recover();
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
        for (int i = 0; i < 300 && !f.isDone(); i++) {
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
        return p;
    }

    private double wallet(PlayerMock p) {
        return core.economy().getBalance(p);
    }

    private long bankOf(UUID id) {
        return result(bank.balance(id));
    }

    /** Puts cents into the player's Bank balance (from their wallet). */
    private void bankDeposit(PlayerMock p, long cents) {
        assertEquals(BankService.Result.OK, result(bank.deposit(p, cents)));
    }

    private Business found(PlayerMock p, String name) {
        assertEquals(Result.CREATED, result(svc.create(p, name)));
        return svc.of(p.getUniqueId());
    }

    private void hire(Business b, PlayerMock owner, PlayerMock p, long salaryCents) {
        assertEquals(Result.OK, svc.invitePlayer(owner, p));
        assertEquals(Result.OK, svc.join(p, null));
        assertEquals(Result.OK, svc.setSalary(owner, p.getUniqueId(), salaryCents));
        settle();
    }

    private BankService.Reconciliation rec() {
        try {
            return bank.reconcile();
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ founding and staff

    @Test
    void foundingChargesTheFeeAndRulesApply() {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        assertEquals(4000.0, wallet(ann), 0.001, "fee paid from the wallet");
        assertEquals(ann.getUniqueId(), b.owner());
        assertEquals(Result.IN_BUSINESS, result(svc.create(ann, "Second")));
        PlayerMock ben = join("Ben", 5000);
        assertEquals(Result.NAME_TAKEN, result(svc.create(ben, "corner shop")));
        assertEquals(Result.INVALID_NAME, result(svc.create(ben, "x")));
        assertEquals(Result.INVALID_NAME, result(svc.create(ben, "bad<name>")));
        assertEquals(5000.0, wallet(ben), 0.001, "nothing charged for refused foundings");
        PlayerMock poor = join("Poor", 10);
        assertEquals(Result.NO_FUNDS, result(svc.create(poor, "Poor Co")));
        assertNull(svc.of(poor.getUniqueId()));
        assertEquals(10.0, wallet(poor), 0.001);
    }

    @Test
    void hiringFiringAndLeaving() {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 100);
        assertEquals(Result.NOT_HIRING, svc.join(cat, "Corner Shop"));
        assertEquals(Result.NOT_IN_BUSINESS, svc.invitePlayer(cat, ann));
        assertEquals(Result.OK, svc.setHiring(ann, true));
        assertEquals(Result.OK, svc.join(cat, "Corner Shop"), "open for applicants");
        assertEquals(Result.NO_PERMISSION, svc.setSalary(cat, cat.getUniqueId(), 100), "employees cannot set salaries");
        assertEquals(Result.OWNER_CANNOT_LEAVE, svc.leave(ann));
        assertEquals(Result.NO_PERMISSION, svc.fire(cat, ann.getUniqueId()));
        assertEquals(Result.OK, svc.leave(cat));
        assertNull(svc.of(cat.getUniqueId()));
        assertEquals(Result.OK, svc.setHiring(ann, false));
        assertEquals(Result.NOT_HIRING, svc.join(cat, "Corner Shop"));
        svc.invitePlayer(ann, cat);
        assertEquals(Result.OK, svc.join(cat, null));
        assertEquals(Result.OK, svc.fire(ann, cat.getUniqueId()));
        assertEquals(Result.NOT_AN_EMPLOYEE, svc.fire(ann, cat.getUniqueId()));
        assertEquals(Result.NOT_AN_EMPLOYEE, svc.setSalary(ann, cat.getUniqueId(), 100), "fired people have no salary");
        svc.invitePlayer(ann, cat);
        svc.join(cat, null);
        assertEquals(Result.SALARY_TOO_HIGH, svc.setSalary(ann, cat.getUniqueId(), 100000000));
    }

    // ------------------------------------------------------------------ the business account lives in the Bank

    @Test
    void fundingAndWithdrawingMoveBankMoney() {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 1000);
        svc.setHiring(ann, true);
        svc.join(cat, "Corner Shop");
        assertEquals(Result.NO_FUNDS, result(svc.fund(cat, 10000)), "the Bank balance is what counts, not the wallet");
        bankDeposit(cat, 50000);
        assertEquals(Result.OK, result(svc.fund(cat, 30000)));
        assertEquals(30000, bankOf(b.id()));
        assertEquals(20000, bankOf(cat.getUniqueId()));
        assertEquals(Result.NO_PERMISSION, result(svc.withdraw(cat, 100)), "only the owner takes money out");
        assertEquals(Result.NO_BUSINESS_FUNDS, result(svc.withdraw(ann, 99999999)));
        assertEquals(Result.OK, result(svc.withdraw(ann, 10000)));
        assertEquals(20000, bankOf(b.id()));
        assertEquals(10000, bankOf(ann.getUniqueId()));
        assertTrue(rec().clean(), rec().toString());
    }

    // ------------------------------------------------------------------ payroll

    private long period() {
        return svc.settings().payrollPeriodMillis();
    }

    @Test
    void payrollPaysOncePerPeriodEvenWhenManyServersRunIt() throws Exception {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 100);
        PlayerMock dan = join("Dan", 100);
        hire(b, ann, cat, 10000);
        hire(b, ann, dan, 25000);
        bankDeposit(ann, 200000);
        assertEquals(Result.OK, result(svc.fund(ann, 200000)));
        long now = System.currentTimeMillis();
        assertEquals(0, svc.runPayroll(now), "new employees are paid from the next period");
        long later = now + period();
        BusinessService other = new BusinessService(plugin, plugin.nexus(), new BusinessStore(plugin.nexus().database()), bank, svc.settings());
        other.load();
        java.util.concurrent.atomic.AtomicInteger paid = new java.util.concurrent.atomic.AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            BusinessService s = i % 2 == 0 ? svc : other;
            Thread th = new Thread(() -> paid.addAndGet(s.runPayroll(later)));
            threads.add(th);
            th.start();
        }
        for (Thread th : threads) {
            th.join();
        }
        settle();
        assertEquals(2, paid.get(), "two employees, one salary each, however many tried");
        assertEquals(10000, bankOf(cat.getUniqueId()));
        assertEquals(25000, bankOf(dan.getUniqueId()));
        assertEquals(200000 - 35000, bankOf(b.id()));
        assertEquals(0, svc.runPayroll(later), "nothing more in the same period");
        assertEquals(2, svc.runPayroll(later + period()), "the next period pays again");
        assertEquals(20000, bankOf(cat.getUniqueId()));
        assertEquals(200000 - 70000, bankOf(b.id()));
        assertTrue(rec().clean(), rec().toString());
        other.close();
    }

    @Test
    void anUnaffordableSalaryIsSkippedAndPaidLaterOnce() throws Exception {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 100);
        hire(b, ann, cat, 10000);
        long later = System.currentTimeMillis() + period();
        assertEquals(0, svc.runPayroll(later), "the account is empty: nothing paid");
        assertEquals(0, bankOf(cat.getUniqueId()));
        bankDeposit(ann, 15000);
        assertEquals(Result.OK, result(svc.fund(ann, 15000)));
        assertEquals(1, svc.runPayroll(later), "paid as soon as there is money");
        assertEquals(10000, bankOf(cat.getUniqueId()));
        assertEquals(0, svc.runPayroll(later));
        assertEquals(5000, bankOf(b.id()));
        assertTrue(rec().clean(), rec().toString());
    }

    @Test
    void aFiredEmployeeIsNotPaid() throws Exception {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 100);
        hire(b, ann, cat, 10000);
        bankDeposit(ann, 50000);
        result(svc.fund(ann, 50000));
        assertEquals(Result.OK, svc.fire(ann, cat.getUniqueId()));
        settle();
        assertTrue(b.employees().isEmpty() || !b.employees().containsKey(cat.getUniqueId()), "cat is no longer an employee: " + b.employees().keySet());
        int paid = svc.runPayroll(System.currentTimeMillis() + period());
        assertEquals(0, paid, "payroll paid " + paid + ", employees " + b.employees().values() + ", cat's bank " + bankOf(cat.getUniqueId()));
        assertEquals(0, bankOf(cat.getUniqueId()));
    }

    @Test
    void aReloadDoesNotBringBackSomeoneFiredBeforeTheirRowWasDeleted() throws Exception {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 100);
        hire(b, ann, cat, 10000);
        assertEquals(Result.OK, svc.fire(ann, cat.getUniqueId()));
        svc.load(); // the DELETE of the firing may still be queued here
        settle();
        assertFalse(b.employees().containsKey(cat.getUniqueId()), "a reload brought the fired employee back");
        assertNull(svc.of(cat.getUniqueId()));
    }

    // ------------------------------------------------------------------ closing, restart, sales

    @Test
    void closingPaysTheAccountToTheOwnerAndFreesEveryone() {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 5000);
        hire(b, ann, cat, 100);
        bankDeposit(ann, 70000);
        result(svc.fund(ann, 70000));
        assertEquals(Result.NO_PERMISSION, result(svc.disband(cat)));
        assertEquals(Result.OK, result(svc.disband(ann)));
        settle();
        assertEquals(70000, bankOf(ann.getUniqueId()), "the account came back to the owner");
        assertEquals(0, bankOf(b.id()));
        assertNull(svc.of(ann.getUniqueId()));
        assertNull(svc.of(cat.getUniqueId()));
        assertTrue(svc.all().isEmpty());
        assertTrue(rec().clean(), rec().toString());
        assertEquals(Result.CREATED, result(svc.create(cat, "Fresh Start")), "employees are free to found their own");
    }

    @Test
    void businessesAreRestoredFromTheDatabase() throws Exception {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 100);
        hire(b, ann, cat, 12345);
        svc.setHiring(ann, true);
        settle();
        settle();
        BusinessService fresh = new BusinessService(plugin, plugin.nexus(), svc.store(), bank, svc.settings());
        fresh.recover();
        Business back = fresh.byName("Corner Shop");
        assertNotNull(back);
        assertEquals(12345, back.employees().get(cat.getUniqueId()).salaryCents());
        assertTrue(back.hiring());
        assertSame(back, fresh.of(cat.getUniqueId()));
        fresh.close();
    }

    @Test
    void salesByMembersCountTowardsTurnover() {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 100);
        hire(b, ann, cat, 0);
        PlayerMock out = join("Out", 100);
        server.getPluginManager().callEvent(new DealCompletedEvent(ann.getUniqueId(), UUID.randomUUID(), "playershops", 5000));
        server.getPluginManager().callEvent(new DealCompletedEvent(cat.getUniqueId(), UUID.randomUUID(), "auction", 2500));
        server.getPluginManager().callEvent(new DealCompletedEvent(out.getUniqueId(), UUID.randomUUID(), "auction", 9999));
        assertEquals(7500, b.turnoverCents(), "owner and employee sales count, strangers do not");
        settle();
        settle();
        BusinessService fresh = new BusinessService(plugin, plugin.nexus(), svc.store(), bank, svc.settings());
        fresh.recover();
        assertEquals(7500, fresh.byName("Corner Shop").turnoverCents());
        fresh.close();
    }

    @Test
    void businessDataIsOnlyReloadedOnTheMainThread() {
        var offThread = CompletableFuture.runAsync(() -> {
            try {
                svc.load();
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException(e);
            }
        });
        var refused = assertThrows(java.util.concurrent.ExecutionException.class, offThread::get);
        assertInstanceOf(IllegalStateException.class, refused.getCause());
    }

    @Test
    void theStartUpTaskLoadsTheBusinesses() throws InterruptedException {
        PlayerMock ann = join("Ann", 5000);
        found(ann, "Corner Shop");
        server.getPluginManager().disablePlugin(plugin);
        plugin = MockBukkit.load(NexusBusinesses.class);
        svc = plugin.service();
        assertFalse(svc.ready(), "nothing is loaded yet");
        for (int i = 0; i < 300 && !svc.ready(); i++) {
            server.getScheduler().performTicks(1);
            Thread.sleep(5);
        }
        assertTrue(svc.ready(), "the start-up task did not finish");
        assertNotNull(svc.byName("Corner Shop"));
    }

    @Test
    void nothingCanBeFoundedBeforeTheBusinessesAreLoaded() {
        PlayerMock ann = join("Ann", 5000);
        server.getPluginManager().disablePlugin(plugin);
        plugin = MockBukkit.load(NexusBusinesses.class);
        svc = plugin.service();
        var s = svc.settings();
        svc.update(new BusinessSettings(0, s.maxEmployees(), s.payrollPeriodMillis(), s.maxSalaryCents(), s.minName(), s.maxName(), s.inviteMillis(), s.requireAtomic()));
        assertEquals(Result.LOADING, result(svc.create(ann, "Too Soon")), "a free founding must wait too");
    }

    // ------------------------------------------------------------------ menus

    private String title(PlayerMock p) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(p.getOpenInventory().title());
    }

    private int slotOf(PlayerMock p, Material m) {
        var inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) != null && inv.getItem(i).getType() == m) {
                return i;
            }
        }
        return -1;
    }

    private int slotNamed(PlayerMock p, String text) {
        var inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            var it = inv.getItem(i);
            if (it != null && it.getItemMeta() != null && it.getItemMeta().displayName() != null
                    && net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName()).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    private void click(PlayerMock p, int slot) {
        assertTrue(slot >= 0, "button exists");
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        settle();
    }

    @Test
    void ownerAndEmployeeSeeDifferentButtons() {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 100);
        hire(b, ann, cat, 100);
        ann.performCommand("business");
        settle();
        assertTrue(title(ann).contains("BUSINESS"), title(ann));
        assertTrue(slotNamed(ann, "Close the business") >= 0);
        assertTrue(slotNamed(ann, "Hiring") >= 0);
        assertTrue(slotNamed(ann, "Leave the business") < 0, "the owner cannot leave");
        cat.performCommand("business");
        settle();
        assertTrue(slotNamed(cat, "Close the business") < 0);
        assertTrue(slotNamed(cat, "Hiring") < 0);
        assertTrue(slotNamed(cat, "Leave the business") >= 0);
    }

    @Test
    void theMenuFlowFiringAndFunding() {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 100);
        hire(b, ann, cat, 100);
        bankDeposit(ann, 50000);
        ann.performCommand("business");
        settle();
        click(ann, slotNamed(ann, "Business account"));
        assertTrue(title(ann).contains("ACCOUNT"), title(ann));
        click(ann, slotNamed(ann, "Put in 100"));
        for (int i = 0; i < 100 && bankOf(b.id()) == 0; i++) {
            settle();
        }
        assertEquals(10000, bankOf(b.id()), "first quick button puts in 100");
        assertTrue(slotNamed(ann, "Take out 100") >= 0, "the owner can take out");
        // back to the hub, then employees
        click(ann, 3 * 9 + 4);
        assertTrue(title(ann).contains("BUSINESS"), title(ann));
        click(ann, slotNamed(ann, "Employees"));
        assertTrue(title(ann).contains("BUSINESS › Employees"), title(ann));
        var inv = ann.getOpenInventory().getTopInventory();
        int catSlot = -1;
        for (int i = 0; i < inv.getSize(); i++) {
            var it = inv.getItem(i);
            if (it != null && it.getType() == Material.PLAYER_HEAD && net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName()).contains("Cat")) {
                catSlot = i;
            }
        }
        click(ann, catSlot);
        assertTrue(title(ann).contains("EMPLOYEE"), title(ann));
        click(ann, slotNamed(ann, "Fire"));
        assertInstanceOf(dev.nexus.menus.ConfirmMenu.class, ann.getOpenInventory().getTopInventory().getHolder());
        click(ann, slotOf(ann, Material.RED_STAINED_GLASS_PANE));
        assertNotNull(svc.of(cat.getUniqueId()), "cancel keeps the employee");
        assertTrue(title(ann).contains("EMPLOYEE"), "cancel returns to the employee: " + title(ann));
        click(ann, slotNamed(ann, "Fire"));
        click(ann, slotOf(ann, Material.LIME_STAINED_GLASS_PANE));
        assertNull(svc.of(cat.getUniqueId()), "fired after confirming");
    }

    @Test
    void anEmployeeCannotOpenTheOwnerButtons() {
        PlayerMock ann = join("Ann", 5000);
        Business b = found(ann, "Corner Shop");
        PlayerMock cat = join("Cat", 100);
        hire(b, ann, cat, 100);
        cat.performCommand("business");
        settle();
        click(cat, slotNamed(cat, "Employees"));
        var inv = cat.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) != null && inv.getItem(i).getType() == Material.PLAYER_HEAD) {
                cat.simulateInventoryClick(cat.getOpenInventory(), ClickType.LEFT, i);
            }
        }
        settle();
        assertTrue(title(cat).contains("BUSINESS › Employees"), "heads are not clickable for employees: " + title(cat));
        assertNotNull(svc.of(cat.getUniqueId()));
    }

    @Test
    void menuClicksCanNeverMoveOrStealItems() {
        PlayerMock ann = join("Ann", 5000);
        found(ann, "Corner Shop");
        ann.getInventory().addItem(new ItemStack(Material.DIAMOND, 3));
        ClickType[] types = {ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT, ClickType.DOUBLE_CLICK, ClickType.NUMBER_KEY, ClickType.DROP, ClickType.CONTROL_DROP, ClickType.MIDDLE, ClickType.RIGHT};
        for (String sub : new String[]{"business", "business list"}) {
            ann.performCommand(sub);
            settle();
            for (ClickType t : types) {
                for (int slot : new int[]{0, 4, 10, 12, 20, 29, 36, 44, 45, 49, 53}) {
                    if (ann.getOpenInventory().getTopInventory().getSize() > slot) {
                        ann.simulateInventoryClick(ann.getOpenInventory(), t, slot);
                    }
                }
                if (ann.getOpenInventory().getTopInventory().getHolder(false) == null) {
                    ann.performCommand(sub);
                    settle();
                }
            }
        }
        int diamonds = Arrays.stream(ann.getInventory().getContents()).filter(Objects::nonNull).filter(i -> i.getType() == Material.DIAMOND).mapToInt(ItemStack::getAmount).sum();
        assertEquals(3, diamonds, "own items untouched");
        for (var item : ann.getInventory().getContents()) {
            if (item != null) {
                assertEquals(Material.DIAMOND, item.getType(), "no menu item reaches the inventory: " + item.getType());
            }
        }
        assertEquals(1, svc.all().size(), "no click founded, closed or fired anything");
        assertEquals(4000.0, wallet(ann), 0.001, "no click spent money");
    }
}
