package dev.nexus.vaults;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/** One open vault page. There is at most one per page on a server, and at most one viewer. Main thread only. */
final class Vault implements InventoryHolder {

    final String owner;
    final int page;
    final UUID lane;
    Inventory inventory;
    UUID viewer;
    String viewerName = "";
    BooleanSupplier canPut = () -> false;
    BooleanSupplier canTake = () -> false;
    boolean loaded;
    boolean saveScheduled;
    /** The last write failed, so it has to be tried again. */
    boolean failed;
    /** What was stored at the last save, to say what moved. */
    Map<String, Integer> counts = Map.of();
    CompletableFuture<Void> writes = CompletableFuture.completedFuture(null);
    int writesStarted;

    Vault(String owner, int page, UUID lane) {
        this.owner = owner;
        this.page = page;
        this.lane = lane;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
