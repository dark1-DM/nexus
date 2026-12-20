package dev.nexus.relationships;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;

/** Paper's YAML loader rejects a '.' key (empty path), which MockBukkit accepts, so the file is checked as text. */
class MenuFileTest {

    @Test
    void menuItemsAreNotKeyedWithADot() throws Exception {
        String text = Files.readString(Path.of("src/main/resources/menus.yml"));
        assertFalse(text.lines().anyMatch(l -> l.matches("\\s+['\"]\\.['\"]\\s*:.*")), "a '.' item key breaks the real server");
    }
}
