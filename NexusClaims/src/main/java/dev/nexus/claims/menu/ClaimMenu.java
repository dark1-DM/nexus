package dev.nexus.claims.menu;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.Claim;
import dev.nexus.claims.ClaimResult;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.command.ClaimCommands;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** One claim: info, members, flags, rename, show borders, unclaim the chunk you stand in, delete. */
public final class ClaimMenu extends Menu {

    private final NexusClaims plugin;
    private final MenuTemplate template;
    private final Claim claim;

    public ClaimMenu(NexusClaims plugin, Claim claim) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("claim")), claim);
    }

    private ClaimMenu(NexusClaims plugin, MenuTemplate template, Claim claim) {
        super(plugin, template.title(ClaimCommands.placeholders(plugin, claim)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.claim = claim;
        template.configure(this);
    }

    public Claim claim() {
        return claim;
    }

    @Override
    protected void render() {
        SimpleDateFormat fmt = new SimpleDateFormat(plugin.settingsFile().getString("menu.date-format", "yyyy-MM-dd"), Locale.ROOT);
        Placeholders ph = ClaimCommands.placeholders(plugin, claim).add("created", fmt.format(new Date(claim.createdAt())));
        Map<String, Consumer<MenuClick>> actions = new java.util.HashMap<>(Map.of(
                "members", click -> {
                    if (gone(click.player()) || !manage(click.player())) {
                        return;
                    }
                    new MembersMenu(plugin, claim).parent(this).open(click.player());
                },
                "flags", click -> {
                    if (gone(click.player()) || !manage(click.player())) {
                        return;
                    }
                    new FlagsMenu(plugin, claim).parent(this).open(click.player());
                },
                "rename", this::rename,
                "show-borders", click -> {
                    click.player().closeInventory();
                    plugin.visualizer().show(click.player());
                    plugin.messages().send(click.player(), "claim.showing",
                            Placeholders.of("seconds", plugin.claims().settings().showSeconds()));
                },
                "unclaim-here", this::unclaimHere,
                "delete", click -> {
                    if (!gone(click.player())) {
                        ClaimCommands.confirmDelete(plugin, click.player(), claim, this);
                    }
                }));
        actions.put("transfer", this::transfer);
        actions.put("teleport", click -> AdminClaimsMenu.teleport(plugin, click.player(), claim));
        template.apply(this, ph, actions);
    }

    /** True (and goes back) when the claim was deleted meanwhile. */
    private boolean gone(Player p) {
        if (plugin.claims().byId(claim.id()) == null) {
            plugin.messages().send(p, "error.claim-gone", ClaimCommands.placeholders(plugin, claim));
            back(p);
            return true;
        }
        return false;
    }

    private boolean manage(Player p) {
        if (plugin.claims().canManage(p, claim)) {
            return true;
        }
        ClaimCommands.report(plugin, p, ClaimResult.NO_PERMISSION, claim, Placeholders.create());
        return false;
    }

    private void rename(MenuClick click) {
        Player p = click.player();
        if (gone(p)) {
            return;
        }
        if (!plugin.claims().isOwnerOrAdmin(p, claim)) {
            ClaimCommands.report(plugin, p, ClaimResult.NO_PERMISSION, claim, Placeholders.create());
            return;
        }
        p.closeInventory();
        String prompt = plugin.messages().text("prompt.rename", "<gray>Type a new name for <white><claim></white>:", p)
                .replace("<claim>", dev.nexus.core.message.TextFormatter.escape(claim.name()));
        plugin.nexus().chatInput().request(p, prompt).thenAccept(input -> {
            if (!p.isOnline()) {
                return;
            }
            input.ifPresent(name -> ClaimCommands.report(plugin, p, plugin.claims().rename(p, claim, name), claim,
                    Placeholders.of("name", name)));
            open(p);
        });
    }

    /** Asks for the new owner's name in chat, then confirms. */
    private void transfer(MenuClick click) {
        Player p = click.player();
        if (gone(p)) {
            return;
        }
        if (!plugin.claims().isOwnerOrAdmin(p, claim)) {
            ClaimCommands.report(plugin, p, ClaimResult.NO_PERMISSION, claim, Placeholders.create());
            return;
        }
        p.closeInventory();
        String prompt = plugin.messages().text("prompt.transfer", "<gray>Type the name of the new owner:", p)
                .replace("<claim>", dev.nexus.core.message.TextFormatter.escape(claim.name()));
        plugin.nexus().chatInput().request(p, prompt).thenAccept(input -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) {
                return;
            }
            if (input.isEmpty()) {
                open(p);
                return;
            }
            ClaimCommands.askTransfer(plugin, p, claim, input.get().trim(), this);
        }));
    }

    private void unclaimHere(MenuClick click) {
        Player p = click.player();
        if (gone(p)) {
            return;
        }
        ChunkPos pos = ChunkPos.of(p.getLocation());
        if (plugin.claims().claimAt(pos) != claim) {
            plugin.messages().send(p, "error.not-in-this-claim", ClaimCommands.placeholders(plugin, claim));
            plugin.nexus().sounds().play(p, plugin.settingsFile().getString("sounds.error", "error"));
            return;
        }
        if (claim.chunks().size() == 1) {
            ClaimCommands.confirmDelete(plugin, p, claim, this);
            return;
        }
        ClaimCommands.unclaimHere(plugin, p);
        refresh();
    }
}
