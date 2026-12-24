package dev.nexus.menus.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingParserTest {

    private static Setting of(Setting.Type type, Double min, Double max, List<String> options, int maxLength, Object def) {
        return new Setting("NexusDemo", "config.yml", "demo.key", "Demo", "General", "A demo.", "", "1", type, min, max, options,
                maxLength, Setting.Apply.RELOAD, def);
    }

    @Test
    void switchesAcceptPlainWords() {
        Setting s = of(Setting.Type.SWITCH, null, null, List.of(), 0, true);
        assertEquals(true, SettingParser.parse(s, "On").value());
        assertEquals(true, SettingParser.parse(s, " yes ").value());
        assertEquals(false, SettingParser.parse(s, "false").value());
        assertEquals(false, SettingParser.parse(s, "OFF").value());
        assertFalse(SettingParser.parse(s, "maybe").ok());
        assertFalse(SettingParser.parse(s, "").ok());
    }

    @Test
    void wholeNumbersAreRangeChecked() {
        Setting s = of(Setting.Type.WHOLE, 0.0, 100.0, List.of(), 0, 5);
        assertEquals(42, SettingParser.parse(s, "42").value());
        assertEquals(0, SettingParser.parse(s, "0").value());
        assertEquals(100, SettingParser.parse(s, "100").value());
        assertTrue(SettingParser.parse(s, "-1").error().contains("lowest allowed value is 0"));
        assertTrue(SettingParser.parse(s, "101").error().contains("highest allowed value is 100"));
        assertFalse(SettingParser.parse(s, "4.5").ok());
        assertFalse(SettingParser.parse(s, "ten").ok());
        assertFalse(SettingParser.parse(s, "99999999999999999999").ok());
    }

    @Test
    void numbersWithoutALimitStillRejectOverflow() {
        Setting s = of(Setting.Type.WHOLE, null, null, List.of(), 0, 5);
        assertFalse(SettingParser.parse(s, "3000000000").ok());
        assertEquals(-5, SettingParser.parse(s, "-5").value());
    }

    @Test
    void decimalsAcceptACommaAndRejectNonNumbers() {
        Setting s = of(Setting.Type.DECIMAL, 0.0, 10.0, List.of(), 0, 1.5);
        assertEquals(2.5, SettingParser.parse(s, "2,5").value());
        assertEquals(0.25, SettingParser.parse(s, "0.25").value());
        assertFalse(SettingParser.parse(s, "NaN").ok());
        assertFalse(SettingParser.parse(s, "Infinity").ok());
        assertFalse(SettingParser.parse(s, "10.5").ok());
    }

    @Test
    void choicesMatchIgnoringCaseAndKeepTheListedSpelling() {
        Setting s = of(Setting.Type.CHOICE, null, null, List.of("options", "teleport"), 0, "options");
        assertEquals("teleport", SettingParser.parse(s, "TELEPORT").value());
        assertTrue(SettingParser.parse(s, "fly").error().contains("options, teleport"));
    }

    @Test
    void textIsLimitedAndHasNoControlCharacters() {
        Setting s = of(Setting.Type.TEXT, null, null, List.of(), 8, "home");
        assertEquals("base", SettingParser.parse(s, " base ").value());
        assertFalse(SettingParser.parse(s, "").ok());
        assertFalse(SettingParser.parse(s, "123456789").ok());
        assertFalse(SettingParser.parse(s, "a\nb: c").ok());
    }

    @Test
    void rangeTextIsReadable() {
        assertEquals("0 to 100", of(Setting.Type.WHOLE, 0.0, 100.0, List.of(), 0, 1).rangeText());
        assertEquals("at least 1", of(Setting.Type.WHOLE, 1.0, null, List.of(), 0, 1).rangeText());
        assertEquals("on or off", of(Setting.Type.SWITCH, null, null, List.of(), 0, true).rangeText());
        assertEquals("a, b", of(Setting.Type.CHOICE, null, null, List.of("a", "b"), 0, "a").rangeText());
    }
}
