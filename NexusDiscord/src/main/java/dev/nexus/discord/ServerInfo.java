package dev.nexus.discord;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Server facts for the status message and the Discord commands. Call on the main thread. */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class ServerInfo {

    private ServerInfo() {
    }

    public static String tps() {
        try {
            double tps = Math.min(20.0, Bukkit.getTPS()[0]);
            return String.format(Locale.ROOT, "%.1f", tps);
        } catch (RuntimeException | LinkageError e) {
            return "?";
        }
    }

    public static String version() {
        try {
            return Bukkit.getMinecraftVersion();
        } catch (RuntimeException | LinkageError e) {
            return Bukkit.getBukkitVersion();
        }
    }

    public static long uptimeMillis() {
        return ManagementFactory.getRuntimeMXBean().getUptime();
    }

    /** Online player names (escaped for Discord), at most {@code max}, then "+N more". Vanished players are left out. */
    public static String players(int max) {
        List<String> names = new ArrayList<>();
        int hidden = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (vanished(p)) {
                continue;
            }
            if (names.size() < Math.max(0, max)) {
                names.add(Formats.escape(p.getName()));
            } else {
                hidden++;
            }
        }
        String list = String.join(", ", names);
        return hidden > 0 ? list + " +" + hidden + " more" : list;
    }

    /** Players who are not vanished (EssentialsX, SuperVanish and others set the "vanished" metadata). */
    public static int visibleCount() {
        int n = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!vanished(p)) {
                n++;
            }
        }
        return n;
    }

    public static boolean vanished(Player p) {
        try {
            return p.getMetadata("vanished").stream().anyMatch(m -> m.asBoolean());
        } catch (RuntimeException e) {
            return false;
        }
    }
}
