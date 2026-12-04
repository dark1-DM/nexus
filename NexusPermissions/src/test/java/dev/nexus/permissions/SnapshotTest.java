package dev.nexus.permissions;

import dev.nexus.permissions.io.Snapshot;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.model.Track;
import dev.nexus.permissions.model.User;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnapshotTest {

    // Shape of a LuckPerms "/lp export" file (written by hand for this test, not copied from LuckPerms).
    static final String LUCKPERMS = """
            {
              "metadata": {"generatedBy": "someone", "generatedAt": "2026-12-04"},
              "groups": {
                "default": {"nodes": [
                  {"type": "permission", "key": "essentials.spawn", "value": true},
                  {"type": "prefix", "key": "prefix.1.&7[Member] ", "value": true}
                ]},
                "VIP": {"nodes": [
                  {"type": "weight", "key": "weight.20", "value": true},
                  {"type": "display_name", "key": "displayname.Very Important", "value": true},
                  {"type": "inheritance", "key": "group.default", "value": true},
                  {"type": "permission", "key": "essentials.fly", "value": true, "context": {"server": "survival", "world": ["world", "world_nether"]}},
                  {"type": "permission", "key": "kits.vip", "value": true, "context": {"gamemode": "survival"}},
                  {"type": "meta", "key": "meta.homes.5", "value": true}
                ]}
              },
              "users": {
                "11111111-2222-3333-4444-555555555555": {"username": "Steve", "primaryGroup": "vip", "nodes": [
                  {"type": "inheritance", "key": "group.vip", "value": true, "expiry": 4102444800},
                  {"type": "permission", "key": "old.thing", "value": true, "expiry": 1000}
                ]},
                "not-a-uuid": {"username": "Bad", "nodes": []}
              },
              "tracks": {"staff": {"groups": ["default", "VIP"]}}
            }
            """;

    @Test
    void readsALuckPermsExport() {
        Snapshot s = Snapshot.parse(LUCKPERMS);
        assertEquals("LuckPerms", s.source);
        Group vip = s.groups.get("vip");
        assertEquals(20, vip.weight());
        assertEquals("Very Important", vip.displayName());
        assertTrue(vip.nodes().contains(PermNode.parent("default")));
        // One node per world in the context list
        assertEquals(2, vip.nodes().stream().filter(n -> n.key().equals("essentials.fly")).count());
        assertTrue(vip.nodes().contains(PermNode.of("essentials.fly", true).withContext("survival", "world_nether")));
        assertFalse(vip.nodes().stream().anyMatch(n -> n.key().equals("kits.vip")), "gamemode context is skipped");
        assertTrue(vip.nodes().stream().anyMatch(n -> n.isMeta() && n.metaKey().equals("homes") && n.metaValue().equals("5")));
        assertEquals("prefix.1.&7[Member] ", s.groups.get("default").nodes().get(1).key());

        User steve = s.users.get(UUID.fromString("11111111-2222-3333-4444-555555555555"));
        assertEquals("Steve", steve.name());
        assertEquals("vip", steve.primaryGroup());
        assertEquals(1, steve.nodes().size(), "the long-expired node is skipped");
        assertEquals(4102444800000L, steve.nodes().getFirst().expiry(), "seconds become milliseconds");

        assertEquals(List.of("default", "vip"), s.tracks.get("staff").groups());
        assertEquals(3, s.skipped.size(), s.skipped.toString()); // gamemode node, expired node, bad uuid
    }

    @Test
    void ownExportRoundTrips() {
        Snapshot s = new Snapshot();
        UUID id = UUID.randomUUID();
        s.groups.put("admin", new Group("admin", 100, "<red>Admin", List.of(PermNode.of("*", true),
                PermNode.prefix(100, "<red>[Admin] "), PermNode.of("fly", false).withContext("lobby", "world").withExpiry(99999999999999L))));
        s.users.put(id, new User(id, "Alex", "admin", List.of(PermNode.parent("admin"))));
        s.tracks.put("staff", new Track("staff", List.of("mod", "admin")));
        Snapshot back = Snapshot.parse(s.toJson());
        assertEquals("nexus-permissions", back.source);
        assertEquals(s.groups, back.groups);
        assertEquals(s.users, back.users);
        assertEquals(s.tracks, back.tracks);
        assertTrue(back.skipped.isEmpty());
        assertEquals(4, back.nodeCount());
    }

    @Test
    void rejectsOtherFiles() {
        assertThrows(IllegalArgumentException.class, () -> Snapshot.parse("not json {"));
        assertThrows(IllegalArgumentException.class, () -> Snapshot.parse("[1,2]"));
        assertThrows(IllegalArgumentException.class, () -> Snapshot.parse("{\"hello\": 1}"));
    }
}
