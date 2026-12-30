package dev.nexus.economy;

import dev.nexus.core.NexusCore;
import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.ledger.LedgerService;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.ledger.MoneyJournal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A balance save that fails must never be reported to the money journal as durable. */
class FailedSaveTest {

    private ServerMock server;
    private NexusEconomy plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusEconomy.class);
        server.getScheduler().performTicks(1);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void anUnsavedMoveLeavesTheIntentOpenAndUnknown() throws Exception {
        DatabaseService db = plugin.nexus().database();
        LedgerService ledger = plugin.nexus().ledger();
        MoneyJournal journal = plugin.nexus().journal();
        List<String> committed = new ArrayList<>();
        List<String> rolledBack = new ArrayList<>();
        journal.register("test", "move", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry entry) {
                committed.add(entry.key());
            }

            @Override
            public void rollback(MoneyJournal.Entry entry) {
                rolledBack.add(entry.key());
            }
        });
        plugin.ledger().flush();
        db.update("CREATE TRIGGER fail_save BEFORE INSERT ON " + db.table("economy_transactions")
                + " BEGIN SELECT RAISE(ABORT, 'disk full'); END");

        MoneyJournal.Outcome out = journal.runNow("test", "move", "", "test", List.of(new Leg(UUID.randomUUID(), 5.0)));

        assertFalse(out.ok());
        assertThrows(IllegalStateException.class, ledger::sync);
        String key = journal.open("test").getFirst().key();
        assertNull(ledger.applied(key), "stored or not cannot be told while the write is pending");
        journal.recover("test");
        assertEquals(1, journal.open("test").size(), "the intent stays open");
        assertTrue(committed.isEmpty());
        assertTrue(rolledBack.isEmpty());

        db.update("DROP TRIGGER fail_save");
        assertEquals(1, journal.recover("test"));
        assertEquals(List.of(key), committed);
        assertTrue(rolledBack.isEmpty());
        assertTrue(journal.open("test").isEmpty());
    }
}
