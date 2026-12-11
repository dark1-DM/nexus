package dev.nexus.profiles.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.profiles.NexusProfiles;
import dev.nexus.profiles.ProfileView;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.text.SimpleDateFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One player's profile as the viewer may see it. */
public final class ProfileMenu extends Menu {

    private final NexusProfiles plugin;
    private final MenuTemplate template;
    private final ProfileView view;

    public ProfileMenu(NexusProfiles plugin, ProfileView view) {
        this(plugin, view, MenuTemplate.from(plugin.menus().getSection("profile")));
    }

    private ProfileMenu(NexusProfiles plugin, ProfileView view, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create().add("player", view.name())), template.rows());
        this.plugin = plugin;
        this.view = view;
        this.template = template;
        template.configure(this);
    }

    public ProfileView view() {
        return view;
    }

    static String duration(long seconds) {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        return h > 0 ? h + "h " + m + "m" : m + "m";
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        Placeholders ph = Placeholders.create().add("player", view.name()).add("badge", view.badge()).parsed("title", view.title())
                .add("bio", view.bio().isEmpty() ? "No bio yet." : view.bio())
                .add("playtime", duration(view.playtimeSeconds()))
                .add("first-join", view.firstJoin() > 0 ? fmt.format(new java.util.Date(view.firstJoin())) : "?")
                .add("last-seen", view.online() ? "online now" : view.lastSeen() > 0 ? fmt.format(new java.util.Date(view.lastSeen())) : "?")
                .add("friends", view.friends() < 0 ? "n/a" : String.valueOf(view.friends()))
                .add("achievements", view.achievementsTotal() < 0 ? "n/a" : view.achievementsDone() + "/" + view.achievementsTotal())
                .add("privacy", view.privacy().name().toLowerCase(Locale.ROOT)).add("platform", view.bedrock() ? "Bedrock" : "Java");
        template.apply(this, ph, Map.of("friend", click -> {
            var svc = plugin.getServer().getServicesManager().load(dev.nexus.friends.FriendService.class);
            if (svc != null && view.canAddFriend()) {
                svc.request(click.player(), view.id(), view.name()).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () ->
                        click.player().performCommand("friends requests")));
            }
        }));
        ItemBuilder head = ItemBuilder.of(Material.PLAYER_HEAD).name(template.text("head-item.name", "<white><player>"), ph)
                .lore(template.lines("head-item.lore"), ph).skullOwner(plugin.getServer().getOfflinePlayer(view.id()));
        set(template.slots('h').isEmpty() ? 10 : template.slots('h').get(0), head.build());
        set(template.slots('n').isEmpty() ? 12 : template.slots('n').get(0), template.item("stats-item", ph));
        set(template.slots('b').isEmpty() ? 14 : template.slots('b').get(0), template.item("bio-item", ph));
        List<Integer> slots = template.slots('S');
        List<ItemStack> showcase = view.showcase();
        for (int i = 0; i < slots.size(); i++) {
            if (i < showcase.size()) {
                set(slots.get(i), showcase.get(i));
            } else {
                set(slots.get(i), template.item("empty-slot-item", ph));
            }
        }
        if (!view.canAddFriend() || viewer == null || viewer.getUniqueId().equals(view.id())) {
            template.slots('F').forEach(slot -> set(slot, (dev.nexus.menus.MenuItem) null));
        }
    }
}
