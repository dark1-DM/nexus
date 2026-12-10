package dev.nexus.pluginmanager.integration;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.integration.IntegrationInfo;
import dev.nexus.pluginmanager.PluginInfo;
import dev.nexus.pluginmanager.ServerSnapshot;
import org.bukkit.Server;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Works out the {@link SupportLevel} of every known plugin by running its adapter (if any) against the live server.
 * Levels are computed fresh on each call; nothing is cached or run in the background.
 */
public final class IntegrationManager {

    private final Server server;
    private final NexusAPI nexus;
    private final List<KnownPlugin> known;
    private final Map<String, IntegrationAdapter> adapters = new LinkedHashMap<>();
    private final VerifiedRegistry verified;

    public IntegrationManager(Server server, NexusAPI nexus, List<KnownPlugin> known, List<IntegrationAdapter> adapters,
                              VerifiedRegistry verified) {
        this.server = server;
        this.nexus = nexus;
        this.known = List.copyOf(known);
        adapters.forEach(a -> this.adapters.put(a.id().toLowerCase(Locale.ROOT), a));
        this.verified = verified;
    }

    public List<KnownPlugin> known() {
        return known;
    }

    public Optional<KnownPlugin> find(String id) {
        return known.stream().filter(k -> k.id().equalsIgnoreCase(id)).findFirst();
    }

    /** Evaluates every known plugin. */
    public List<IntegrationStatus> evaluate(ServerSnapshot snapshot) {
        List<IntegrationStatus> out = new ArrayList<>();
        for (KnownPlugin plugin : known) {
            out.add(evaluate(plugin, snapshot));
        }
        return out;
    }

    /** Evaluates one known plugin. */
    public IntegrationStatus evaluate(KnownPlugin plugin, ServerSnapshot snapshot) {
        List<PluginInfo> matches = matching(plugin, snapshot);
        List<String> installed = matches.stream().map(p -> p.name() + " " + p.version()).toList();
        String hook = nexusHook(plugin);
        IntegrationAdapter adapter = adapters.get(plugin.id().toLowerCase(Locale.ROOT));
        PluginInfo main = matches.stream().filter(p -> plugin.pluginNames().stream().anyMatch(n -> n.equalsIgnoreCase(p.name())))
                .findFirst().orElse(matches.isEmpty() ? null : matches.get(0));
        if (main == null) {
            return new IntegrationStatus(plugin, installed, false, SupportLevel.NOT_INSTALLED, List.of(), adapter != null, "", hook);
        }
        if (adapter == null || !main.enabled()) {
            return new IntegrationStatus(plugin, installed, main.enabled(), SupportLevel.DETECTED, List.of(), adapter != null, "", hook);
        }
        List<Check> checks = runAdapter(adapter, new AdapterContext(server, nexus, snapshot, main));
        long passed = checks.stream().filter(Check::passed).count();
        SupportLevel level = passed == 0 ? SupportLevel.DETECTED
                : passed == checks.size() ? SupportLevel.CONNECTED : SupportLevel.PARTIAL;
        String note = "";
        if (level == SupportLevel.CONNECTED) {
            Optional<VerifiedRegistry.Record> proof = verified.proof(plugin.id(), main.version(), adapter.checkCount());
            if (proof.isPresent() && checks.size() == adapter.checkCount()) {
                level = SupportLevel.FULLY_TESTED;
                note = "tested " + proof.get().date() + " on " + proof.get().server();
            } else if (!verified.testedVersions(plugin.id()).isEmpty()) {
                note = "tested on " + String.join(", ", verified.testedVersions(plugin.id())) + ", you run " + main.version();
            }
        }
        return new IntegrationStatus(plugin, installed, true, level, checks, true, note, hook);
    }

    private static List<PluginInfo> matching(KnownPlugin plugin, ServerSnapshot snapshot) {
        List<PluginInfo> out = new ArrayList<>();
        for (PluginInfo info : snapshot.plugins()) {
            boolean named = plugin.pluginNames().stream().anyMatch(n -> n.equalsIgnoreCase(info.name()));
            boolean prefixed = plugin.namePrefixes().stream()
                    .anyMatch(p -> info.name().toLowerCase(Locale.ROOT).startsWith(p.toLowerCase(Locale.ROOT)));
            if (named || prefixed) {
                out.add(info);
            }
        }
        return out;
    }

    private static List<Check> runAdapter(IntegrationAdapter adapter, AdapterContext context) {
        try {
            return adapter.run(context);
        } catch (Exception | LinkageError e) {
            return List.of(new Check("adapter ran", false, e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage())));
        }
    }

    private String nexusHook(KnownPlugin plugin) {
        if (nexus == null || plugin.nexusName().isEmpty()) {
            return "";
        }
        return nexus.integrations().info(plugin.nexusName()).map(IntegrationInfo::state)
                .map(s -> s.name().toLowerCase(Locale.ROOT)).orElse("");
    }
}
