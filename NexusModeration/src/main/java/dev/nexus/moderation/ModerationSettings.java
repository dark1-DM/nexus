package dev.nexus.moderation;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Values from config.yml. */
public record ModerationSettings(String defaultReason, int reportCooldownSeconds, int reportMax, int warnWindowDays,
                                 List<Step> escalation, List<String> mutedCommands, boolean broadcast, boolean alertStaff,
                                 int historySize) {

    /** At {@code warns} active warnings the player gets {@code action} ("mute" or "ban") for {@code durationMs}. */
    public record Step(int warns, PunishmentType action, long durationMs) {
    }

    public static ModerationSettings from(ConfigFile file) {
        List<Step> steps = new ArrayList<>();
        ConfigurationSection sec = file.getSection("warns.escalation");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                ConfigurationSection s = sec.getConfigurationSection(key);
                int warns;
                try {
                    warns = Integer.parseInt(key);
                } catch (NumberFormatException e) {
                    continue;
                }
                if (s == null) {
                    continue;
                }
                PunishmentType type;
                try {
                    type = PunishmentType.valueOf(s.getString("action", "mute").toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (!type.lasting()) {
                    continue;
                }
                long ms = Durations.parse(s.getString("duration", "1h")).orElse(3_600_000L);
                steps.add(new Step(warns, type, ms));
            }
        }
        steps.sort(java.util.Comparator.comparingInt(Step::warns));
        return new ModerationSettings(file.getString("default-reason", "No reason given"),
                Math.max(0, file.getInt("reports.cooldown-seconds", 60)), Math.max(1, file.getInt("reports.max-open-per-player", 5)),
                Math.max(1, file.getInt("warns.window-days", 30)), List.copyOf(steps),
                file.getStringList("mute.blocked-commands").stream().map(c -> c.toLowerCase(Locale.ROOT).replaceFirst("^/", "")).toList(),
                file.getBoolean("broadcast", true), file.getBoolean("alert-staff", true), Math.max(5, file.getInt("history-size", 100)));
    }
}
