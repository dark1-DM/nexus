package dev.nexus.permissions.roles;

import dev.nexus.permissions.PermissionsManager;
import dev.nexus.permissions.PermissionsManager.Result;
import dev.nexus.permissions.model.PermNode;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

/** The role templates from roles.yml and the code that turns one into a real group. */
public final class RoleTemplates {

    /** Expands to every {@code <plugin>.admin} permission of the installed Nexus plugins. */
    public static final String ALL_ADMIN = "@admin";
    private static final Pattern ADMIN_NODE = Pattern.compile("nexus[a-z]+\\.admin");

    public record Template(String id, String name, Material icon, int weight, String prefix, List<String> description,
                           List<String> permissions) {
        public Template {
            description = List.copyOf(description);
            permissions = List.copyOf(permissions);
        }
    }

    private final Map<String, Template> templates = new LinkedHashMap<>();

    public static RoleTemplates parse(ConfigurationSection root, java.util.logging.Logger log) {
        RoleTemplates out = new RoleTemplates();
        ConfigurationSection section = root == null ? null : root.getConfigurationSection("templates");
        if (section == null) {
            return out;
        }
        for (String id : section.getKeys(false)) {
            ConfigurationSection t = section.getConfigurationSection(id);
            if (t == null) {
                continue;
            }
            Material icon = Material.matchMaterial(t.getString("icon", "NAME_TAG"));
            if (icon == null || !icon.isItem()) {
                log.warning("roles.yml: template '" + id + "' has an unknown icon '" + t.getString("icon") + "', using a name tag.");
                icon = Material.NAME_TAG;
            }
            String key = id.toLowerCase(Locale.ROOT);
            out.templates.put(key, new Template(key, t.getString("name", id), icon, t.getInt("weight", 0),
                    t.getString("prefix", ""), t.getStringList("description"), t.getStringList("permissions")));
        }
        return out;
    }

    public List<Template> all() {
        return List.copyOf(templates.values());
    }

    public Optional<Template> get(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(templates.get(id.toLowerCase(Locale.ROOT)));
    }

    /** The nodes a template grants, with {@code @admin} expanded against the permissions known to the server. */
    public static List<PermNode> nodes(Template template, PermissionsManager manager) {
        List<PermNode> out = new ArrayList<>();
        for (String raw : template.permissions()) {
            String entry = raw.strip();
            boolean value = true;
            if (entry.startsWith("-")) {
                value = false;
                entry = entry.substring(1).strip();
            }
            if (entry.equalsIgnoreCase(ALL_ADMIN)) {
                for (String key : new TreeSet<>(manager.knownPermissions())) {
                    if (ADMIN_NODE.matcher(key).matches()) {
                        out.add(PermNode.of(key, value));
                    }
                }
            } else if (!entry.isEmpty()) {
                out.add(PermNode.of(entry.toLowerCase(Locale.ROOT), value));
            }
        }
        return out;
    }

    /** Nodes of the template the actor may not allow, so the role is not created half-empty. */
    public static List<RoleGuard.Refusal> refused(Template template, PermissionsManager manager, RoleGuard guard,
                                                  org.bukkit.command.CommandSender actor) {
        return template == null ? List.of() : guard.refused(actor, nodes(template, manager));
    }

    /** Creates the group and applies the template's prefix, icon and permissions one after the other. */
    public static CompletableFuture<Result> create(PermissionsManager manager, String name, Template template) {
        String key = name.toLowerCase(Locale.ROOT);
        int weight = template == null ? 0 : template.weight();
        CompletableFuture<Result> chain = manager.createGroup(key, weight);
        if (template == null) {
            return chain;
        }
        if (!template.prefix().isBlank()) {
            chain = then(chain, () -> manager.setGroupNode(key, PermNode.prefix(Math.max(0, weight), template.prefix())));
        }
        chain = then(chain, () -> manager.setGroupNode(key, PermNode.meta("icon", template.icon().name().toLowerCase(Locale.ROOT))));
        for (PermNode node : nodes(template, manager)) {
            chain = then(chain, () -> manager.setGroupNode(key, node));
        }
        return chain;
    }

    private static CompletableFuture<Result> then(CompletableFuture<Result> previous, java.util.function.Supplier<CompletableFuture<Result>> next) {
        return previous.thenCompose(r -> r == Result.OK || r == Result.UNCHANGED ? next.get() : CompletableFuture.completedFuture(r));
    }
}
