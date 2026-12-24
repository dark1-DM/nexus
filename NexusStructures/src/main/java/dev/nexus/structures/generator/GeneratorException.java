package dev.nexus.structures.generator;

/** A generator request that cannot be built: an unknown type, a parameter out of range, a design over the size limit. */
public final class GeneratorException extends Exception {

    private final String code;
    private final String detail;

    public GeneratorException(String code, String detail) {
        super(code + (detail == null || detail.isEmpty() ? "" : ": " + detail));
        this.code = code;
        this.detail = detail == null ? "" : detail;
    }

    /** Message key under {@code generate.error} (unknown-type, unknown-parameter, bad-number, out-of-range, bad-choice, too-big, bad-id, exists, cooldown). */
    public String code() {
        return code;
    }

    public String detail() {
        return detail;
    }
}
