package dev.nexus.pluginmanager.integration.adapter;

import dev.nexus.pluginmanager.integration.AdapterContext;
import dev.nexus.pluginmanager.integration.Check;
import dev.nexus.pluginmanager.integration.IntegrationAdapter;
import net.luckperms.api.LuckPerms;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.ArrayList;
import java.util.List;

/**
 * LuckPerms, read through its documented API ({@code net.luckperms.api.LuckPerms} from the services manager): its
 * version, its API version, its server name and the groups it has loaded. Read-only.
 */
public final class LuckPermsAdapter implements IntegrationAdapter {

    @Override
    public String id() {
        return "LuckPerms";
    }

    @Override
    public int checkCount() {
        return 4;
    }

    @Override
    public List<Check> run(AdapterContext context) {
        List<Check> out = new ArrayList<>();
        RegisteredServiceProvider<LuckPerms> registration = context.server().getServicesManager().getRegistration(LuckPerms.class);
        out.add(new Check("API registered with the server", registration != null,
                registration == null ? "no LuckPerms service" : "registered"));
        if (registration == null) {
            return out;
        }
        LuckPerms api = registration.getProvider();
        out.add(new Check("version and API version readable", true,
                api.getPluginMetadata().getVersion() + ", API " + api.getPluginMetadata().getApiVersion()));
        out.add(new Check("server name readable", true, api.getServerName()));
        out.add(new Check("loaded groups readable", true, api.getGroupManager().getLoadedGroups().size() + " groups loaded"));
        return out;
    }
}
