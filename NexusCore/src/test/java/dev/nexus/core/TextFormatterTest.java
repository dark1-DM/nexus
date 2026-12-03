package dev.nexus.core;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextFormatterTest {

    @Test
    void legacyColorsBecomeMiniMessageTags() {
        assertEquals("<green>Hello <red>World", TextFormatter.legacyToMiniMessage("&aHello &cWorld"));
        assertEquals("<green>Hi", TextFormatter.legacyToMiniMessage("§aHi"));
    }

    @Test
    void colorAfterFormattingResetsLikeLegacy() {
        assertEquals("<bold>Bold<reset><red>Red", TextFormatter.legacyToMiniMessage("&lBold&cRed"));
    }

    @Test
    void hexFormatsAreConverted() {
        assertEquals("<#7f5af0>Nexus", TextFormatter.legacyToMiniMessage("&#7F5AF0Nexus"));
        assertEquals("<#aabbcc>X", TextFormatter.legacyToMiniMessage("&x&A&A&B&B&C&CX"));
    }

    @Test
    void plainAmpersandIsUntouched() {
        assertEquals("Tom & Jerry", TextFormatter.legacyToMiniMessage("Tom & Jerry"));
    }

    @Test
    void parsesMixedFormatsIntoColoredComponent() {
        Component c = TextFormatter.parse("&#ff0000Red <blue>Blue");
        assertEquals("Red Blue", TextFormatter.plain(c));
        String mm = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().serialize(c).toLowerCase();
        assertTrue(mm.contains("<#ff0000>red"), mm);
        assertTrue(mm.contains("<blue>blue"), mm);
    }

    @Test
    void itemTextIsNotItalicByDefault() {
        Component c = TextFormatter.parseItem("<gold>Sword");
        assertEquals(TextDecoration.State.FALSE, c.decoration(TextDecoration.ITALIC));
        assertEquals(NamedTextColor.GOLD, c.children().isEmpty() ? c.color() : c.children().getFirst().color());
    }

    @Test
    void placeholderValuesCannotInjectFormatting() {
        Placeholders ph = Placeholders.of("name", "<red>evil</red>");
        Component c = TextFormatter.parse(ph.applyBraces("Hi {name}"), ph.toResolvers());
        assertEquals("Hi <red>evil</red>", TextFormatter.plain(c));
        Component d = TextFormatter.parse("Hi <name>", ph.toResolvers());
        assertEquals("Hi <red>evil</red>", TextFormatter.plain(d));
    }

    @Test
    void parsedPlaceholderKeepsFormatting() {
        Placeholders ph = Placeholders.create().parsed("rank", "&6VIP");
        Component c = TextFormatter.parse("Rank: <rank>", ph.toResolvers());
        assertEquals("Rank: VIP", TextFormatter.plain(c));
        assertTrue(c.toString().contains("gold"));
        assertFalse(TextFormatter.plain(c).contains("&"));
    }
}
