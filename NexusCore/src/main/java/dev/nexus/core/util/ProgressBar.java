package dev.nexus.core.util;

import dev.nexus.core.config.ConfigFile;

/**
 * A MiniMessage progress bar from a plugin's {@code display.bar-length}, {@code display.bar-full} and
 * {@code display.bar-empty} settings (shared by NexusSkills, NexusJobs and NexusOrigins).
 */
public final class ProgressBar {

    private ProgressBar() {
    }

    public static String render(ConfigFile config, int percent) {
        int length = Math.max(5, config.getInt("display.bar-length", 20));
        String full = config.getString("display.bar-full", "<#7F5AF0>|");
        String empty = config.getString("display.bar-empty", "<dark_gray>|");
        return render(length, full, empty, percent);
    }

    public static String render(int length, String full, String empty, int percent) {
        int filled = Math.max(0, Math.min(length, Math.round(length * percent / 100f)));
        return full.repeat(filled) + empty.repeat(length - filled);
    }
}
