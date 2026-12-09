package dev.nexus.party.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.party.NexusParty;
import dev.nexus.party.Party;
import dev.nexus.party.PartyResult;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** The menu of the viewer's own party: members, settings, invite, leave. */
public final class PartyMenu extends PaginatedMenu {

    private final NexusParty plugin;
    private final MenuTemplate template;

    public PartyMenu(NexusParty plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("party")));
    }

    private PartyMenu(NexusParty plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    private Optional<Party> party() {
        Player viewer = viewer();
        return viewer == null ? Optional.empty() : plugin.parties().partyOf(viewer.getUniqueId());
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Optional<Party> party = party();
        if (party.isEmpty()) {
            return out;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", Locale.ROOT);
        for (Party.Member m : party.get().members()) {
            boolean online = plugin.getServer().getPlayer(m.id()) != null;
            Placeholders ph = Placeholders.create().add("player", m.name())
                    .add("role", party.get().isLeader(m.id()) ? "Leader" : "Member")
                    .add("status", online ? "Online" : "Offline").add("joined", fmt.format(new Date(m.joinedAt())));
            ItemStack stack = PartyMenus.head(template.item("member-item", ph), m.id());
            UUID id = m.id();
            out.add(MenuItem.of(stack, click -> new MemberMenu(plugin, id, m.name()).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        Player viewer = viewer();
        Optional<Party> party = party();
        if (party.isEmpty()) {
            if (viewer != null) {
                plugin.getServer().getScheduler().runTask(plugin, () -> viewer.closeInventory());
            }
            return;
        }
        Party p = party.get();
        boolean leader = viewer != null && p.isLeader(viewer.getUniqueId());
        Placeholders ph = Placeholders.create().add("party", p.name()).add("leader", p.leaderName())
                .add("size", p.size()).add("max", plugin.parties().maxSize(p))
                .add("open", p.open() ? "Open" : "Invite only").add("ff", p.friendlyFire() ? "On" : "Off")
                .add("chat", viewer != null && plugin.parties().chatModeOn(viewer.getUniqueId()) ? "On" : "Off")
                .add("online", plugin.parties().onlineMembers(p).size());
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("invite", click -> new PickerMenu(plugin).parent(this).open(click.player()));
        actions.put("friendly-fire", click -> {
            PartyMenus.report(plugin, click.player(), plugin.parties().setFriendlyFire(click.player(), !p.friendlyFire()));
            PartyMenus.refreshAll(plugin);
        });
        actions.put("open", click -> {
            PartyMenus.report(plugin, click.player(), plugin.parties().setOpen(click.player(), !p.open()));
            PartyMenus.refreshAll(plugin);
        });
        actions.put("chat", click -> {
            PartyMenus.report(plugin, click.player(), plugin.parties().toggleChat(click.player()));
            refresh();
        });
        actions.put("rename", this::rename);
        actions.put("leave", click -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.leave", "Leave <party>?", click.player()))
                .placeholders(ph).parent(this).onConfirm(player -> {
                    PartyMenus.report(plugin, player, plugin.parties().leave(player));
                    player.closeInventory();
                }).open(click.player()));
        actions.put("disband", click -> ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.disband", "Disband <party>?", click.player()))
                .placeholders(ph).parent(this).onConfirm(player -> {
                    PartyMenus.report(plugin, player, plugin.parties().disband(player));
                    player.closeInventory();
                }).open(click.player()));
        template.apply(this, ph, actions);
        if (!leader) {
            for (char c : new char[]{'i', 'f', 'o', 'r', 'd'}) {
                for (int slot : template.slots(c)) {
                    set(slot, (dev.nexus.menus.MenuItem) null);
                }
            }
        }
    }

    private void rename(MenuClick click) {
        Player player = click.player();
        player.closeInventory();
        String prompt = plugin.messages().text("prompt.rename", "<gray>Type a new party name:", player);
        plugin.nexus().chatInput().request(player, prompt).thenAccept(input -> {
            if (input.isEmpty() || !player.isOnline()) {
                return;
            }
            PartyResult r = plugin.parties().rename(player, input.get());
            PartyMenus.report(plugin, player, r);
            PartyMenus.openMain(plugin, player);
        });
    }
}
