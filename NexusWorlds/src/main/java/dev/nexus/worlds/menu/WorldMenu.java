package dev.nexus.worlds.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.worlds.ManagedWorld;
import dev.nexus.worlds.NexusWorlds;
import dev.nexus.worlds.PendingConfirms;
import dev.nexus.worlds.WorldManager;
import dev.nexus.worlds.command.WorldsCommands;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Settings and actions of one managed world. Delete and regenerate ask twice: a yes/no menu, then the world name typed in chat. */
public final class WorldMenu extends Menu {

    private static final Difficulty[] ORDER = {Difficulty.PEACEFUL, Difficulty.EASY, Difficulty.NORMAL, Difficulty.HARD};

    private final NexusWorlds plugin;
    private final MenuTemplate template;
    private final String world;

    public WorldMenu(NexusWorlds plugin, String world) {
        this(plugin, world, MenuTemplate.from(plugin.menus().getSection("world")));
    }

    private WorldMenu(NexusWorlds plugin, String world, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("world", world)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.world = world;
        template.configure(this);
    }

    @Override
    protected void render() {
        WorldManager mgr = plugin.manager();
        var found = mgr.managed(world);
        if (found.isEmpty()) {
            return;
        }
        ManagedWorld m = found.get();
        boolean loaded = mgr.isLoaded(world);
        Location spawn = loaded ? org.bukkit.Bukkit.getWorld(world).getSpawnLocation() : null;
        Placeholders ph = Placeholders.create().add("world", world).add("state", loaded ? "loaded" : "unloaded")
                .add("kind", m.spec().kind().name().toLowerCase(Locale.ROOT)).add("environment", WorldsMenu.environmentName(m.spec().environment()))
                .add("seed", m.spec().seed() == null ? "-" : String.valueOf(m.spec().seed()))
                .add("players", loaded ? org.bukkit.Bukkit.getWorld(world).getPlayers().size() : 0)
                .add("created", java.time.Instant.ofEpochMilli(m.createdAt()).toString().substring(0, 10))
                .add("spawn", spawn == null ? "-" : spawn.getBlockX() + ", " + spawn.getBlockY() + ", " + spawn.getBlockZ())
                .add("difficulty", m.spec().difficulty().name().toLowerCase(Locale.ROOT)).add("pvp", WorldsCommands.onOff(m.pvp()))
                .add("autoload", WorldsCommands.onOff(m.autoload())).add("loadtext", loaded ? "Unload" : "Load");
        Map<String, Consumer<MenuClick>> handlers = new HashMap<>();
        handlers.put("teleport", click -> {
            click.player().closeInventory();
            mgr.teleport(click.player(), world);
        });
        handlers.put("set-spawn", click -> {
            plugin.report(click.player(), mgr.setSpawn(world, click.player().getLocation()));
            refresh();
        });
        handlers.put("cycle-difficulty", click -> {
            int next = (java.util.Arrays.asList(ORDER).indexOf(m.spec().difficulty()) + 1) % ORDER.length;
            plugin.report(click.player(), mgr.setDifficulty(world, ORDER[next]));
            refresh();
        });
        handlers.put("toggle-pvp", click -> {
            plugin.report(click.player(), mgr.setPvp(world, !m.pvp()));
            refresh();
        });
        handlers.put("toggle-autoload", click -> {
            plugin.report(click.player(), mgr.setAutoload(world, !m.autoload()));
            refresh();
        });
        handlers.put("toggle-loaded", click -> {
            if (mgr.isLoaded(world)) {
                mgr.unload(world).thenAccept(r -> {
                    plugin.report(click.player(), r);
                    refresh();
                });
            } else {
                plugin.report(click.player(), mgr.load(world));
                refresh();
            }
        });
        handlers.put("regenerate", click -> confirm(click.player(), PendingConfirms.Action.REGENERATE));
        handlers.put("delete", click -> confirm(click.player(), PendingConfirms.Action.DELETE));
        template.apply(this, ph, handlers);
    }

    private void confirm(Player p, PendingConfirms.Action action) {
        String key = action == PendingConfirms.Action.DELETE ? "delete" : "regenerate";
        if (!p.hasPermission(action == PendingConfirms.Action.DELETE ? "nexusworlds.delete" : "nexusworlds.regenerate")) {
            return;
        }
        ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm." + key + "-question", "Continue?", p))
                .placeholders(Placeholders.of("world", world)).parent(this).onConfirm(player -> {
                    // the list is the safe place to land: the world this menu shows may be gone when the prompt ends
                    Menu back = hasParent() ? parent() : new WorldsMenu(plugin);
                    ChatPrompt.ask(plugin, plugin.messages(), player, "confirm." + key + "-prompt", back, text -> {
                        if (!text.trim().equals(world)) {
                            plugin.messages().send(player, "error.name-mismatch", Placeholders.of("world", world));
                            return true;
                        }
                        WorldsCommands.runConfirmed(plugin, player, new PendingConfirms.Pending(action, world, null));
                        return true;
                    });
                }).open(p);
    }
}
