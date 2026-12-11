package dev.nexus.chat;

import dev.nexus.chat.command.ChatCommands;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

/** NexusChat: channels, whispers, filter and the Bedrock-safe chat format. */
public class NexusChat extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private ChatService service;
    private ChatListener listener;
    private ChatRelay relay;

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
        if (!nexus.versions().require(this, 10)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        service = new ChatService(this, nexus, messages, ChatSettings.from(config), new ChatFilter(System::currentTimeMillis));
        listener = new ChatListener(this, service);
        getServer().getPluginManager().registerEvents(listener, this);
        getServer().getServicesManager().register(ChatService.class, service, this, ServicePriority.Normal);
        startRelay();
        ChatCommands.registerAll(this);
        nexus.capabilities().provide("social.chat", getName());
        nexus.modules().register(this, "chat", this::reload);
    }

    private void startRelay() {
        if (!getServer().getPluginManager().isPluginEnabled("NexusNetwork")) {
            return;
        }
        var reg = getServer().getServicesManager().getRegistration(dev.nexus.network.NetworkService.class);
        if (reg != null) {
            relay = new ChatRelay(this, service, reg.getProvider());
            relay.start();
            listener.relay(relay);
            getLogger().info("Channels marked network: true are shared with the other servers through NexusNetwork.");
        }
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (relay != null) {
            relay.stop();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.capabilities().withdrawAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        service.update(ChatSettings.from(config));
        nexus.commands().unregisterAll(this);
        ChatCommands.registerAll(this);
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

    public ChatService service() {
        return service;
    }

    public ChatRelay relay() {
        return relay;
    }
}
