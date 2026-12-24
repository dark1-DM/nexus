package dev.nexus.structures.generator;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/** The checked settings of one generator request: every key of the generator's specs has a value. */
public final class Params {

    private final Map<String, String> values;

    Params(Map<String, String> values) {
        this.values = Collections.unmodifiableMap(new TreeMap<>(values));
    }

    public int number(String key) {
        return Integer.parseInt(values.get(key));
    }

    public String choice(String key) {
        return values.get(key);
    }

    public Map<String, String> values() {
        return values;
    }

    /** The same settings written as {@code key=value} pairs in key order; two requests with the same text build the same structure. */
    public String canonical() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : values.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }
}
