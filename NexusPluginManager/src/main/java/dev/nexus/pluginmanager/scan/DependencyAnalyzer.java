package dev.nexus.pluginmanager.scan;

import dev.nexus.pluginmanager.DependencyIssue;
import dev.nexus.pluginmanager.DependencyIssue.Type;
import dev.nexus.pluginmanager.JarDescriptor;
import dev.nexus.pluginmanager.PluginInfo;
import dev.nexus.pluginmanager.ServerSnapshot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Checks a {@link ServerSnapshot} for dependency problems using only what plugins declare in their descriptors.
 * It does not know which versions of a dependency a plugin can work with, because descriptors do not say.
 */
public final class DependencyAnalyzer {

    private DependencyAnalyzer() {
    }

    /** Every issue in the snapshot, problems first, in plugin order. */
    public static List<DependencyIssue> analyze(ServerSnapshot snapshot) {
        List<DependencyIssue> problems = new ArrayList<>();
        List<DependencyIssue> notes = new ArrayList<>();
        for (PluginInfo plugin : snapshot.plugins()) {
            if (!plugin.enabled()) {
                problems.add(new DependencyIssue(Type.PLUGIN_DISABLED, plugin.name(), "",
                        "installed but not enabled"));
            }
            for (String dep : plugin.hardDepends()) {
                var found = snapshot.resolve(dep);
                if (found.isEmpty()) {
                    problems.add(new DependencyIssue(Type.MISSING_REQUIRED, plugin.name(), dep,
                            "requires " + dep + ", which is not installed"));
                } else if (!found.get().enabled()) {
                    problems.add(new DependencyIssue(Type.DISABLED_REQUIRED, plugin.name(), found.get().name(),
                            "requires " + found.get().name() + ", which is installed but not enabled"));
                }
            }
            for (String dep : plugin.softDepends()) {
                if (snapshot.resolve(dep).isEmpty()) {
                    notes.add(new DependencyIssue(Type.SOFT_MISSING, plugin.name(), dep,
                            "optional dependency " + dep + " is not installed"));
                }
            }
        }
        for (JarDescriptor jar : snapshot.jars()) {
            if (snapshot.exact(jar.name()).isPresent()) {
                continue;
            }
            List<String> missing = jar.hardDepends().stream().filter(d -> snapshot.resolve(d).isEmpty()).toList();
            String detail = missing.isEmpty()
                    ? jar.file() + " declares plugin " + jar.name() + " but the server did not load it"
                    : jar.file() + " declares plugin " + jar.name() + " but the server did not load it; missing required: "
                            + String.join(", ", missing);
            problems.add(new DependencyIssue(Type.JAR_NOT_LOADED, jar.name(), String.join(", ", missing), detail));
        }
        problems.addAll(cycles(snapshot));
        problems.addAll(notes);
        return problems;
    }

    /** Names of loaded plugins that list {@code name} as a required ({@code hard}) or optional dependency. */
    public static List<String> requiredBy(ServerSnapshot snapshot, String name, boolean hard) {
        List<String> out = new ArrayList<>();
        PluginInfo target = snapshot.resolve(name).orElse(null);
        for (PluginInfo plugin : snapshot.plugins()) {
            List<String> deps = hard ? plugin.hardDepends() : plugin.softDepends();
            for (String dep : deps) {
                boolean same = dep.equalsIgnoreCase(name)
                        || (target != null && (dep.equalsIgnoreCase(target.name())
                        || target.provides().stream().anyMatch(dep::equalsIgnoreCase)));
                if (same) {
                    out.add(plugin.name());
                    break;
                }
            }
        }
        return out;
    }

    /** Circular chains of required dependencies among loaded plugins; each circle is reported once. */
    private static List<DependencyIssue> cycles(ServerSnapshot snapshot) {
        Map<String, List<String>> graph = new HashMap<>();
        Map<String, String> display = new HashMap<>();
        for (PluginInfo plugin : snapshot.plugins()) {
            String key = plugin.name().toLowerCase(Locale.ROOT);
            display.put(key, plugin.name());
            List<String> edges = new ArrayList<>();
            for (String dep : plugin.hardDepends()) {
                snapshot.resolve(dep).ifPresent(found -> edges.add(found.name().toLowerCase(Locale.ROOT)));
            }
            graph.put(key, edges);
        }
        List<DependencyIssue> out = new ArrayList<>();
        Set<String> done = new HashSet<>();
        Set<String> reported = new HashSet<>();
        for (String start : graph.keySet().stream().sorted().toList()) {
            walk(start, graph, display, new LinkedHashSet<>(), done, reported, out);
        }
        return out;
    }

    private static void walk(String node, Map<String, List<String>> graph, Map<String, String> display,
                             LinkedHashSet<String> path, Set<String> done, Set<String> reported, List<DependencyIssue> out) {
        if (done.contains(node)) {
            return;
        }
        if (path.contains(node)) {
            List<String> chain = new ArrayList<>(path);
            List<String> circle = chain.subList(chain.indexOf(node), chain.size());
            List<String> sorted = circle.stream().sorted().toList();
            if (reported.add(String.join(",", sorted))) {
                List<String> names = new ArrayList<>(circle.stream().map(display::get).toList());
                names.add(display.get(node));
                String text = String.join(" -> ", names);
                out.add(new DependencyIssue(Type.CYCLE, display.get(node), text, "circular required dependencies: " + text));
            }
            return;
        }
        path.add(node);
        for (String next : graph.getOrDefault(node, List.of())) {
            walk(next, graph, display, path, done, reported, out);
        }
        path.remove(node);
        done.add(node);
    }
}
