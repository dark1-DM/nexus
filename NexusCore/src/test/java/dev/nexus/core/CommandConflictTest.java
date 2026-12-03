package dev.nexus.core;

import dev.nexus.core.command.NexusCommand;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Another plugin (like EssentialsX) owning /kit or /sell must not hide the Nexus command. */
class CommandConflictTest {

    private ServerMock server;
    private NexusCore core;
    private Plugin other;

    static final class OtherCommand extends Command implements PluginIdentifiableCommand {
        private final Plugin owner;
        int runs;

        OtherCommand(String name, Plugin owner) {
            super(name);
            this.owner = owner;
        }

        @Override
        public boolean execute(@NotNull CommandSender sender, @NotNull String label, @NotNull String[] args) {
            runs++;
            return true;
        }

        @Override
        public @NotNull Plugin getPlugin() {
            return owner;
        }
    }

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        core = MockBukkit.load(NexusCore.class);
        other = MockBukkit.createMockPlugin("Essentials");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private NexusCommand nexusCommand(String name, int[] runs) {
        NexusCommand cmd = core.commands().create(core, null, name, name, List.of("k" + name), "nexus.test", core.coreMessages());
        cmd.defaultAction(ctx -> runs[0]++);
        return cmd;
    }

    @Test
    void nexusTakesOverOtherPluginsCommands() {
        OtherCommand theirs = new OtherCommand("kit", other);
        server.getCommandMap().register("essentials", theirs);
        int[] runs = {0};
        NexusCommand ours = nexusCommand("kit", runs);
        core.commands().register(ours);

        assertSame(ours, server.getCommandMap().getKnownCommands().get("kit"));
        assertSame(theirs, server.getCommandMap().getKnownCommands().get("essentials:kit"), "theirs keeps its prefixed name");
        PlayerMock p = server.addPlayer();
        p.setOp(true);
        p.performCommand("kit");
        p.performCommand("essentials:kit");
        assertEquals(1, runs[0]);
        assertEquals(1, theirs.runs);
    }

    @Test
    void leaveToOthersKeepsTheirCommand() {
        core.commands().configureConflicts(true, List.of("/sell"));
        OtherCommand theirs = new OtherCommand("sell", other);
        server.getCommandMap().register("essentials", theirs);
        int[] runs = {0};
        NexusCommand ours = nexusCommand("sell", runs);
        core.commands().register(ours);
        assertSame(theirs, server.getCommandMap().getKnownCommands().get("sell"));
        assertSame(ours, server.getCommandMap().getKnownCommands().get("nexuscore:sell"));
    }

    @Test
    void laterPluginsAreOverriddenOnceTheServerHasLoaded() {
        int[] runs = {0};
        NexusCommand ours = nexusCommand("worth", runs);
        core.commands().register(ours);
        OtherCommand theirs = new OtherCommand("worth", other);
        server.getCommandMap().getKnownCommands().put("worth", theirs); // a plugin enabling after Nexus
        server.getPluginManager().callEvent(new org.bukkit.event.server.ServerLoadEvent(
                org.bukkit.event.server.ServerLoadEvent.LoadType.STARTUP));
        assertSame(ours, server.getCommandMap().getKnownCommands().get("worth"));
    }
}
