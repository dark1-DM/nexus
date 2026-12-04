package dev.nexus.permissions;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.DatabaseSettings;
import dev.nexus.core.database.DatabaseType;
import dev.nexus.core.util.NexusLogger;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.model.Track;
import dev.nexus.permissions.model.User;
import dev.nexus.permissions.storage.PermissionStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Two "servers" (two connection pools and stores) on one real MySQL/MariaDB database, when {@code NEXUS_TEST_MYSQL}
 * is set to {@code host:port/database:user:password}. Every test drops its tables (prefix {@code pt_}).
 */
class MysqlStoreTest {

    @TempDir
    File dir;
    DatabaseService a;
    DatabaseService b;
    NexusLogger logger = new NexusLogger(Logger.getLogger("test"), false);

    static DatabaseSettings settings() {
        String spec = System.getenv("NEXUS_TEST_MYSQL");
        assumeTrue(spec != null && !spec.isBlank(), "NEXUS_TEST_MYSQL not set");
        String[] p = spec.split(":");
        String[] portDb = p[1].split("/");
        return new DatabaseSettings(DatabaseType.MYSQL, "pt_", "", p[0], Integer.parseInt(portDb[0]), portDb[1], p[2],
                p.length > 3 ? p[3] : "", "useSSL=false&allowPublicKeyRetrieval=true", 4, 5000, 60000);
    }

    @BeforeEach
    void open() throws Exception {
        a = new DatabaseService(settings(), new File(dir, "a"), logger);
        drop(a);
        a = new DatabaseService(settings(), new File(dir, "a"), logger);
        b = new DatabaseService(settings(), new File(dir, "b"), logger);
    }

    @AfterEach
    void close() throws Exception {
        if (a != null) {
            drop(a);
        }
    }

    private void drop(DatabaseService db) throws Exception {
        db.run(c -> {
            List<String> tables = new java.util.ArrayList<>();
            try (var rs = c.getMetaData().getTables(c.getCatalog(), null, "pt\\_%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    tables.add(rs.getString("TABLE_NAME"));
                }
            }
            for (String t : tables) {
                try (Statement st = c.createStatement()) {
                    st.execute("DROP TABLE `" + t + "`");
                }
            }
        });
        db.close();
        if (b != null && db != b) {
            b.close();
        }
    }

    @Test
    void twoServersShareDataAndSeeEachOthersChanges() throws Exception {
        PermissionStore one = new PermissionStore(a);
        PermissionStore two = new PermissionStore(b); // second server: migration already done, must not fail
        long start = b.query(two::latestChange);

        UUID steve = UUID.randomUUID();
        a.transaction(c -> {
            one.saveGroup(c, new Group("vip", 10, "VIP", List.of()));
            one.setNode(c, PermissionStore.GROUP, "vip", PermNode.prefix(10, "&a[VIP] "));
            one.setNode(c, PermissionStore.GROUP, "vip", PermNode.of("fly", true).withContext("survival", "world"));
            one.saveUser(c, new User(steve, "Steve", null, List.of()));
            one.setNode(c, PermissionStore.USER, steve.toString(), PermNode.parent("vip").withExpiry(Long.MAX_VALUE / 2));
            one.saveTrack(c, new Track("staff", List.of("default", "vip")));
            one.logChange(c, PermissionStore.GROUP, "vip", "server-a");
            one.logChange(c, PermissionStore.USER, steve.toString(), "server-a");
            return null;
        });

        var changes = b.query(c -> two.changesAfter(c, start, 500));
        assertEquals(2, changes.size());
        assertEquals("server-a", changes.getFirst().instance());
        assertEquals(PermissionStore.GROUP, changes.getFirst().kind());

        Group vip = b.query(c -> two.loadGroup(c, "vip")).orElseThrow();
        assertEquals(10, vip.weight());
        assertTrue(vip.nodes().contains(PermNode.prefix(10, "&a[VIP] ")), "prefix text and trailing space survive MySQL");
        assertTrue(vip.nodes().contains(PermNode.of("fly", true).withContext("survival", "world")));
        User u = b.query(c -> two.loadUser(c, steve)).orElseThrow();
        assertEquals(List.of(PermNode.parent("vip").withExpiry(Long.MAX_VALUE / 2)), u.nodes());
        assertEquals(steve, b.query(c -> two.findUser(c, "steve")).orElseThrow());
        assertEquals(List.of("default", "vip"), b.query(two::loadTracks).get("staff").groups());
        assertEquals(List.of(steve.toString()), b.query(c -> two.membersOf(c, "vip")));
        assertEquals(1, b.query(two::loadUsers).size());

        // Setting the same slot replaces; deleting a group removes the parent nodes pointing at it.
        b.transaction(c -> {
            two.setNode(c, PermissionStore.GROUP, "vip", PermNode.of("fly", false).withContext("survival", "world"));
            two.deleteGroup(c, "vip");
            two.logChange(c, PermissionStore.ALL, "*", "server-b");
            return null;
        });
        assertTrue(a.query(c -> one.loadGroup(c, "vip")).isEmpty());
        assertTrue(a.query(c -> one.loadUser(c, steve)).orElseThrow().nodes().isEmpty());
        assertEquals(PermissionStore.ALL, a.query(c -> one.changesAfter(c, start, 500)).getLast().kind());
    }

    @Test
    void expiredNodesArePurged() throws Exception {
        PermissionStore store = new PermissionStore(a);
        a.transaction(c -> {
            store.setNode(c, PermissionStore.USER, "u1", PermNode.of("old", true).withExpiry(1000));
            store.setNode(c, PermissionStore.GROUP, "g1", PermNode.of("keep", true));
            return null;
        });
        assertEquals(List.of("u:u1"), a.query(c -> store.purgeExpired(c, 5000)));
        assertEquals(List.of("keep"), a.query(store::allKeys));
    }
}
