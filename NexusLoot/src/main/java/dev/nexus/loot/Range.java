package dev.nexus.loot;

import java.util.Random;

/** An inclusive integer range written as {@code 3} or {@code 2-5} in YAML. */
public record Range(int min, int max) {

    public static final Range ONE = new Range(1, 1);

    public Range {
        if (min > max) {
            int t = min;
            min = max;
            max = t;
        }
    }

    public static Range parse(Object value, Range fallback) {
        if (value == null) {
            return fallback;
        }
        if (value instanceof Number n) {
            int v = n.intValue();
            return new Range(v, v);
        }
        String s = String.valueOf(value).trim();
        try {
            int dash = s.indexOf('-', 1);
            if (dash > 0) {
                return new Range(Integer.parseInt(s.substring(0, dash).trim()), Integer.parseInt(s.substring(dash + 1).trim()));
            }
            int v = Integer.parseInt(s);
            return new Range(v, v);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public int roll(Random random) {
        return min == max ? min : min + random.nextInt(max - min + 1);
    }
}
