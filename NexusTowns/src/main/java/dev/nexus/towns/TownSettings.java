package dev.nexus.towns;

import dev.nexus.core.config.ConfigFile;

/** Settings from config.yml. Money values are in cents. */
public record TownSettings(long createCostCents, long claimCostCents, int baseChunks, int chunksPerResident, int maxResidents, long taxPeriodMillis,
                           long maxTaxCents, int kickAfterMissed, boolean residentsBuild, boolean requireAdjacent, int minName, int maxName,
                           long minPlotPriceCents, long maxPlotPriceCents, long inviteMillis, boolean requireAtomic) {

    public static TownSettings from(ConfigFile c) {
        return new TownSettings(cents(c.getDouble("create-cost", 2500)), cents(c.getDouble("claim-cost", 250)), c.getInt("base-chunks", 4),
                c.getInt("chunks-per-resident", 4), c.getInt("max-residents", 30), Math.max(1, c.getLong("tax-period-hours", 24)) * 3_600_000L,
                cents(c.getDouble("max-tax", 500)), Math.max(1, c.getInt("kick-after-missed-periods", 3)), c.getBoolean("residents-build", true),
                c.getBoolean("require-adjacent", true), c.getInt("min-name-length", 3), c.getInt("max-name-length", 16),
                cents(c.getDouble("plot-min-price", 1)), cents(c.getDouble("plot-max-price", 1_000_000)), c.getLong("invite-expire-minutes", 10) * 60_000L,
                c.getBoolean("require-atomic-economy", true));
    }

    private static long cents(double v) {
        return Math.round(v * 100);
    }
}
