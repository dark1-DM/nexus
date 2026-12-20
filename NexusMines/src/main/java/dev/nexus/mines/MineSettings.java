package dev.nexus.mines;

import dev.nexus.core.config.ConfigFile;

public record MineSettings(int blocksPerTick, int defaultResetMinutes, int defaultResetPercent, int warnSeconds, boolean blockPlacing, int saveSeconds, boolean defineRegions) {

    public static MineSettings from(ConfigFile c) {
        return new MineSettings(Math.max(100, c.getInt("reset.blocks-per-tick", 2000)), Math.max(0, c.getInt("reset.default-minutes", 60)),
                Math.max(0, Math.min(100, c.getInt("reset.default-percent", 60))), Math.max(0, c.getInt("reset.warning-seconds", 10)),
                c.getBoolean("protect.block-placing", true), Math.max(10, c.getInt("save-seconds", 60)), c.getBoolean("protect.define-regions", true));
    }
}
