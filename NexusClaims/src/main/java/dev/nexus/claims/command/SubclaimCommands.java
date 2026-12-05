package dev.nexus.claims.command;

import dev.nexus.claims.Claim;
import dev.nexus.claims.ClaimResult;
import dev.nexus.claims.ClaimService;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.SubClaim;
import dev.nexus.claims.TrustLevel;
import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code /claim sub ...} (Stage 5): sub-claims are boxes inside a claim with their own trusted players.
 * Corners come from {@code /claim sub pos1|pos2} (the block you look at, or stand on).
 */
final class SubclaimCommands {

    /** Corners per player: {pos1, pos2}. */
    private static final Map<UUID, Location[]> CORNERS = new ConcurrentHashMap<>();

    private SubclaimCommands() {
    }

    static void forget(UUID player) {
        CORNERS.remove(player);
    }

    static void register(NexusClaims plugin, NexusCommand cmd) {
        cmd.addSub(SubCommand.of("sub").aliases("subclaim", "subclaims").permission("nexusclaims.command.subclaim")
                .playerOnly().executes(ctx -> run(plugin, ctx))
                .completes((sender, args) -> complete(plugin, sender instanceof Player p ? p : null, args)));
    }

    private static void run(NexusClaims plugin, CommandContext ctx) {
        Player p = ctx.player();
        MessageBundle msg = plugin.messages();
        ClaimService claims = plugin.claims();
        String action = ctx.size() == 0 ? "list" : ctx.arg(0).toLowerCase(Locale.ROOT);
        if (action.equals("pos1") || action.equals("pos2")) {
            Block target = p.getTargetBlockExact(6);
            Location at = target != null ? target.getLocation() : p.getLocation().getBlock().getLocation();
            Location[] corners = CORNERS.computeIfAbsent(p.getUniqueId(), k -> new Location[2]);
            corners[action.equals("pos1") ? 0 : 1] = at;
            msg.send(p, "subclaim.corner", Placeholders.create().add("corner", action.equals("pos1") ? 1 : 2)
                    .add("x", at.getBlockX()).add("y", at.getBlockY()).add("z", at.getBlockZ()));
            return;
        }
        Claim c = claims.claimAt(p.getLocation());
        if (c == null) {
            msg.send(p, "error.not-claimed");
            return;
        }
        Placeholders base = Placeholders.create().add("claim", c.name());
        switch (action) {
            case "list" -> {
                if (c.subclaims().isEmpty()) {
                    msg.send(p, "subclaim.none", base);
                    return;
                }
                msg.send(p, "subclaim.list-header", base.add("count", c.subclaims().size()));
                for (SubClaim s : c.subclaims()) {
                    msg.send(p, "subclaim.list-entry", ph(s));
                }
            }
            case "info" -> {
                SubClaim s = c.subclaimAt(p.getLocation());
                if (s == null) {
                    msg.send(p, "subclaim.not-in", base);
                    return;
                }
                msg.send(p, "subclaim.info", ph(s));
            }
            case "create" -> {
                if (ctx.size() < 2) {
                    msg.send(p, "subclaim.usage");
                    return;
                }
                Location[] corners = CORNERS.get(p.getUniqueId());
                if (corners == null || corners[0] == null || corners[1] == null
                        || !corners[0].getWorld().equals(corners[1].getWorld())
                        || !corners[0].getWorld().getName().equals(c.world())) {
                    msg.send(p, "subclaim.need-corners");
                    return;
                }
                boolean full = plugin.settingsFile().getBoolean("subclaims.full-height", false);
                int minY = full ? p.getWorld().getMinHeight() : corners[0].getBlockY();
                int maxY = full ? p.getWorld().getMaxHeight() - 1 : corners[1].getBlockY();
                String name = ctx.joined(1);
                ClaimResult r = claims.createSubclaim(p, c, name, corners[0].getBlockX(), minY, corners[0].getBlockZ(),
                        corners[1].getBlockX(), maxY, corners[1].getBlockZ());
                send(plugin, p, r, c, c.subclaim(name), name);
                if (r == ClaimResult.SUB_CREATED) {
                    CORNERS.remove(p.getUniqueId());
                }
            }
            case "delete", "remove" -> withSub(plugin, p, c, ctx, 1, s -> send(plugin, p,
                    claims.deleteSubclaim(p, c, s), c, s, s.name()));
            case "restrict" -> withSub(plugin, p, c, ctx, 1, s -> {
                boolean value = ctx.size() >= 3 ? ctx.arg(2).equalsIgnoreCase("on") || ctx.arg(2).equalsIgnoreCase("true")
                        : !s.restricted();
                send(plugin, p, claims.setSubclaimRestricted(p, c, s, value), c, s, s.name());
            });
            case "trust" -> withSub(plugin, p, c, ctx, 1, s -> {
                if (ctx.size() < 3) {
                    msg.send(p, "subclaim.usage");
                    return;
                }
                TrustLevel level = ctx.size() >= 4 ? TrustLevel.parse(ctx.arg(3)) : TrustLevel.BUILD;
                if (level == null || level == TrustLevel.MANAGER) {
                    msg.send(p, "subclaim.bad-level");
                    return;
                }
                ClaimCommands.withPlayer(plugin, p, ctx.arg(2), (uuid, name) -> send(plugin, p,
                        claims.trustSubclaim(p, c, s, uuid, name, level), c, s, s.name(),
                        Placeholders.create().add("player", name).add("level", level.id())));
            });
            case "untrust" -> withSub(plugin, p, c, ctx, 1, s -> {
                if (ctx.size() < 3) {
                    msg.send(p, "subclaim.usage");
                    return;
                }
                Claim.Member m = s.members().values().stream().filter(x -> x.name().equalsIgnoreCase(ctx.arg(2)))
                        .findFirst().orElse(null);
                if (m == null) {
                    msg.send(p, "trust.not-trusted", Placeholders.of("player", ctx.arg(2)));
                    return;
                }
                send(plugin, p, claims.untrustSubclaim(p, c, s, m.uuid()), c, s, s.name(),
                        Placeholders.create().add("player", m.name()));
            });
            default -> msg.send(p, "subclaim.usage");
        }
    }

    private static void withSub(NexusClaims plugin, Player p, Claim c, CommandContext ctx, int index,
                                java.util.function.Consumer<SubClaim> action) {
        SubClaim s = ctx.size() > index ? c.subclaim(ctx.arg(index)) : c.subclaimAt(p.getLocation());
        if (s == null) {
            plugin.messages().send(p, "subclaim.not-found", Placeholders.of("name", ctx.size() > index ? ctx.arg(index) : ""));
            return;
        }
        action.accept(s);
    }

    private static void send(NexusClaims plugin, Player p, ClaimResult r, Claim c, SubClaim s, String name) {
        send(plugin, p, r, c, s, name, Placeholders.create());
    }

    private static void send(NexusClaims plugin, Player p, ClaimResult r, Claim c, SubClaim s, String name,
                             Placeholders extra) {
        Placeholders ph = s == null ? Placeholders.create().add("name", name) : ph(s);
        ph.add("max", plugin.settingsFile().getInt("subclaims.max-per-claim", 20)).addAll(extra);
        ClaimCommands.report(plugin, p, r, c, ph);
        if (r.success() && r != ClaimResult.TRUSTED && r != ClaimResult.UNTRUSTED) {
            plugin.nexus().audit().record(p, plugin, "claims.sub." + r.name().toLowerCase(Locale.ROOT).replace("sub_", ""),
                    c.name(), name);
        }
    }

    static Placeholders ph(SubClaim s) {
        List<String> names = new ArrayList<>();
        s.members().values().forEach(m -> names.add(m.name() + " (" + m.level().id() + ")"));
        return Placeholders.create().add("name", s.name()).add("area", s.area())
                .add("restricted", s.restricted() ? "yes" : "no")
                .add("members", names.isEmpty() ? "-" : String.join(", ", names))
                .add("member_count", s.members().size());
    }

    private static List<String> complete(NexusClaims plugin, Player p, String[] args) {
        if (args.length == 1) {
            return List.of("list", "info", "pos1", "pos2", "create", "delete", "trust", "untrust", "restrict");
        }
        Claim c = p == null ? null : plugin.claims().claimAt(p.getLocation());
        if (args.length == 2 && c != null && !List.of("create", "pos1", "pos2", "list", "info")
                .contains(args[0].toLowerCase(Locale.ROOT))) {
            return c.subclaims().stream().map(SubClaim::name).toList();
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("restrict")) {
            return List.of("on", "off");
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("trust")) {
            return plugin.getServer().getOnlinePlayers().stream().map(Player::getName).toList();
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("trust")) {
            return List.of("access", "container", "build");
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("untrust") && c != null) {
            SubClaim s = c.subclaim(args[1]);
            return s == null ? List.of() : s.members().values().stream().map(Claim.Member::name).toList();
        }
        return List.of();
    }
}
