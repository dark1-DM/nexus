package dev.nexus.duels;

import dev.nexus.combat.NexusCombat;
import dev.nexus.combat.event.CombatTagEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

/** Only loaded when NexusCombat is running: hits inside a duel never combat-tag, and a match start clears an old tag. */
public final class CombatBridge implements Listener {

    private final DuelService service;

    private CombatBridge(DuelService service) {
        this.service = service;
    }

    public static void hook(Plugin owner, NexusCombat combat, DuelService service) {
        owner.getServer().getPluginManager().registerEvents(new CombatBridge(service), owner);
        service.untagWith(p -> combat.combat().untag(p, false));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTag(CombatTagEvent e) {
        if (service.inDuel(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
        }
    }
}
