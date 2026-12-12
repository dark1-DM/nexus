package dev.nexus.bank;

import dev.nexus.core.config.ConfigFile;

import java.util.List;

/** Values from config.yml. Money is kept in cents (1/100 of a currency unit). */
public record BankSettings(long maxBalanceCents, long minTransactionCents, boolean requireAtomic, boolean interestEnabled, double dailyRate,
                           long maxInterestPerAccountCents, long maxInterestTotalPerDayCents, long interestMinBalanceCents,
                           List<Long> menuAmountsCents, int keepHistoryDays) {

    public static BankSettings from(ConfigFile f) {
        List<Long> amounts = f.getStringList("menu-amounts").stream().map(s -> {
            try {
                return Math.round(Double.parseDouble(s) * 100);
            } catch (NumberFormatException e) {
                return 0L;
            }
        }).filter(v -> v > 0).toList();
        if (amounts.isEmpty()) {
            amounts = List.of(10_000L, 100_000L, 1_000_000L);
        }
        return new BankSettings(Math.max(0, Math.round(f.getDouble("max-balance", 100_000_000) * 100)),
                Math.max(1, Math.round(f.getDouble("min-transaction", 1) * 100)), f.getBoolean("require-atomic-economy", true),
                f.getBoolean("interest.enabled", true), Math.max(0, Math.min(0.05, f.getDouble("interest.daily-rate", 0.0005))),
                Math.max(0, Math.round(f.getDouble("interest.max-per-account-per-day", 500) * 100)),
                Math.max(0, Math.round(f.getDouble("interest.max-total-per-day", 50_000) * 100)),
                Math.max(0, Math.round(f.getDouble("interest.min-balance", 100) * 100)), amounts, Math.max(1, f.getInt("keep-history-days", 90)));
    }
}
