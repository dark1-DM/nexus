package dev.nexus.panels.panel;

import dev.nexus.core.message.Placeholders;
import dev.nexus.panels.BankSource;
import dev.nexus.panels.Lookup;
import dev.nexus.panels.NexusPanels;
import dev.nexus.panels.PanelMenu;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * Everything one player has in a single page: playtime, money, bank, jobs, skills, pets and quests. The numbers come from
 * the plugins' placeholders, so a plugin that is not installed shows "-" and its button is greyed out. Looking at someone
 * else (staff) is read only.
 */
public final class ProfilePanel extends PanelMenu {

    private final OfflinePlayer subject;
    private volatile String bank;

    public ProfilePanel(NexusPanels plugin, OfflinePlayer subject) {
        super(plugin, "profile", Placeholders.of("player", name(subject)));
        this.subject = subject;
    }

    private static String name(OfflinePlayer p) {
        return p.getName() != null ? p.getName() : p.getUniqueId().toString().substring(0, 8);
    }

    @Override
    protected String subjectName() {
        return name(subject);
    }

    @Override
    protected boolean isSelf() {
        return viewer() != null && viewer().getUniqueId().equals(subject.getUniqueId());
    }

    @Override
    protected void onOpen(Player player) {
        super.onOpen(player);
        if (Bukkit.getPluginManager().isPluginEnabled("NexusBank")) {
            BankSource.balance(subject.getUniqueId()).thenAccept(text -> {
                bank = text;
                refreshLater();
            });
        }
    }

    @Override
    protected NexusPanels.Kind kind() {
        return NexusPanels.Kind.PROFILE;
    }

    @Override
    protected boolean showTabs() {
        return isSelf();
    }

    @Override
    protected Placeholders values() {
        String online = plugin.messages().text(subject.isOnline() ? "status.online" : "status.offline", subject.isOnline() ? "online" : "offline", viewer());
        long power = Lookup.number(plugin, subject, "skills_power_level", -1);
        return Placeholders.create()
                .add("player", name(subject))
                .parsed("status", online)
                .add("playtime", Lookup.value(plugin, subject, "core_playtime_formatted"))
                .add("firstjoin", Lookup.value(plugin, subject, "core_first_join"))
                .add("wallet", Lookup.value(plugin, subject, "economy_balance_formatted"))
                .add("rank", Lookup.value(plugin, subject, "economy_rank"))
                .add("bank", bank == null ? "-" : bank)
                .add("jobs", Lookup.value(plugin, subject, "jobs_list"))
                .add("jobcount", Lookup.value(plugin, subject, "jobs_count"))
                .add("power", power < 0 ? "-" : String.valueOf(power))
                .add("powerrank", Lookup.value(plugin, subject, "skills_power_rank"))
                .add("pets", Lookup.value(plugin, subject, "pets_count"))
                .add("petlimit", Lookup.value(plugin, subject, "pets_limit"))
                .add("pet", Lookup.value(plugin, subject, "pets_name"))
                .add("petlevel", Lookup.value(plugin, subject, "pets_level"))
                .add("questlevel", Lookup.value(plugin, subject, "quests_level"))
                .add("claimable", Lookup.value(plugin, subject, "quests_claimable"))
                .add("dailydone", Lookup.value(plugin, subject, "quests_daily_completed"))
                .add("weeklydone", Lookup.value(plugin, subject, "quests_weekly_completed"));
    }

    @Override
    protected void renderExtra() {
        // The skin of the player the page is about, offline players included.
        for (int slot : template.slots('h')) {
            set(slot, template.itemBuilder("items.h", values()).skullOwner(subject).build());
        }
    }
}
