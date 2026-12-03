package dev.nexus.economy.vault;

import dev.nexus.economy.NexusEconomy;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;

import java.util.ArrayList;
import java.util.List;

/** Registers NexusEconomy with Vault's service manager. Only loaded when Vault is installed. */
public final class VaultHook {

    private final NexusEconomy plugin;
    private NexusVaultEconomy economy;

    public VaultHook(NexusEconomy plugin) {
        this.plugin = plugin;
    }

    /** {@code preferred}: highest priority (provider: nexus); otherwise lowest, so any other economy plugin wins. */
    public void register(boolean preferred) {
        economy = new NexusVaultEconomy(plugin);
        plugin.getServer().getServicesManager().register(Economy.class, economy, plugin,
                preferred ? ServicePriority.Highest : ServicePriority.Lowest);
    }

    public void unregister() {
        if (economy != null) {
            plugin.getServer().getServicesManager().unregister(Economy.class, economy);
            economy = null;
        }
    }

    /** True when Vault hands out NexusEconomy to other plugins. */
    public boolean isActive() {
        RegisteredServiceProvider<Economy> top = plugin.getServer().getServicesManager().getRegistration(Economy.class);
        return economy != null && top != null && top.getProvider() == economy;
    }

    /** Name of the economy Vault hands out, or null. */
    public String activeName() {
        RegisteredServiceProvider<Economy> top = plugin.getServer().getServicesManager().getRegistration(Economy.class);
        return top == null ? null : top.getProvider().getName();
    }

    /** The other economy plugins registered with Vault (for the duplicate-economy warning and imports). */
    public List<Economy> others() {
        List<Economy> out = new ArrayList<>();
        for (RegisteredServiceProvider<Economy> r : plugin.getServer().getServicesManager().getRegistrations(Economy.class)) {
            if (r.getProvider() != economy) {
                out.add(r.getProvider());
            }
        }
        return out;
    }
}
