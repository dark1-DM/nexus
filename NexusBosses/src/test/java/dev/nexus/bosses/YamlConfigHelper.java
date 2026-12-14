package dev.nexus.bosses;

import dev.nexus.mobs.MobService;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;

/** Test helper: adds a boss with a phase that starts by time. */
final class YamlConfigHelper {

    private YamlConfigHelper() {
    }

    static void withTimedPhase(BossService service, MobService mobs, Plugin plugin) {
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString("""
                    mob: { type: ZOMBIE, health: 50 }
                    phases:
                      - { name: First, health: 100 }
                      - { name: Second, after: 10 }
                    """);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        BossDefinition d = BossDefinition.from("timed", y, new ArrayList<>());
        var all = new HashMap<>(service.definitions());
        all.put("timed", d);
        service.update(service.settings(), all);
    }
}
