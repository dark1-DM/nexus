package dev.nexus.discord.hook;

import dev.nexus.discord.DiscordCommands;
import dev.nexus.discord.NexusDiscord;
import github.scarsz.discordsrv.DiscordSRV;
import github.scarsz.discordsrv.api.ListenerPriority;
import github.scarsz.discordsrv.api.Subscribe;
import github.scarsz.discordsrv.api.events.DiscordGuildMessageReceivedEvent;
import github.scarsz.discordsrv.api.events.DiscordReadyEvent;
import github.scarsz.discordsrv.dependencies.jda.api.entities.Member;
import github.scarsz.discordsrv.dependencies.jda.api.entities.Role;
import github.scarsz.discordsrv.dependencies.jda.api.entities.TextChannel;
import github.scarsz.discordsrv.dependencies.jda.api.entities.User;
import org.bukkit.Bukkit;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Everything that talks to DiscordSRV besides sending: its ready event, Discord commands and account links.
 * Only loaded when DiscordSRV is installed.
 */
public final class DiscordSrvBridge implements dev.nexus.discord.AccountLinks, dev.nexus.discord.DiscordRoles {

    private final NexusDiscord plugin;
    private final DiscordSrvTransport transport;

    public DiscordSrvBridge(NexusDiscord plugin, DiscordSrvTransport transport) {
        this.plugin = plugin;
        this.transport = transport;
    }

    public void start() {
        DiscordSRV.api.subscribe(this);
        if (transport.ready()) {
            transport.ready(true);
        }
    }

    public void stop() {
        DiscordSRV.api.unsubscribe(this);
    }

    @Subscribe
    public void onReady(DiscordReadyEvent event) {
        transport.ready(true);
    }

    @Subscribe(priority = ListenerPriority.MONITOR)
    public void onMessage(DiscordGuildMessageReceivedEvent event) {
        User author = event.getAuthor();
        if (author == null || author.isBot() || event.getMessage() == null) {
            return;
        }
        TextChannel channel = event.getChannel();
        Set<String> channelKeys = new HashSet<>();
        channelKeys.add(channel.getId());
        channelKeys.add(channel.getName());
        for (Map.Entry<String, String> e : DiscordSRV.getPlugin().getChannels().entrySet()) {
            if (channel.getId().equals(e.getValue())) {
                channelKeys.add(e.getKey());
            }
        }
        Set<String> roles = new HashSet<>();
        Member member = event.getMember();
        if (member != null) {
            for (Role r : member.getRoles()) {
                roles.add(r.getId());
                roles.add(r.getName());
            }
        }
        DiscordCommands.Check check = plugin.discordCommands().check(event.getMessage().getContentRaw(), channelKeys, roles);
        if (check.reply() != null) {
            reply(channel, check.reply());
            return;
        }
        if (check.parsed() == null) {
            return;
        }
        String discordId = author.getId();
        // The link lookup can hit DiscordSRV's database: off the main thread. Replies are built on the main thread.
        CompletableFuture.supplyAsync(() -> linkedUuid(discordId)).thenAccept(uuid ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    String text = plugin.discordCommands().reply(check.parsed(), uuid);
                    if (text != null && !text.isBlank()) {
                        reply(channel, text);
                    }
                }));
    }

    private static void reply(TextChannel channel, String text) {
        channel.sendMessage(text).allowedMentions(Collections.emptySet()).queue(null, error -> {
        });
    }

    @Override
    public UUID linkedUuid(String discordId) {
        try {
            return DiscordSRV.getPlugin().getAccountLinkManager().getUuid(discordId);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public String linkedName(UUID uuid) {
        try {
            String id = DiscordSRV.getPlugin().getAccountLinkManager().getDiscordId(uuid);
            if (id == null) {
                return null;
            }
            User user = transport.ready() ? github.scarsz.discordsrv.util.DiscordUtil.getUserById(id) : null;
            return user == null ? id : user.getAsTag();
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public String linkedId(UUID uuid) {
        try {
            return DiscordSRV.getPlugin().getAccountLinkManager().getDiscordId(uuid);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public dev.nexus.discord.DiscordRoles roles() {
        return this;
    }

    private static github.scarsz.discordsrv.dependencies.jda.api.entities.Guild guild() {
        return DiscordSRV.getPlugin().getMainGuild();
    }

    @Override
    public Set<String> roles(String discordId) {
        try {
            var g = guild();
            if (g == null) {
                return null;
            }
            Member m = g.retrieveMemberById(discordId).complete();
            Set<String> out = new HashSet<>();
            m.getRoles().forEach(r -> out.add(r.getId()));
            return out;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public boolean add(String discordId, String roleId) {
        return change(discordId, roleId, true);
    }

    @Override
    public boolean remove(String discordId, String roleId) {
        return change(discordId, roleId, false);
    }

    private boolean change(String discordId, String roleId, boolean add) {
        try {
            var g = guild();
            Role role = g == null ? null : g.getRoleById(roleId);
            if (role == null) {
                return false;
            }
            Member m = g.retrieveMemberById(discordId).complete();
            if (add) {
                g.addRoleToMember(m, role).complete();
            } else {
                g.removeRoleFromMember(m, role).complete();
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
