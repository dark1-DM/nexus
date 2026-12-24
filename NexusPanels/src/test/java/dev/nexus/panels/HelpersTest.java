package dev.nexus.panels;

import dev.nexus.economy.AccountRepository.Flow;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HelpersTest {

    @Test
    void sparkScalesToTheLargestValue() {
        assertEquals("▁▅█", Bars.spark(new long[]{0, 4, 8}));
        assertEquals("▁▁", Bars.spark(new long[]{0, 0}), "no data stays flat");
        assertEquals("▂█", Bars.spark(new long[]{1, 100}), "a small value is still visible");
    }

    @Test
    void barFillsTheFraction() {
        assertEquals("██████████░░░░░░░░░░", Bars.bar(0.5, 20));
        assertEquals("░░░░", Bars.bar(-3, 4));
        assertEquals("████", Bars.bar(9, 4));
    }

    @Test
    void durationsKeepTheTwoLargestUnits() {
        assertEquals("3d 4h", Durations.compact(3 * 86400 + 4 * 3600 + 59));
        assertEquals("2h 5m", Durations.compact(2 * 3600 + 5 * 60));
        assertEquals("40s", Durations.compact(40));
        assertEquals("0s", Durations.compact(-5));
        assertEquals("just now", Durations.ago(1_000_000, 1_020_000));
        assertEquals("5m ago", Durations.ago(1_000_000, 1_000_000 + 5 * 60_000));
        assertEquals("2d ago", Durations.ago(0, 2 * 86_400_000L + 3_600_000));
    }

    @Test
    void placeholderTextLosesColourCodesAndEmptyAnswers() {
        assertEquals("-", Lookup.plain(null));
        assertEquals("-", Lookup.plain("   "));
        assertEquals("-", Lookup.plain("§a"));
        assertEquals("1,200", Lookup.plain("§a1,200§r"));
        assertEquals("Mia", Lookup.plain("&6Mia"));
    }

    @Test
    void flowsAreSplitByDayAndDirection() {
        long day0 = 20_000;
        List<Flow> rows = List.of(
                new Flow("DEPOSIT", "NexusJobs", day0, 500, 5),
                new Flow("DEPOSIT", "NexusJobs", day0 + 1, 300, 3),
                new Flow("ADMIN_GIVE", "", day0 + 1, 100, 1),
                new Flow("PAY_TAX", "", day0, -40, 2),
                new Flow("WITHDRAW", "NexusShop", day0 + 2, -250, 4),
                new Flow("DEPOSIT", "Old", day0 - 1, 999, 1),
                new Flow("ADMIN_SET", "", day0, 0, 1));
        FlowSummary f = FlowSummary.of(rows, day0, 3);
        assertArrayEquals(new long[]{500, 400, 0}, f.in());
        assertArrayEquals(new long[]{40, 0, 250}, f.out());
        assertEquals(900, f.totalIn());
        assertEquals(290, f.totalOut());
        assertEquals(List.of("NexusJobs", "admin give"), List.copyOf(f.sources().keySet()), "largest first, kind used when there is no source");
        assertEquals(800L, f.sources().get("NexusJobs"));
        assertEquals(List.of("NexusShop", "pay tax"), List.copyOf(f.sinks().keySet()));
        assertTrue(f.sinks().values().stream().allMatch(v -> v > 0), "sinks are listed as positive amounts");
    }
}
