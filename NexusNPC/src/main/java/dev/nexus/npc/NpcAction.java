package dev.nexus.npc;

import java.util.Locale;

/**
 * One thing that happens when a player clicks an NPC, written as a line: {@code [type] argument} or
 * {@code [type@click] argument}. Types: console, player, menu, teleport, message, sound, wait. Clicks: any (default),
 * left, right, shift (a click while sneaking).
 */
public record NpcAction(Type type, Click click, String argument) {

    public enum Type { CONSOLE, PLAYER, MENU, TELEPORT, MESSAGE, SOUND, WAIT }

    public enum Click { ANY, LEFT, RIGHT, SHIFT }

    public static final int MAX_LENGTH = 256;

    /** Parses a line; null when it is not a valid action. */
    public static NpcAction parse(String line) {
        if (line == null) {
            return null;
        }
        String s = line.trim();
        if (s.isEmpty() || s.length() > MAX_LENGTH || s.charAt(0) != '[') {
            return null;
        }
        int end = s.indexOf(']');
        if (end < 2) {
            return null;
        }
        String head = s.substring(1, end).toLowerCase(Locale.ROOT);
        String arg = s.substring(end + 1).trim();
        Click click = Click.ANY;
        int at = head.indexOf('@');
        if (at >= 0) {
            try {
                click = Click.valueOf(head.substring(at + 1).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
            head = head.substring(0, at);
        }
        Type type;
        try {
            type = Type.valueOf(head.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (arg.isEmpty()) {
            return null;
        }
        if (type == Type.WAIT) {
            try {
                int ticks = Integer.parseInt(arg);
                if (ticks < 1 || ticks > 1200) {
                    return null;
                }
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (type == Type.TELEPORT && teleportTarget(arg) == null) {
            return null;
        }
        return new NpcAction(type, click, arg);
    }

    public String line() {
        String name = type.name().toLowerCase(Locale.ROOT);
        return "[" + name + (click == Click.ANY ? "" : "@" + click.name().toLowerCase(Locale.ROOT)) + "] " + argument;
    }

    public boolean matches(Click clicked, boolean sneaking) {
        return switch (click) {
            case ANY -> true;
            case LEFT, RIGHT -> click == clicked;
            case SHIFT -> sneaking;
        };
    }

    /** {@code world x y z [yaw pitch]} as {world, x, y, z, yaw, pitch} or {@code world:<name>} as {"world:", name}; null if malformed. */
    public static String[] teleportTarget(String arg) {
        String[] p = arg.trim().split("\\s+");
        if (p.length == 1 && p[0].toLowerCase(Locale.ROOT).startsWith("world:") && p[0].length() > 6) {
            return new String[]{"world:", p[0].substring(6)};
        }
        if (p.length != 4 && p.length != 6) {
            return null;
        }
        try {
            for (int i = 1; i < p.length; i++) {
                Double.parseDouble(p[i]);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        String[] out = new String[]{p[0], p[1], p[2], p[3], p.length == 6 ? p[4] : "0", p.length == 6 ? p[5] : "0"};
        return out;
    }
}
