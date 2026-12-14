package dev.nexus.dungeons;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static dev.nexus.dungeons.DungeonDefinition.LockoutType.*;
import static org.junit.jupiter.api.Assertions.*;

class LockoutWindowTest {

    private static long at(String iso) {
        return Instant.parse(iso).toEpochMilli();
    }

    @Test
    void dailyWindowsChangeAtUtcMidnight() {
        assertEquals(LockoutWindow.key(DAILY, at("2026-12-14T00:00:00Z")), LockoutWindow.key(DAILY, at("2026-12-14T23:59:59Z")));
        assertNotEquals(LockoutWindow.key(DAILY, at("2026-12-14T23:59:59Z")), LockoutWindow.key(DAILY, at("2026-12-15T00:00:00Z")));
        assertEquals(at("2026-12-15T00:00:00Z"), LockoutWindow.end(DAILY, at("2026-12-14T08:30:00Z")));
    }

    @Test
    void weeklyWindowsStartOnMonday() {
        // 2026-12-14 is a Monday
        assertNotEquals(LockoutWindow.key(WEEKLY, at("2026-12-13T23:59:59Z")), LockoutWindow.key(WEEKLY, at("2026-12-14T00:00:00Z")));
        assertEquals(LockoutWindow.key(WEEKLY, at("2026-12-14T00:00:00Z")), LockoutWindow.key(WEEKLY, at("2026-12-20T23:59:59Z")));
        assertNotEquals(LockoutWindow.key(WEEKLY, at("2026-12-20T23:59:59Z")), LockoutWindow.key(WEEKLY, at("2026-12-21T00:00:00Z")));
        assertEquals(at("2026-12-21T00:00:00Z"), LockoutWindow.end(WEEKLY, at("2026-12-16T12:00:00Z")));
    }

    @Test
    void noLockoutHasNoWindow() {
        assertEquals("", LockoutWindow.key(NONE, 12345));
    }
}
