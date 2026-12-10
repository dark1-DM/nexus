package dev.nexus.pluginmanager.updates;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class UpdateCheckerTest {

    private HttpServer server;
    private String base;
    private volatile int status = 200;
    private volatile String body = "[]";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, data.length);
            ex.getResponseBody().write(data);
            ex.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private UpdateChecker checker(boolean pre) {
        return new UpdateChecker(new JdkHttpGetter(Set.of("127.0.0.1"), "test", true), new UpdateChecker.Endpoints(base, base), pre);
    }

    @Test
    void versionCompareUsesLeadingNumber() {
        assertTrue(VersionCompare.compare("5.5.71", "5.6.0").getAsInt() < 0);
        assertEquals(0, VersionCompare.compare("v5.5", "5.5.0").getAsInt());
        assertTrue(VersionCompare.compare("7.4.6+7648-abc", "7.4.5").getAsInt() > 0);
        assertTrue(VersionCompare.compare("dev", "1.0").isEmpty());
    }

    @Test
    void sourceParsing() {
        assertEquals(UpdateSource.Type.MODRINTH, UpdateSource.parse("modrinth:luckperms").orElseThrow().type());
        assertEquals("a/b", UpdateSource.parse("github:a/b").orElseThrow().reference());
        assertTrue(UpdateSource.parse("github:nope").isEmpty());
        assertTrue(UpdateSource.parse("modrinth:../x").isEmpty());
        assertTrue(UpdateSource.parse("none").isEmpty());
    }

    @Test
    void modrinthPicksNewestReleaseAndSkipsBeta() {
        body = "[{\"version_number\":\"2.0\",\"version_type\":\"beta\",\"date_published\":\"2026-03-01T00:00:00Z\"},"
                + "{\"version_number\":\"1.5\",\"version_type\":\"release\",\"date_published\":\"2026-02-01T00:00:00Z\"},"
                + "{\"version_number\":\"1.4\",\"version_type\":\"release\",\"date_published\":\"2026-01-01T00:00:00Z\"}]";
        UpdateResult r = checker(false).check("P", "1.4", UpdateSource.parse("modrinth:p").orElseThrow(), 1);
        assertEquals(UpdateResult.Status.UPDATE_AVAILABLE, r.status());
        assertEquals("1.5", r.latest());
        assertEquals(UpdateResult.Status.UPDATE_AVAILABLE, checker(true).check("P", "1.5", UpdateSource.parse("modrinth:p").orElseThrow(), 1).status());
        assertEquals(UpdateResult.Status.UP_TO_DATE, checker(false).check("P", "1.5", UpdateSource.parse("modrinth:p").orElseThrow(), 1).status());
    }

    @Test
    void githubLatestRelease() {
        body = "{\"tag_name\":\"v3.1.0\",\"html_url\":\"https://github.com/a/b/releases/tag/v3.1.0\",\"prerelease\":false}";
        UpdateResult r = checker(false).check("P", "3.0.0", UpdateSource.parse("github:a/b").orElseThrow(), 1);
        assertEquals(UpdateResult.Status.UPDATE_AVAILABLE, r.status());
        assertEquals("v3.1.0", r.latest());
    }

    @Test
    void httpErrorAndGarbageBecomeErrorResults() {
        status = 500;
        assertEquals(UpdateResult.Status.ERROR, checker(false).check("P", "1", UpdateSource.parse("modrinth:p").orElseThrow(), 1).status());
        status = 200;
        body = "not json";
        assertEquals(UpdateResult.Status.ERROR, checker(false).check("P", "1", UpdateSource.parse("modrinth:p").orElseThrow(), 1).status());
        status = 404;
        assertEquals(UpdateResult.Status.ERROR, checker(false).check("P", "1", UpdateSource.parse("github:a/b").orElseThrow(), 1).status());
    }

    @Test
    void unreachableHostIsAnErrorNotAnException() {
        server.stop(0);
        assertEquals(UpdateResult.Status.ERROR, checker(false).check("P", "1", UpdateSource.parse("modrinth:p").orElseThrow(), 1).status());
    }

    @Test
    void hostsOutsideTheAllowListAreRefused() {
        UpdateChecker c = new UpdateChecker(new JdkHttpGetter(Set.of("api.modrinth.com"), "t", true),
                new UpdateChecker.Endpoints(base, base), false);
        UpdateResult r = c.check("P", "1", UpdateSource.parse("modrinth:p").orElseThrow(), 1);
        assertEquals(UpdateResult.Status.ERROR, r.status());
        assertTrue(r.detail().contains("allow list"), r.detail());
    }
}
