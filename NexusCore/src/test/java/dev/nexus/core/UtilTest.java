package dev.nexus.core;

import dev.nexus.core.database.DatabaseType;
import dev.nexus.core.util.CooldownService;
import dev.nexus.core.util.SoundUtil;
import dev.nexus.core.util.TimeFormatter;
import net.kyori.adventure.sound.Sound;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UtilTest {

    @Test
    void formatsDurations() {
        TimeFormatter tf = new TimeFormatter();
        assertEquals("now", tf.formatSeconds(0));
        assertEquals("45s", tf.formatSeconds(45));
        assertEquals("1h 1m 1s", tf.formatSeconds(3661));
        assertEquals("1w 1d", tf.formatSeconds(8 * 86_400));
        assertEquals("1s", tf.formatMillis(1));
    }

    @Test
    void parsesDurations() {
        assertEquals(90, TimeFormatter.parseSeconds("90"));
        assertEquals(5400, TimeFormatter.parseSeconds("1h30m"));
        assertEquals(2 * 86_400 + 4 * 3600, TimeFormatter.parseSeconds("2d 4h"));
        assertEquals(-1, TimeFormatter.parseSeconds("abc"));
        assertEquals(-1, TimeFormatter.parseSeconds("5x"));
        assertEquals(-1, TimeFormatter.parseSeconds(""));
    }

    @Test
    void cooldownsExpire() throws InterruptedException {
        CooldownService cd = new CooldownService();
        UUID id = UUID.randomUUID();
        assertFalse(cd.isActive(id, "a"));
        cd.set(id, "a", 60_000);
        assertTrue(cd.isActive(id, "a"));
        assertTrue(cd.remaining(id, "a") > 59_000);
        cd.set(id, "b", 20);
        Thread.sleep(40);
        assertFalse(cd.isActive(id, "b"));
        cd.clear(id, "a");
        assertFalse(cd.isActive(id, "a"));
        cd.purgeExpired();
    }

    @Test
    void upsertSqlPerDialect() {
        String sqlite = DatabaseType.SQLITE.upsert("t", List.of("id"), List.of("id", "v"));
        assertEquals("INSERT INTO t (id, v) VALUES (?, ?) ON CONFLICT(id) DO UPDATE SET v = excluded.v", sqlite);
        String mysql = DatabaseType.MYSQL.upsert("t", List.of("id"), List.of("id", "v"));
        assertEquals("INSERT INTO t (id, v) VALUES (?, ?) ON DUPLICATE KEY UPDATE v = VALUES(v)", mysql);
        assertEquals(DatabaseType.MYSQL, DatabaseType.parse("MariaDB"));
        assertEquals(DatabaseType.SQLITE, DatabaseType.parse("whatever"));
    }

    @Test
    void parsesSounds() {
        Sound s = SoundUtil.parse("entity.enderman.teleport|0.5|1.5");
        assertEquals("minecraft:entity.enderman.teleport", s.name().asString());
        assertEquals(0.5f, s.volume());
        assertEquals(1.5f, s.pitch());
        assertEquals("minecraft:entity.enderman.teleport", SoundUtil.parse("ENTITY_ENDERMAN_TELEPORT").name().asString());
        assertNull(SoundUtil.parse(""));
        assertNull(SoundUtil.parse("not a key!"));
    }
}
