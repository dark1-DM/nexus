package dev.nexus.menus.style;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuThemeTest {

    private static final String YAML = """
            presets:
              filler: {material: BLACK_STAINED_GLASS_PANE, name: " "}
              accent-purple: {material: PURPLE_STAINED_GLASS_PANE, name: " "}
              back: {material: ARROW, name: "<#9D7BFF>Back", action: back}
            themes:
              ocean:
                accent-purple: {material: CYAN_STAINED_GLASS_PANE}
                back: {name: "<#5CE1E6>Back"}
              broken:
                filler: {material: NOT_A_MATERIAL}
            seasons:
              winter:
                accent-purple: {material: WHITE_STAINED_GLASS_PANE}
            """;

    private final YamlConfiguration yaml = YamlConfiguration.loadConfiguration(new java.io.StringReader(YAML));
    private final List<String> warnings = new ArrayList<>();

    private ConfigurationSection resolve(String theme, String season) {
        return MenuTheme.resolve(yaml.getConfigurationSection("presets"), yaml.getConfigurationSection("themes"), theme,
                yaml.getConfigurationSection("seasons"), season, warnings::add);
    }

    @Test
    void blankOrDefaultThemeLeavesThePresetsAlone() {
        ConfigurationSection out = resolve("nexus", "none");
        assertEquals("PURPLE_STAINED_GLASS_PANE", out.getString("accent-purple.material"));
        assertTrue(warnings.isEmpty());
    }

    @Test
    void aThemeChangesOnlyTheKeysItNames() {
        ConfigurationSection out = resolve("ocean", "");
        assertEquals("CYAN_STAINED_GLASS_PANE", out.getString("accent-purple.material"));
        assertEquals(" ", out.getString("accent-purple.name"));
        assertEquals("<#5CE1E6>Back", out.getString("back.name"));
        assertEquals("ARROW", out.getString("back.material"));
        assertEquals("back", out.getString("back.action"));
    }

    @Test
    void aSeasonComesOnTopOfTheTheme() {
        ConfigurationSection out = resolve("ocean", "winter");
        assertEquals("WHITE_STAINED_GLASS_PANE", out.getString("accent-purple.material"));
        assertEquals("<#5CE1E6>Back", out.getString("back.name"));
    }

    @Test
    void theBasePresetsAreNotChanged() {
        resolve("ocean", "winter");
        assertEquals("PURPLE_STAINED_GLASS_PANE", yaml.getString("presets.accent-purple.material"));
    }

    @Test
    void unknownNamesAndMaterialsWarnAndKeepTheDefault() {
        ConfigurationSection out = resolve("missing", "summer");
        assertEquals(2, warnings.size());
        assertEquals("PURPLE_STAINED_GLASS_PANE", out.getString("accent-purple.material"));
        warnings.clear();
        out = resolve("broken", "none");
        assertEquals(1, warnings.size());
        assertEquals("BLACK_STAINED_GLASS_PANE", out.getString("filler.material"));
    }

    @Test
    void namesAreCaseInsensitive() {
        assertEquals("CYAN_STAINED_GLASS_PANE", resolve("Ocean", "").getString("accent-purple.material"));
    }
}
