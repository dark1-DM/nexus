package dev.nexus.panels;

import dev.nexus.bank.Amounts;
import dev.nexus.bank.BankService;
import org.bukkit.Bukkit;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** The one place that touches NexusBank; only loaded when that plugin runs. */
public final class BankSource {

    private BankSource() {
    }

    /** The player's bank balance as text, or null when the bank is not running. */
    public static CompletableFuture<String> balance(UUID id) {
        var registration = Bukkit.getServicesManager().getRegistration(BankService.class);
        if (registration == null || !registration.getProvider().ready()) {
            return CompletableFuture.completedFuture(null);
        }
        return registration.getProvider().balance(id).thenApply(Amounts::format);
    }
}
