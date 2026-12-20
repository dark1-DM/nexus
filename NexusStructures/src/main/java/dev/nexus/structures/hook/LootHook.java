package dev.nexus.structures.hook;

import dev.nexus.loot.LootContext;
import dev.nexus.loot.LootResult;
import dev.nexus.loot.LootService;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;

import java.util.List;

public final class LootHook implements LootFiller {

    private final LootService loot;

    public LootHook() {
        this.loot = Bukkit.getServicesManager().load(LootService.class);
    }

    public boolean available() {
        return loot != null;
    }

    @Override
    public boolean has(String table) {
        return loot != null && loot.table(table) != null;
    }

    @Override
    public List<ItemStack> roll(String table, String world) {
        if (loot == null) {
            return List.of();
        }
        LootResult r = loot.roll(table, LootContext.plain(world, 0));
        return r.bundle().itemCopies();
    }

    public LootService service() {
        return loot;
    }
}
