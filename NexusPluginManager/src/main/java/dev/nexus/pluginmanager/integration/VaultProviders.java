package dev.nexus.pluginmanager.integration;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Server;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.Set;

/**
 * Reads the Vault providers from the services manager. Kept in its own class so that Vault's classes are only loaded
 * when this class is used, which callers do only when Vault is installed (and guard against a linkage error).
 */
final class VaultProviders {

    private VaultProviders() {
    }

    static void read(Server server, Set<String> permissionSystems, Set<String> economySystems) {
        for (RegisteredServiceProvider<Permission> p : server.getServicesManager().getRegistrations(Permission.class)) {
            permissionSystems.add(system(p.getPlugin().getName(), p.getProvider().getName()));
        }
        for (RegisteredServiceProvider<Economy> p : server.getServicesManager().getRegistrations(Economy.class)) {
            economySystems.add(system(p.getPlugin().getName(), p.getProvider().getName()));
        }
    }

    /** Vault registers bridges to some plugins itself; then the bridge's own name says which system it is. */
    static String system(String plugin, String providerName) {
        boolean bridge = plugin.equalsIgnoreCase("Vault") || plugin.equalsIgnoreCase("VaultUnlocked");
        return bridge && providerName != null && !providerName.isBlank() ? providerName : plugin;
    }
}
