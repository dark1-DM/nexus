package dev.nexus.core;

import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Typo suggestions, clickable help and /nexus health. */
class CommandFriendlinessTest {

    private ServerMock server;
    private NexusCore core;
    private PlayerMock admin;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        admin = server.addPlayer("Admin");
        admin.setOp(true);
        settle();
        drain();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private List<Component> drain() {
        List<Component> out = new ArrayList<>();
        Component c;
        while ((c = admin.nextComponentMessage()) != null) {
            out.add(c);
        }
        return out;
    }

    private static boolean suggests(Component message, String command) {
        ClickEvent click = message.clickEvent();
        return click != null && click.toString().contains(command);
    }

    @Test
    void aTypoGetsAClickableSuggestion() {
        admin.performCommand("nexus relaod");
        List<Component> messages = drain();
        assertTrue(messages.stream().anyMatch(m -> TextFormatter.plain(m).contains("Did you mean /nexus reload")));
        assertTrue(messages.stream().anyMatch(m -> suggests(m, "/nexus reload")));
    }

    @Test
    void nonsenseStillPointsToHelp() {
        admin.performCommand("nexus qqqqqqqq");
        assertTrue(drain().stream().anyMatch(m -> TextFormatter.plain(m).contains("Unknown subcommand")));
    }

    @Test
    void helpLinesCanBeClicked() {
        admin.performCommand("nexus help");
        assertTrue(drain().stream().anyMatch(m -> suggests(m, "/nexus info ")));
    }

    @Test
    void healthSummarisesTheServer() throws Exception {
        admin.performCommand("nexus health");
        settle();
        String all = String.join("\n", drain().stream().map(TextFormatter::plain).toList());
        assertTrue(all.contains("Server health"), all);
        assertTrue(all.contains("Memory:"), all);
        assertTrue(all.contains("Database:"), all);
    }
}
