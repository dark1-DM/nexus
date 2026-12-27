package dev.nexus.core;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MessageFeedbackSoundTest {

    private ServerMock server;
    private NexusCore core;
    private final List<String> played = new ArrayList<>();

    @BeforeEach
    void start() {
        server = MockBukkit.mock();
        core = MockBukkit.load(NexusCore.class);
    }

    @AfterEach
    void stop() {
        MockBukkit.unmock();
    }

    @Test
    void resultMessagesGetASoundUnlessTheyNameOneOrAreAnnouncements() {
        ConfigFile file = core.configs().load(core, "messages.yml");
        file.raw().set("t.ok", "<prefix><#5CE1A0>Done");
        file.raw().set("t.no", "<prefix><#FF5C7A>No");
        file.raw().set("t.own", List.of("<prefix><#5CE1A0>Done", "[sound] purchase"));
        file.raw().set("t.info", "<prefix><gray>Hello");
        MessageBundle bundle = new MessageBundle(core, file, null, (player, sound) -> played.add(sound));
        PlayerMock p = server.addPlayer("Ada");
        for (String key : List.of("t.ok", "t.no", "t.own", "t.info")) {
            bundle.send(p, key);
        }
        bundle.broadcast("t.ok", null);
        assertEquals(List.of("message-success", "message-error", "purchase"), played);
    }
}
