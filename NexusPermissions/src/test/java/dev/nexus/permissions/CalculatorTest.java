package dev.nexus.permissions;

import dev.nexus.permissions.model.Calculator;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.model.User;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalculatorTest {

    private final Map<String, Group> groups = new HashMap<>();
    private static final long NOW = 1_000_000L;

    private void group(String name, int weight, PermNode... nodes) {
        groups.put(name, new Group(name, weight, null, List.of(nodes)));
    }

    private static User user(PermNode... nodes) {
        return new User(UUID.randomUUID(), "Steve", null, List.of(nodes));
    }

    private Calculator.Result in(User u, String server, String world, String... known) {
        return Calculator.calculate(u, groups::get, "default", server, world, NOW, List.of(known));
    }

    private Calculator.Result calc(User u, String... known) {
        return in(u, "lobby", "world", known);
    }

    @Test
    void playerWithoutGroupsIsInTheDefaultGroup() {
        group("default", 0, PermNode.of("essentials.spawn", true));
        Calculator.Result r = calc(user());
        assertEquals(List.of("default"), r.groups());
        assertEquals("default", r.primaryGroup());
        assertTrue(r.value("essentials.spawn"));
        assertTrue(r.value("group.default"));
    }

    @Test
    void heavierGroupWinsAndPlayerNodesBeatGroups() {
        group("default", 0, PermNode.of("a.b", true), PermNode.of("c", true));
        group("vip", 10, PermNode.parent("default"), PermNode.of("a.b", false));
        Calculator.Result r = calc(user(PermNode.parent("vip")));
        assertFalse(r.value("a.b"));
        assertTrue(r.value("c"));
        assertEquals(List.of("vip", "default"), r.groups());
        assertEquals("vip", r.primaryGroup());

        Calculator.Result own = calc(user(PermNode.parent("vip"), PermNode.of("a.b", true)));
        assertTrue(own.value("a.b"));
    }

    @Test
    void weightDecidesEvenWhenTheLighterGroupIsNearer() {
        group("default", 0);
        group("admin", 100, PermNode.of("x", true));
        group("mod", 50, PermNode.parent("admin"), PermNode.of("x", false));
        // The player is only directly in mod, but admin (inherited) has a higher weight.
        assertTrue(calc(user(PermNode.parent("mod"))).value("x"));
    }

    @Test
    void inheritanceLoopsDoNotHang() {
        group("default", 0);
        group("a", 1, PermNode.parent("b"), PermNode.of("from.a", true));
        group("b", 2, PermNode.parent("a"), PermNode.of("from.b", true));
        Calculator.Result r = calc(user(PermNode.parent("a")));
        assertTrue(r.value("from.a"));
        assertTrue(r.value("from.b"));
        assertEquals(2, r.groups().size());
    }

    @Test
    void moreSpecificContextWinsWithinOneHolder() {
        group("default", 0);
        User u = user(PermNode.of("fly", true),
                PermNode.of("fly", false).withContext(PermNode.GLOBAL, "world_nether"),
                PermNode.of("fly", true).withContext("survival", "world_nether"));
        assertTrue(in(u, "lobby", "world").value("fly"));
        assertFalse(in(u, "lobby", "world_nether").value("fly"));
        assertTrue(in(u, "survival", "world_nether").value("fly"));
    }

    @Test
    void nodesForAnotherServerOrWorldDontApply() {
        group("default", 0);
        group("builder", 5, PermNode.of("worldedit.*", true));
        User u = user(PermNode.parent("builder").withContext("creative", PermNode.GLOBAL));
        assertEquals(List.of("default"), in(u, "lobby", "world").groups());
        assertEquals(List.of("builder"), in(u, "creative", "world").groups());
    }

    @Test
    void explicitBeatsWildcardAndLongestWildcardWins() {
        group("default", 0, PermNode.of("*", true), PermNode.of("shop.admin.*", false), PermNode.of("shop.admin.view", true));
        Calculator.Result r = calc(user(), "shop.buy", "shop.admin.edit", "shop.admin.view", "other.thing");
        assertTrue(r.value("shop.buy"));
        assertTrue(r.value("other.thing"));
        assertFalse(r.value("shop.admin.edit"));
        assertTrue(r.value("shop.admin.view"));
        assertNull(r.value("never.declared"), "wildcards only cover known permissions");
    }

    @Test
    void temporaryNodesExpire() {
        group("default", 0);
        group("vip", 10, PermNode.of("vip.kit", true));
        User u = user(PermNode.parent("vip").withExpiry(NOW + 5000), PermNode.of("old", true).withExpiry(NOW - 1));
        Calculator.Result r = calc(u);
        assertTrue(r.value("vip.kit"));
        assertNull(r.value("old"));
        assertEquals(NOW + 5000, r.nextExpiry());
        Calculator.Result later = Calculator.calculate(u, groups::get, "default", "lobby", "world", NOW + 6000, List.of());
        assertNull(later.value("vip.kit"));
        assertEquals(List.of("default"), later.groups());
    }

    @Test
    void highestPriorityPrefixAndFirstMetaWin() {
        group("default", 0, PermNode.prefix(1, "&7[Member]"), PermNode.meta("homes", "2"));
        group("vip", 10, PermNode.parent("default"), PermNode.prefix(10, "&a[VIP]"), PermNode.meta("homes", "5"),
                PermNode.suffix(10, " ✦"));
        Calculator.Result r = calc(user(PermNode.parent("vip")));
        assertEquals("&a[VIP]", r.prefix());
        assertEquals(" ✦", r.suffix());
        assertEquals("5", r.meta().get("homes"));
        Calculator.Result own = calc(user(PermNode.parent("vip"), PermNode.prefix(100, "<red>[Owner]")));
        assertEquals("<red>[Owner]", own.prefix(), "prefix text keeps its case");
    }

    @Test
    void negatedParentRemovesTheGroupInThatContext() {
        group("default", 0);
        group("pvp", 1, PermNode.of("pvp.fight", true));
        User u = user(PermNode.parent("pvp"), PermNode.parent("pvp").withValue(false).withContext(PermNode.GLOBAL, "spawn"));
        assertTrue(in(u, "lobby", "world").value("pvp.fight"));
        assertNull(in(u, "lobby", "spawn").value("pvp.fight"));
    }

    @Test
    void storedPrimaryGroupIsUsedWhenThePlayerIsInIt() {
        group("default", 0);
        group("vip", 10);
        group("builder", 5);
        User u = new User(UUID.randomUUID(), "Alex", "builder", new ArrayList<>(List.of(PermNode.parent("vip"), PermNode.parent("builder"))));
        assertEquals("builder", calc(u).primaryGroup());
        User other = new User(u.uuid(), "Alex", "admin", u.nodes());
        assertEquals("vip", calc(other).primaryGroup());
    }
}
