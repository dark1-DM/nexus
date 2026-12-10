package dev.nexus.pluginmanager.command;

import dev.nexus.core.command.CommandContext;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.Placeholders;
import dev.nexus.pluginmanager.NexusPluginManager;
import dev.nexus.pluginmanager.updates.UpdateResult;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** {@code /pm updates [check [plugin]]}: shows or refreshes update information. Nothing is downloaded or installed. */
public final class UpdateCommands {

    private final NexusPluginManager plugin;

    private UpdateCommands(NexusPluginManager plugin) {
        this.plugin = plugin;
    }

    public static void register(NexusPluginManager plugin, NexusCommand cmd) {
        UpdateCommands c = new UpdateCommands(plugin);
        cmd.addSub(SubCommand.of("updates").aliases("update").permission("pluginmanager.updates").executes(c::updates)
                .completes((s, a) -> {
                    if (a.length == 1) {
                        return "check".startsWith(a[0].toLowerCase(Locale.ROOT)) ? List.of("check") : List.of();
                    }
                    if (a.length == 2 && a[0].equalsIgnoreCase("check")) {
                        List<String> names = new ArrayList<>(plugin.updates().sources().keySet());
                        names.add("all");
                        return names.stream().filter(n -> n.toLowerCase(Locale.ROOT).startsWith(a[1].toLowerCase(Locale.ROOT))).toList();
                    }
                    return List.of();
                }));
    }

    private void updates(CommandContext ctx) {
        if (!plugin.updates().enabled()) {
            ctx.reply("updates.disabled");
            return;
        }
        if (ctx.arg(0, "").equalsIgnoreCase("check")) {
            check(ctx);
        } else {
            show(ctx);
        }
    }

    private void show(CommandContext ctx) {
        List<UpdateResult> results = plugin.updates().all();
        if (results.isEmpty()) {
            ctx.reply("updates.none", Placeholders.of("label", ctx.label()));
            return;
        }
        ctx.reply("updates.header", Placeholders.of("count", results.size()));
        long now = System.currentTimeMillis();
        for (UpdateResult r : results) {
            String ago = plugin.nexus().time().formatSeconds(Math.max(0, (now - r.checkedAt()) / 1000));
            ctx.reply("updates.line." + r.status().name().toLowerCase(Locale.ROOT).replace('_', '-'),
                    Placeholders.create().add("plugin", r.plugin()).add("installed", r.installed()).add("latest", r.latest())
                            .add("ago", ago).add("detail", r.detail()));
        }
        ctx.reply("updates.footer");
    }

    private void check(CommandContext ctx) {
        String target = ctx.arg(1, "all");
        Map<String, ?> sources = plugin.updates().sources();
        for (String bad : plugin.updates().invalidSources()) {
            ctx.reply("updates.bad-source", Placeholders.of("plugin", bad));
        }
        List<Plugin> toCheck = new ArrayList<>();
        for (Plugin p : plugin.getServer().getPluginManager().getPlugins()) {
            boolean configured = sources.keySet().stream().anyMatch(k -> k.equalsIgnoreCase(p.getName()));
            if (target.equalsIgnoreCase("all") ? configured : p.getName().equalsIgnoreCase(target)) {
                toCheck.add(p);
            }
        }
        if (toCheck.isEmpty()) {
            ctx.reply(target.equalsIgnoreCase("all") ? "updates.no-sources" : "updates.unknown",
                    Placeholders.of("plugin", target, "label", ctx.label()));
            return;
        }
        ctx.reply("updates.checking", Placeholders.of("count", toCheck.size()));
        List<String[]> names = toCheck.stream().map(p -> new String[]{p.getName(), p.getPluginMeta().getVersion()}).toList();
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            for (String[] n : names) {
                plugin.updates().check(n[0], n[1]);
            }
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                ctx.reply("updates.done", Placeholders.of("count", names.size()));
                show(ctx);
            });
        });
    }
}
