package dev.nexus.panels;

/** Small text charts for menu lore. */
public final class Bars {

    private static final char[] STEPS = {'▁', '▂', '▃', '▄', '▅', '▆', '▇', '█'};

    private Bars() {
    }

    /** One character per value, scaled so the largest value is a full block. Zero is the lowest step. */
    public static String spark(long[] values) {
        long max = 0;
        for (long v : values) {
            max = Math.max(max, v);
        }
        StringBuilder out = new StringBuilder(values.length);
        for (long v : values) {
            int step = max <= 0 || v <= 0 ? 0 : (int) Math.min(STEPS.length - 1, (v * (STEPS.length - 1) + max - 1) / max);
            out.append(STEPS[step]);
        }
        return out.toString();
    }

    /** A bar of {@code width} cells, {@code fraction} (0 to 1) of them filled. */
    public static String bar(double fraction, int width) {
        int filled = (int) Math.round(Math.max(0, Math.min(1, fraction)) * width);
        return "█".repeat(filled) + "░".repeat(width - filled);
    }
}
