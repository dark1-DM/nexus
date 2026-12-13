package dev.nexus.businesses;

import dev.nexus.core.config.ConfigFile;

/** Settings from config.yml. Money in cents. */
public record BusinessSettings(long createCostCents, int maxEmployees, long payrollPeriodMillis, long maxSalaryCents, int minName, int maxName, long inviteMillis, boolean requireAtomic) {

    public static BusinessSettings from(ConfigFile c) {
        return new BusinessSettings(Math.round(c.getDouble("create-cost", 1000) * 100), c.getInt("max-employees", 10),
                Math.max(1, c.getLong("payroll-period-hours", 24)) * 3_600_000L, Math.round(c.getDouble("max-salary", 5000) * 100),
                c.getInt("min-name-length", 3), c.getInt("max-name-length", 20), c.getLong("invite-expire-minutes", 10) * 60_000L,
                c.getBoolean("require-atomic-economy", true));
    }
}
