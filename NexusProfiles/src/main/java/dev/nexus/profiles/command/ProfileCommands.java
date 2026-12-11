package dev.nexus.profiles.command;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.PlayerArgs;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.profiles.NexusProfiles;
import dev.nexus.profiles.Privacy;
import dev.nexus.profiles.ProfileService;
import dev.nexus.profiles.menu.ProfileMenu;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** /profile [player], bio, privacy, showcase add|remove|clear, reload. */
public final class ProfileCommands {

    private ProfileCommands() {
    }

    public static void registerAll(NexusProfiles plugin) {
        MessageBundle msg = plugin.messages();
        ProfileService service = plugin.service();
        NexusCommand cmd = plugin.nexus().commands().create(plugin, plugin.settingsFile(), "profile", "profile", List.of("pf", "whois"), "nexusprofiles.use", msg);
        if (cmd == null) {
            return;
        }
        cmd.defaultAction(ctx -> {
            if (ctx.isPlayer()) {
                show(plugin, ctx.player(), ctx.player().getUniqueId(), ctx.player().getName());
            } else {
                cmd.execute(ctx.sender(), ctx.label(), new String[]{"help"});
            }
        });
        cmd.addSub(SubCommand.of("bio").playerOnly().minArgs(1).executes(ctx -> {
            String text = ctx.arg(0).equalsIgnoreCase("clear") && ctx.size() == 1 ? "" : ctx.joined(0);
            service.setBio(ctx.player().getUniqueId(), text).thenAccept(clean -> main(plugin, () ->
                    msg.send(ctx.player(), clean.isEmpty() ? "bio.cleared" : "bio.set", Placeholders.of("bio", clean))));
        }));
        cmd.addSub(SubCommand.of("privacy").playerOnly().minArgs(1).executes(ctx -> {
            Privacy p = Privacy.parse(ctx.arg(0), null);
            if (p == null) {
                ctx.reply("privacy.usage");
                return;
            }
            service.setPrivacy(ctx.player().getUniqueId(), p).thenRun(() -> main(plugin, () ->
                    msg.send(ctx.player(), "privacy.set", Placeholders.of("privacy", p.name().toLowerCase(Locale.ROOT)))));
        }).completes((s, args) -> args.length == 1 ? List.of("public", "friends", "private") : List.of()));
        cmd.addSub(SubCommand.of("showcase").playerOnly().minArgs(1).executes(ctx -> {
            UUID id = ctx.player().getUniqueId();
            switch (ctx.arg(0).toLowerCase(Locale.ROOT)) {
                case "add" -> service.addShowcase(id, ctx.player().getInventory().getItemInMainHand()).thenAccept(ok -> main(plugin, () ->
                        msg.send(ctx.player(), ok ? "showcase.added" : "showcase.cannot-add")));
                case "remove" -> {
                    var n = ctx.intArg(1, 1, 10);
                    if (n.isEmpty()) {
                        ctx.reply("showcase.usage");
                        return;
                    }
                    service.removeShowcase(id, n.getAsInt()).thenAccept(ok -> main(plugin, () ->
                            msg.send(ctx.player(), ok ? "showcase.removed" : "showcase.no-slot")));
                }
                case "clear" -> service.clearShowcase(id).thenRun(() -> main(plugin, () -> msg.send(ctx.player(), "showcase.cleared")));
                default -> ctx.reply("showcase.usage");
            }
        }).completes((s, args) -> args.length == 1 ? List.of("add", "remove", "clear") : List.of()));
        cmd.addSub(SubCommand.of("reload").permission("nexusprofiles.admin.reload").executes(ctx -> {
            plugin.reload();
            ctx.reply("info.reloaded");
        }));
        cmd.fallback(ctx -> {
            if (!ctx.isPlayer()) {
                return;
            }
            PlayerArgs.resolve(plugin, plugin.nexus(), ctx.sender(), ctx.arg(0), (uuid, name) -> show(plugin, ctx.player(), uuid, name));
        }, (s, args) -> args.length == 1 ? PlayerArgs.online(plugin, args[0]) : List.of());
        plugin.nexus().commands().register(cmd);
    }

    /** Looks the profile up and opens it on the main thread (or tells why it cannot be seen). */
    public static void show(NexusProfiles plugin, Player viewer, UUID target, String name) {
        plugin.service().view(viewer, target, name).thenAccept(view -> main(plugin, () -> {
            if (!viewer.isOnline()) {
                return;
            }
            if (!view.allowed()) {
                plugin.messages().send(viewer, "denied." + view.reason(), Placeholders.of("player", view.name()));
            } else {
                new ProfileMenu(plugin, view).open(viewer);
            }
        }));
    }

    private static void main(NexusProfiles plugin, Runnable r) {
        plugin.getServer().getScheduler().runTask(plugin, r);
    }
}
