package dev.nexus.menus.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class YamlTextEditTest {

    private static final String FILE = """
            # Header comment
            homes:
              default-limit: 3      # how many
              default-name: "home"
              blocked-names: ["help", "?"]
              nested:
                default-limit: 9
            teleport:
              cost: 10
              cancel-on-move: true
            other:
              default-limit: 1
            sections:
              child:
                a: 1
            """;

    private static String edit(String path, Object value) {
        return YamlTextEdit.apply(FILE, path, value).orElseThrow();
    }

    @Test
    void onlyTheValueChangesAndTheTrailingCommentStays() {
        assertEquals(FILE.replace("default-limit: 3      # how many", "default-limit: 7      # how many"), edit("homes.default-limit", 7));
    }

    @Test
    void theRightKeyIsChosenWhenNamesRepeatInOtherSections() {
        String out = edit("homes.nested.default-limit", 4);
        assertTrue(out.contains("    default-limit: 4"));
        assertTrue(out.contains("  default-limit: 3      # how many"));
        assertTrue(out.contains("other:\n  default-limit: 1"));
        assertEquals(FILE.replace("default-limit: 9", "default-limit: 4"), out);
    }

    @Test
    void booleansAndDecimalsAreWrittenPlainly() {
        assertTrue(edit("teleport.cancel-on-move", false).contains("cancel-on-move: false"));
        assertTrue(edit("teleport.cost", 2.5).contains("cost: 2.5"));
        assertTrue(edit("teleport.cost", 12.0).contains("cost: 12.0"));
        assertTrue(edit("teleport.cost", 0.0000001).contains("cost: 0.0000001"));
    }

    @Test
    void aQuotedStringStaysQuotedAndSpecialTextIsQuoted() {
        assertTrue(edit("homes.default-name", "base").contains("default-name: \"base\""));
        assertTrue(edit("homes.default-name", "say \"hi\"").contains("default-name: \"say \\\"hi\\\"\""));
        assertTrue(edit("teleport.cost", "yes").contains("cost: \"yes\""), "words YAML reads as booleans are quoted");
        assertTrue(edit("teleport.cost", "12").contains("cost: \"12\""), "numbers written as text are quoted");
        assertTrue(edit("teleport.cost", "fast mode").contains("cost: fast mode"));
        assertTrue(edit("teleport.cost", "a: b").contains("cost: \"a: b\""));
    }

    @Test
    void thingsItCannotEditSafelyGiveNothing() {
        assertTrue(YamlTextEdit.apply(FILE, "homes.missing", 1).isEmpty());
        assertTrue(YamlTextEdit.apply(FILE, "sections", 1).isEmpty(), "a section header has no value");
        assertTrue(YamlTextEdit.apply(FILE, "homes.blocked-names", "x").isEmpty(), "a list is not a scalar");
        assertTrue(YamlTextEdit.apply(FILE, "homes.default-limit", "line\nbreak").isEmpty());
        assertTrue(YamlTextEdit.apply(FILE, "homes.default-limit", Double.NaN).isEmpty());
        assertTrue(YamlTextEdit.apply(FILE, "homes.default-limit", new Object()).isEmpty());
    }

    @Test
    void windowsLineEndingsAreKept() {
        String crlf = FILE.replace("\n", "\r\n");
        String out = YamlTextEdit.apply(crlf, "teleport.cost", 20).orElseThrow();
        assertEquals(crlf.replace("cost: 10", "cost: 20"), out);
    }

    @Test
    void aKeyThatOnlyAppearsInACommentIsIgnored() {
        String text = "# cost: 1\nteleport:\n  # cost: 2\n  cost: 3\n";
        assertEquals("# cost: 1\nteleport:\n  # cost: 2\n  cost: 8\n", YamlTextEdit.apply(text, "teleport.cost", 8).orElseThrow());
    }
}
