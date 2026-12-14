package dev.nexus.mentors;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.progress.ProgressType;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Values from config.yml. */
public record MentorSettings(boolean autoApprove, int mentorMinHours, int newbieMaxHours, int graduateHours, int maxMentees, int maxQueue, int requestExpireHours,
                             int mentorDailyCap, boolean blockSameAddress, boolean autoMatch, boolean logChat, int chatMax, List<Milestone> milestones) {

    /** A step of the mentee. {@code type} is playtime-minutes, progress or graduate. */
    public record Milestone(String id, String type, int amount, ProgressType progress, String key, String name) {
    }

    public static MentorSettings from(ConfigFile f) {
        List<Milestone> out = new ArrayList<>();
        ConfigurationSection s = f.getSection("milestones");
        if (s != null) {
            for (String id : s.getKeys(false)) {
                ConfigurationSection m = s.getConfigurationSection(id);
                if (m == null) {
                    continue;
                }
                String type = m.getString("type", "").toLowerCase(Locale.ROOT);
                ProgressType progress = null;
                if (type.equals("progress")) {
                    try {
                        progress = ProgressType.valueOf(m.getString("progress", "").toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException e) {
                        continue;
                    }
                } else if (!type.equals("playtime-minutes") && !type.equals("graduate")) {
                    continue;
                }
                out.add(new Milestone(id, type, Math.max(1, m.getInt("amount", 1)), progress, m.getString("key", "*").toLowerCase(Locale.ROOT), m.getString("name", id)));
            }
        }
        return new MentorSettings(f.getBoolean("mentor.auto-approve", true), Math.max(0, f.getInt("mentor.min-playtime-hours", 20)), Math.max(1, f.getInt("mentee.max-playtime-hours", 5)),
                Math.max(1, f.getInt("mentee.graduate-after-hours", 10)), Math.max(1, f.getInt("mentor.max-mentees", 3)), Math.max(1, f.getInt("mentee.max-queue", 50)),
                Math.max(1, f.getInt("mentee.request-expire-hours", 48)), Math.max(1, f.getInt("mentor.daily-reward-cap", 5)), f.getBoolean("block-same-address", true),
                f.getBoolean("auto-match", false), f.getBoolean("log-chat", true), Math.max(20, f.getInt("chat-max-length", 200)), List.copyOf(out));
    }
}
