package dev.nexus.core;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Paged help, tab completion of pages and the "did you mean" hint for a mistyped sub-command. */
class CommandHelpTest {

    private ServerMock server;
    private NexusCore core;
    private PlayerMock player;
    private NexusCommand cmd;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        core = MockBukkit.load(NexusCore.class);
        cmd = core.commands().create(core, null, "helptest", "helptest", List.of(), null, core.coreMessages());
        for (int i = 1; i <= 19; i++) {
            cmd.addSub(SubCommand.of("sub" + i).executes(ctx -> { }));
        }
        cmd.addSub(SubCommand.of("balance").aliases("bal").executes(ctx -> { }));
        cmd.addSub(SubCommand.of("mode").executes(ctx -> { }));
        cmd.addSub(SubCommand.of("pay").executes(ctx -> { }));
        cmd.addSub(SubCommand.of("secret").hidden().executes(ctx -> { }));
        core.commands().register(cmd);
        player = server.addPlayer();
        player.setOp(true);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private String drain() {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    @Test
    void helpIsSplitIntoPages() {
        player.performCommand("helptest help");
        String first = drain();
        assertTrue(first.contains("/helptest sub1"), first);
        assertFalse(first.contains("/helptest sub9"), "page one holds eight entries");
        assertTrue(first.contains("Page 1/3"), first);

        player.performCommand("helptest help 3");
        String last = drain();
        assertTrue(last.contains("Page 3/3"), last);
        assertTrue(last.contains("/helptest balance"), last);
        assertFalse(last.contains("secret"), "hidden sub-commands stay out of help");
    }

    @Test
    void pageNumbersOutsideTheRangeAreClamped() {
        player.performCommand("helptest help 99");
        assertTrue(drain().contains("Page 3/3"));
        player.performCommand("helptest help nonsense");
        assertTrue(drain().contains("Page 1/3"));
    }

    @Test
    void helpCompletesPageNumbers() {
        List<String> pages = cmd.tabComplete(player, "helptest", new String[]{"help", ""});
        assertEquals(List.of("1", "2", "3"), pages);
    }

    @Test
    void completionIsReadFromTheUsageText() {
        core.coreMessages().file().raw().set("commands.helptest.mode.usage", "/<label> mode <follow|defend>");
        core.coreMessages().file().raw().set("commands.helptest.pay.usage", "/<label> pay <player> <amount>");
        assertEquals(List.of("follow", "defend"), cmd.tabComplete(player, "helptest", new String[]{"mode", ""}));
        assertEquals(List.of("defend"), cmd.tabComplete(player, "helptest", new String[]{"mode", "de"}));
        assertEquals(List.of(player.getName()), cmd.tabComplete(player, "helptest", new String[]{"pay", ""}));
        assertEquals(List.of(), cmd.tabComplete(player, "helptest", new String[]{"pay", player.getName(), ""}));
    }

    @Test
    void mistypedSubCommandGetsASuggestion() {
        player.performCommand("helptest balence");
        String out = drain();
        assertTrue(out.contains("Did you mean /helptest balance"), out);
    }

    @Test
    void unrelatedInputOnlyPointsToHelp() {
        player.performCommand("helptest zzzzzzzz");
        String out = drain();
        assertTrue(out.contains("/helptest help"), out);
        assertFalse(out.contains("Did you mean"), out);
    }
}
