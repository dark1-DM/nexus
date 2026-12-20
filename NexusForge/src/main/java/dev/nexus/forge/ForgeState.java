package dev.nexus.forge;

import java.util.ArrayList;
import java.util.List;

/**
 * What the forge has done to one item. Kept in the item's persistent data, never in a database, so it travels with the
 * item through trades, chests and auctions.
 *
 * @param quality null until the item is first appraised at the forge
 * @param gems    one entry per socket, empty string for a free socket
 * @param mods    reforge modifiers as {@code id:roll} where roll is 0..1 inside the modifier's range
 * @param rev     changes on every write; menus remember it so a stale click cannot act on a changed item
 */
public record ForgeState(int level, String quality, List<String> gems, List<Mod> mods, String rev) {

    public record Mod(String id, double roll) {
    }

    public static final ForgeState EMPTY = new ForgeState(0, null, List.of(), List.of(), "");

    public boolean appraised() {
        return quality != null;
    }

    public int sockets() {
        return gems.size();
    }

    public int freeSockets() {
        int n = 0;
        for (String g : gems) {
            if (g.isEmpty()) {
                n++;
            }
        }
        return n;
    }

    public ForgeState withLevel(int l) {
        return new ForgeState(l, quality, gems, mods, rev);
    }

    public ForgeState withGems(List<String> g) {
        return new ForgeState(level, quality, List.copyOf(g), mods, rev);
    }

    public ForgeState withMods(List<Mod> m) {
        return new ForgeState(level, quality, gems, List.copyOf(m), rev);
    }

    public ForgeState appraisedAs(String q, int sockets) {
        List<String> g = new ArrayList<>();
        for (int i = 0; i < sockets; i++) {
            g.add("");
        }
        return new ForgeState(level, q, List.copyOf(g), mods, rev);
    }
}
