package dev.nexus.npc;

import dev.nexus.core.util.StoredLocation;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Copies NPCs out of Citizens' {@code saves.yml}: name, position, entity type and skin name. Citizens traits (commands,
 * paths, equipment) are not read. The Citizens file is only read; each imported NPC remembers its Citizens id, so
 * clicks on the Citizens NPC keep working until you remove it from Citizens.
 */
public final class CitizensImporter {

    public record Outcome(int imported, List<String> skipped) {
    }

    private CitizensImporter() {
    }

    public static Outcome run(File citizensFolder, NpcService service) {
        File file = new File(citizensFolder, "saves.yml");
        List<String> skipped = new ArrayList<>();
        if (!file.isFile()) {
            return new Outcome(0, skipped);
        }
        ConfigurationSection root = YamlConfiguration.loadConfiguration(file).getConfigurationSection("npc");
        int imported = 0;
        if (root == null) {
            return new Outcome(0, skipped);
        }
        for (String key : root.getKeys(false)) {
            Npc npc = read(key, root.getConfigurationSection(key), skipped);
            if (npc == null) {
                continue;
            }
            NpcService.Result r = service.add(npc);
            if (r == NpcService.Result.OK) {
                imported++;
            } else {
                skipped.add("citizens " + key + " (" + r.name().toLowerCase(Locale.ROOT) + ")");
            }
        }
        return new Outcome(imported, skipped);
    }

    static Npc read(String key, ConfigurationSection s, List<String> skipped) {
        if (s == null) {
            return null;
        }
        ConfigurationSection loc = s.getConfigurationSection("traits.location");
        if (loc == null || loc.getString("world", loc.getString("bworld", "")).isEmpty()) {
            skipped.add("citizens " + key + " (no location)");
            return null;
        }
        String name = s.getString("name", "npc" + key);
        String id = "citizens-" + key;
        Npc npc = new Npc(id, new StoredLocation(loc.getString("world", loc.getString("bworld")), loc.getDouble("x"), loc.getDouble("y"),
                loc.getDouble("z"), (float) loc.getDouble("yaw"), (float) loc.getDouble("pitch")), name);
        String type = s.getString("traits.type", "PLAYER").toUpperCase(Locale.ROOT);
        if (type.equals("PLAYER")) {
            npc.kind(Npc.Kind.PLAYER);
            String skin = s.getString("traits.skintrait.skinName", "");
            npc.skin(NpcService.validSkin(skin) ? skin : "");
        } else {
            try {
                EntityType t = EntityType.valueOf(type);
                if (!NpcService.mobAllowed(t)) {
                    skipped.add("citizens " + key + " (entity type " + type.toLowerCase(Locale.ROOT) + " is not allowed)");
                    return null;
                }
                npc.kind(Npc.Kind.MOB);
                npc.mobType(t);
            } catch (IllegalArgumentException e) {
                skipped.add("citizens " + key + " (unknown type " + type.toLowerCase(Locale.ROOT) + ")");
                return null;
            }
        }
        npc.citizensId(key);
        return npc;
    }
}
