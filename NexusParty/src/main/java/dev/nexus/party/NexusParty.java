package dev.nexus.party;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.party.command.PartyCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/** NexusParty: temporary player groups with party chat, friendly-fire control and member teleports. */
public class NexusParty extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private PartyService parties;
    private BukkitTask upkeepTask;

    @Override
    public void onEnable() {
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        if (!nexus.versions().require(this, 8)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        parties = new PartyService(this, nexus, PartySettings.from(config), messages);
        getServer().getPluginManager().registerEvents(parties, this);
        getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void onChange(dev.nexus.party.event.PartyEvent event) {
                dev.nexus.party.menu.PartyMenus.refreshAll(NexusParty.this);
            }
        }, this);
        PartyCommands.registerAll(this);
        // Players who were online before a /reload keep their preferences.
        for (Player online : getServer().getOnlinePlayers()) {
            nexus.players().getData(online.getUniqueId(), "party", "invites-off").thenAccept(value -> {
                if (value.isPresent() && value.get().equals("true")) {
                    getServer().getScheduler().runTask(this, () -> parties.setInvitesDisabledQuietly(online.getUniqueId()));
                }
            });
        }
        nexus.placeholders().register("party", (player, params) -> {
            if (player == null) {
                return null;
            }
            var party = parties.partyOf(player.getUniqueId());
            return switch (params) {
                case "in_party" -> String.valueOf(party.isPresent());
                case "name" -> party.map(Party::name).orElse("");
                case "size" -> party.map(p -> String.valueOf(p.size())).orElse("0");
                case "max" -> party.map(p -> String.valueOf(parties.maxSize(p))).orElse("0");
                case "leader" -> party.map(Party::leaderName).orElse("");
                case "is_leader" -> String.valueOf(party.map(p -> p.isLeader(player.getUniqueId())).orElse(false));
                case "online" -> party.map(p -> String.valueOf(parties.onlineMembers(p).size())).orElse("0");
                default -> null;
            };
        });
        nexus.modules().register(this, "party", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("parties", String.valueOf(parties.parties().size()));
            out.put("party_members", String.valueOf(parties.parties().stream().mapToInt(Party::size).sum()));
        });
        upkeepTask = getServer().getScheduler().runTaskTimer(this, parties::tick, 100L, 100L);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (upkeepTask != null) {
            upkeepTask.cancel();
        }
        if (parties != null) {
            parties.shutdown();
        }
        if (nexus != null) {
            nexus.placeholders().unregister("party");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        parties.update(PartySettings.from(config), messages);
        nexus.commands().unregisterAll(this);
        PartyCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    /** The party service, also usable by other plugins ({@code ((NexusParty) plugin).parties()}). */
    public PartyService parties() {
        return parties;
    }
}
