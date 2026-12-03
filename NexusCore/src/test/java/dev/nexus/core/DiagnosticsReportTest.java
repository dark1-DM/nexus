package dev.nexus.core;

import dev.nexus.core.util.DiagnosticsReport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiagnosticsReportTest {

    NexusCore core;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        core = MockBukkit.load(NexusCore.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void reportHasTheSectionsAndNoSecrets() throws Exception {
        core.coreConfig().set("database.mysql.password", "hunter2-secret");
        File file = DiagnosticsReport.write(core).get(10, TimeUnit.SECONDS);
        String text = Files.readString(file.toPath());
        for (String section : new String[]{"== Server ==", "== Nexus modules ==", "== Plugins ==", "== Integrations ==",
                "== Config check ==", "== Database =="}) {
            assertTrue(text.contains(section), section + " missing:\n" + text);
        }
        assertTrue(text.contains("Type: SQLITE"), text);
        assertTrue(text.contains("Schema core: v"), text);
        assertFalse(text.contains("hunter2-secret"));
    }
}
