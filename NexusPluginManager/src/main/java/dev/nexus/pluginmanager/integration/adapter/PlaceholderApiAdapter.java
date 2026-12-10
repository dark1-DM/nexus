package dev.nexus.pluginmanager.integration.adapter;

import dev.nexus.pluginmanager.integration.AdapterContext;
import dev.nexus.pluginmanager.integration.Check;
import dev.nexus.pluginmanager.integration.IntegrationAdapter;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.OfflinePlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * PlaceholderAPI, read through its public static API: the registered expansion identifiers, whether NexusCore's
 * {@code nexus} expansion is among them, and whether {@code %nexus_core_modules%} resolves to the real module count.
 */
public final class PlaceholderApiAdapter implements IntegrationAdapter {

    @Override
    public String id() {
        return "PlaceholderAPI";
    }

    @Override
    public int checkCount() {
        return 3;
    }

    @Override
    public List<Check> run(AdapterContext context) {
        List<Check> out = new ArrayList<>();
        out.add(new Check("registered expansions readable", true, PlaceholderAPI.getRegisteredIdentifiers().size() + " identifiers"));
        boolean registered = PlaceholderAPI.isRegistered("nexus");
        out.add(new Check("the Nexus expansion is registered", registered, registered ? "nexus" : "not registered"));
        String expected = String.valueOf(context.nexus().modules().all().size());
        OfflinePlayer anyone = context.server().getOfflinePlayer(new UUID(0L, 0L));
        String actual = PlaceholderAPI.setPlaceholders(anyone, "%nexus_core_modules%");
        out.add(new Check("%nexus_core_modules% resolves", expected.equals(actual), "expected " + expected + ", got " + actual));
        return out;
    }
}
