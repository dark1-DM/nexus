package dev.nexus.rewards;

import java.util.Locale;

/** The lists of rewards that are claimed from a list menu (daily rewards have their own calendar). */
public enum RewardKind {
    PLAYTIME, RANK, WEEKLY, MONTHLY;

    /** Prefix of the claim key ({@code playtime:<id>}), also the menu id in menus.yml. */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
