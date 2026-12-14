package dev.nexus.votes;

import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.logging.Level;

/**
 * Optional: when a Votifier plugin (NuVotifier) is installed, its {@code VotifierEvent} is taken as well, so a server that already has
 * NuVotifier set up does not need the second listener. The event class is looked up by name, so nothing is needed at build time.
 */
public final class VotifierBridge {

    public static final String EVENT = "com.vexsoftware.votifier.model.VotifierEvent";

    private VotifierBridge() {
    }

    /** Returns true when the event class exists and the bridge is listening. */
    @SuppressWarnings("unchecked")
    public static boolean register(Plugin plugin, VoteService service) {
        Class<?> found;
        try {
            found = Class.forName(EVENT, false, plugin.getServer().getClass().getClassLoader());
        } catch (ClassNotFoundException e) {
            found = findInPlugin(plugin);
            if (found == null) {
                return false;
            }
        }
        if (!Event.class.isAssignableFrom(found)) {
            return false;
        }
        Class<? extends Event> type = (Class<? extends Event>) found;
        Bukkit.getPluginManager().registerEvent(type, new Listener() {
        }, EventPriority.NORMAL, (listener, event) -> {
            try {
                Method getVote = event.getClass().getMethod("getVote");
                Object vote = getVote.invoke(event);
                String name = String.valueOf(vote.getClass().getMethod("getUsername").invoke(vote));
                String site = String.valueOf(vote.getClass().getMethod("getServiceName").invoke(vote));
                String address = String.valueOf(vote.getClass().getMethod("getAddress").invoke(vote));
                long at = parseTime(String.valueOf(vote.getClass().getMethod("getTimeStamp").invoke(vote)));
                service.ingest(Vote.of(name, site, address, at));
            } catch (ReflectiveOperationException | RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Could not read a vote from the Votifier event", e);
            }
        }, plugin, true);
        return true;
    }

    private static Class<?> findInPlugin(Plugin plugin) {
        for (Plugin other : plugin.getServer().getPluginManager().getPlugins()) {
            if (other == plugin) {
                continue;
            }
            try {
                return Class.forName(EVENT, false, other.getClass().getClassLoader());
            } catch (ClassNotFoundException ignored) {
                // not this one
            }
        }
        return null;
    }

    /** NuVotifier gives the time as text: milliseconds, or seconds in some old sites. */
    static long parseTime(String text) {
        try {
            long v = Long.parseLong(text.trim());
            return v < 100_000_000_000L ? v * 1000L : v;
        } catch (NumberFormatException e) {
            return System.currentTimeMillis();
        }
    }
}
