package dev.nexus.leaderboards;

/** How a metric's value is shown. */
public enum Format {
    /** A whole number, or two decimals when the value has a fraction. */
    NUMBER,
    /** Money in the server currency. */
    MONEY,
    /** A number of seconds as days, hours and minutes. */
    DURATION,
    /** A ratio with two decimals. */
    RATIO
}
