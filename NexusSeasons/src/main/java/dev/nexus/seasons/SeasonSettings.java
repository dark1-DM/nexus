package dev.nexus.seasons;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Values from config.yml. */
public record SeasonSettings(List<String> worlds, boolean worldTime, int dayLengthMinutes, int seasonLengthDays,
                             int checkSeconds, boolean announce, List<Season> seasons) {

    public static SeasonSettings from(ConfigFile file) {
        List<Season> seasons = new ArrayList<>();
        ConfigurationSection sec = file.getSection("seasons");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                ConfigurationSection s = sec.getConfigurationSection(id);
                if (s == null || !id.matches("[a-z0-9][a-z0-9-]{0,31}")) {
                    continue;
                }
                Map<String, Double> mods = new LinkedHashMap<>();
                ConfigurationSection m = s.getConfigurationSection("modifiers");
                if (m != null) {
                    for (String k : m.getKeys(false)) {
                        mods.put(k, Math.max(0, m.getDouble(k, 1.0)));
                    }
                }
                seasons.add(new Season(id, s.getString("display", id), mods, Math.max(0, s.getDouble("rain-bias", 1.0)),
                        s.getString("description", "")));
            }
        }
        if (seasons.isEmpty()) {
            seasons.add(new Season("none", "Season", Map.of(), 1.0, ""));
        }
        return new SeasonSettings(file.getStringList("worlds"), "world".equalsIgnoreCase(file.getString("calendar.mode", "real")),
                Math.max(1, file.getInt("calendar.day-length-minutes", 1440)), Math.max(1, file.getInt("calendar.season-length-days", 7)),
                Math.max(5, file.getInt("check-seconds", 30)), file.getBoolean("announce-change", true), List.copyOf(seasons));
    }
}
