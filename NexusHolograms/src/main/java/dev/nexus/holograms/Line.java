package dev.nexus.holograms;

/** One line of a hologram: a piece of text, or a floating item (material name or {@code head:<player>}). */
public record Line(Type type, String content) {

    public enum Type { TEXT, ITEM }

    public static Line text(String text) {
        return new Line(Type.TEXT, text);
    }

    public static Line item(String item) {
        return new Line(Type.ITEM, item);
    }
}
