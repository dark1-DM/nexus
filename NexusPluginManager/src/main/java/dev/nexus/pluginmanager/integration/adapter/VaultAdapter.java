package dev.nexus.pluginmanager.integration.adapter;

import dev.nexus.pluginmanager.integration.AdapterContext;
import dev.nexus.pluginmanager.integration.Check;
import dev.nexus.pluginmanager.integration.IntegrationAdapter;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicesManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Vault, read through Bukkit's services manager: the economy and permission providers other plugins registered with
 * Vault's API types, and whether the provider currently in use reports itself enabled. Nothing is called that changes
 * balances or permissions.
 */
public final class VaultAdapter implements IntegrationAdapter {

    @Override
    public String id() {
        return "Vault";
    }

    @Override
    public int checkCount() {
        return 5;
    }

    @Override
    public List<Check> run(AdapterContext context) {
        ServicesManager services = context.server().getServicesManager();
        List<Check> out = new ArrayList<>();

        java.util.Collection<RegisteredServiceProvider<Economy>> economies = services.getRegistrations(Economy.class);
        out.add(new Check("economy services readable", true, economies.size() + " registered"));
        RegisteredServiceProvider<Economy> economy = services.getRegistration(Economy.class);
        out.add(new Check("an economy provider is in use", economy != null,
                economy == null ? "none registered" : economy.getProvider().getName() + " from " + economy.getPlugin().getName()));
        out.add(new Check("the economy provider in use is enabled", economy != null && economy.getProvider().isEnabled(),
                economy == null ? "no provider" : String.valueOf(economy.getProvider().isEnabled())));

        RegisteredServiceProvider<Permission> permission = services.getRegistration(Permission.class);
        out.add(new Check("a permission provider is in use", permission != null,
                permission == null ? "none registered" : permission.getProvider().getName() + " from " + permission.getPlugin().getName()));
        out.add(new Check("the permission provider in use is enabled", permission != null && permission.getProvider().isEnabled(),
                permission == null ? "no provider" : String.valueOf(permission.getProvider().isEnabled())));
        return out;
    }
}
