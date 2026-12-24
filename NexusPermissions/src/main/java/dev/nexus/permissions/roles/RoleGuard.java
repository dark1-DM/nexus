package dev.nexus.permissions.roles;

import dev.nexus.permissions.model.PermNode;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Stops a role editor from handing out more than they have themselves.
 * <p>
 * Whoever holds {@code nexusperms.command.roles} can allow permissions on roles. Without a check that is a way to
 * promote oneself: allow {@code *} on a role one is a member of. With the guard on, a person who is not an operator and does
 * not hold {@code nexusperms.admin} can only <em>allow</em> a permission they have themselves, and never the permission
 * system's own nodes or a global wildcard. Denying is always allowed because it only takes things away. Taking a denial away is
 * checked like an allow, because a parent role may allow the permission and the denial was what stopped it.
 * The console is never limited.
 */
public final class RoleGuard {

    public static final String BYPASS = "nexusperms.admin";

    /** Why a node was refused. */
    public enum Reason { NOT_HELD, SENSITIVE }

    /** One refused node. */
    public record Refusal(PermNode node, Reason reason) {
    }

    private final boolean enabled;

    public RoleGuard(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    /** True for the global wildcard and everything that edits permissions. */
    public static boolean sensitive(String key) {
        String k = key.toLowerCase(Locale.ROOT);
        return k.equals("*") || k.equals("**") || k.startsWith("nexusperms.");
    }

    /** True when the actor may grant anything (console, operator, or holder of {@code nexusperms.admin}). */
    public boolean unrestricted(CommandSender actor) {
        return !enabled || !(actor instanceof Player p) || p.isOp() || p.hasPermission(BYPASS);
    }

    /** The reason this node can't be allowed by the actor, or null. A denying node is always fine; callers check an unset denial as {@code PermNode.of(key, true)}. */
    public Reason check(CommandSender actor, PermNode node) {
        if (!node.isPermission() || !node.value() || unrestricted(actor)) {
            return null;
        }
        if (sensitive(node.key())) {
            return Reason.SENSITIVE;
        }
        return actor.hasPermission(node.key()) ? null : Reason.NOT_HELD;
    }

    /** Every node of the collection the actor may not allow. */
    public List<Refusal> refused(CommandSender actor, Collection<PermNode> nodes) {
        List<Refusal> out = new ArrayList<>();
        for (PermNode node : nodes) {
            Reason reason = check(actor, node);
            if (reason != null) {
                out.add(new Refusal(node, reason));
            }
        }
        return out;
    }
}
