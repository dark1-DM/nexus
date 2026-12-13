package dev.nexus.portals.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.StoredLocation;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.portals.Destination;
import dev.nexus.portals.NexusPortals;
import dev.nexus.portals.Portal;
import dev.nexus.portals.PortalListener;
import dev.nexus.portals.PortalService;
import dev.nexus.portals.command.PortalCommands;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/** Edits one portal. Every click is saved at once. */
public final class PortalEditorMenu extends Menu {

    private static final int[] COOLDOWNS = {0, 3, 10, 30, 60, 300, 3600};
    private static final int[] WARMUPS = {0, 1, 3, 5};
    private static final String[] PARTICLES = {"", "PORTAL", "END_ROD", "FLAME", "SOUL_FIRE_FLAME", "WITCH", "HAPPY_VILLAGER", "ENCHANT"};

    private final NexusPortals plugin;
    private final MenuTemplate template;
    private final String name;

    public PortalEditorMenu(NexusPortals plugin, String name) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("editor")), name);
    }

    private PortalEditorMenu(NexusPortals plugin, MenuTemplate template, String name) {
        super(plugin, template.title(Placeholders.of("name", name)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.name = name;
        template.configure(this);
        permission("nexusportals.admin.edit");
    }

    private PortalService svc() {
        return plugin.portals();
    }

    private void ask(Player player, String key, Function<String, PortalService.Result> apply) {
        player.closeInventory();
        String prompt = plugin.messages().text("editor.prompt-" + key, "Type a value:", player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(text -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (text.isPresent()) {
                var r = apply.apply(text.get().trim());
                plugin.messages().send(player, r == PortalService.Result.OK ? "editor.saved" : "editor.bad-value");
            }
            if (player.isOnline()) {
                open(player);
            }
        }));
    }

    private static int next(int[] steps, int current) {
        for (int i = 0; i < steps.length; i++) {
            if (steps[i] == current) {
                return steps[(i + 1) % steps.length];
            }
        }
        return steps[0];
    }

    @Override
    protected void render() {
        Portal p = svc().get(name);
        if (p == null) {
            return;
        }
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("dest-here", c -> {
            svc().setDestination(name, Destination.at(StoredLocation.of(c.player().getLocation())));
            refresh();
        });
        actions.put("dest-world", c -> ask(c.player(), "world", t -> {
            var w = plugin.getServer().getWorld(t);
            return w == null ? PortalService.Result.BAD_VALUE : svc().setDestination(name, Destination.world(w.getName()));
        }));
        actions.put("dest-spawn", c -> ask(c.player(), "spawn", t -> plugin.spawnNames().contains(t.toLowerCase(Locale.ROOT))
                ? svc().setDestination(name, Destination.spawn(t.toLowerCase(Locale.ROOT))) : PortalService.Result.BAD_VALUE));
        actions.put("cooldown", c -> {
            svc().setCooldown(name, next(COOLDOWNS, p.cooldownSeconds()));
            refresh();
        });
        actions.put("warmup", c -> {
            svc().setWarmup(name, next(WARMUPS, p.warmupSeconds()));
            refresh();
        });
        actions.put("safe", c -> {
            svc().setSafeCheck(name, !p.safeCheck());
            refresh();
        });
        actions.put("enabled", c -> {
            svc().setEnabled(name, !p.enabled());
            refresh();
        });
        actions.put("particle", c -> {
            String now = p.particle();
            String next = PARTICLES[0];
            for (int i = 0; i < PARTICLES.length; i++) {
                if (PARTICLES[i].equalsIgnoreCase(now)) {
                    next = PARTICLES[(i + 1) % PARTICLES.length];
                    break;
                }
            }
            svc().setParticle(name, next);
            refresh();
        });
        actions.put("permission", c -> ask(c.player(), "permission",
                t -> svc().setPermission(name, t.equalsIgnoreCase("none") || t.equals("-") ? "" : t)));
        actions.put("add-command", c -> ask(c.player(), "command", t -> svc().addCommand(name, t)));
        actions.put("clear-commands", c -> {
            svc().clearCommands(name);
            refresh();
        });
        actions.put("redefine", c -> {
            PortalListener.Selection s = plugin.listener().selection(c.player().getUniqueId());
            if (!s.complete()) {
                plugin.messages().send(c.player(), "error.no-selection");
                return;
            }
            svc().redefine(name, s.world, s.box());
            refresh();
        });
        actions.put("teleport", c -> {
            if (plugin.getServer().getWorld(p.world()) != null) {
                c.player().closeInventory();
                c.player().teleportAsync(svc().boxCenter(p).toLocation());
            }
        });
        actions.put("delete", c -> ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("editor.confirm-delete", "Delete <name>?"))
                .placeholders(PortalCommands.info(p))
                .parent(this)
                .onConfirm(pl -> {
                    svc().delete(name);
                    plugin.nexus().audit().record(pl, plugin, "portals-deleted", name, "");
                    new PortalListMenu(plugin).open(pl);
                })
                .open(c.player()));
        template.apply(this, PortalCommands.info(p), actions);
    }
}
