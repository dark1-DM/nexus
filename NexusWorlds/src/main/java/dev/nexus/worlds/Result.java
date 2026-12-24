package dev.nexus.worlds;

/** Outcome of a world operation. {@code key} is a message key under {@code error.} or {@code info.}, {@code detail} fills its {@code <detail>}. */
public record Result(boolean ok, String key, String detail) {

    public static Result ok(String key, String detail) {
        return new Result(true, key, detail);
    }

    public static Result ok(String key) {
        return new Result(true, key, "");
    }

    public static Result fail(String key, String detail) {
        return new Result(false, key, detail);
    }

    public static Result fail(String key) {
        return new Result(false, key, "");
    }
}
