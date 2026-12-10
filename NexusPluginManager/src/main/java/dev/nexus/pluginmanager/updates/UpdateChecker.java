package dev.nexus.pluginmanager.updates;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Looks up the newest release of one plugin on Modrinth or GitHub and compares version numbers. Blocking: call it off
 * the main thread. Nothing is downloaded or installed; only version information is read.
 */
public final class UpdateChecker {

    /** Base addresses of the two services (replaceable in tests). */
    public record Endpoints(String modrinth, String github) {
        public static final Endpoints PUBLIC = new Endpoints("https://api.modrinth.com", "https://api.github.com");
    }

    private static final String LOADERS = URLEncoder.encode("[\"paper\",\"bukkit\",\"spigot\"]", StandardCharsets.UTF_8);

    private final HttpGetter http;
    private final Endpoints endpoints;
    private final boolean includePrereleases;

    public UpdateChecker(HttpGetter http, Endpoints endpoints, boolean includePrereleases) {
        this.http = http;
        this.endpoints = endpoints;
        this.includePrereleases = includePrereleases;
    }

    /** Checks one plugin; never throws for lookup problems (they become an ERROR result). */
    public UpdateResult check(String plugin, String installed, UpdateSource source, long now) {
        try {
            Latest latest = switch (source.type()) {
                case MODRINTH -> modrinth(source.reference());
                case GITHUB -> github(source.reference());
            };
            if (latest == null) {
                return new UpdateResult(plugin, installed, "", UpdateResult.Status.ERROR, source.toString(), now,
                        "no release found at " + source, "");
            }
            OptionalInt cmp = VersionCompare.compare(installed, latest.version());
            UpdateResult.Status status = cmp.isEmpty() ? UpdateResult.Status.UNCOMPARABLE
                    : cmp.getAsInt() < 0 ? UpdateResult.Status.UPDATE_AVAILABLE : UpdateResult.Status.UP_TO_DATE;
            return new UpdateResult(plugin, installed, latest.version(), status, source.toString(), now, "", latest.url());
        } catch (IOException | RuntimeException e) {
            return new UpdateResult(plugin, installed, "", UpdateResult.Status.ERROR, source.toString(), now,
                    e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()), "");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new UpdateResult(plugin, installed, "", UpdateResult.Status.ERROR, source.toString(), now, "interrupted", "");
        }
    }

    private record Latest(String version, String url) {
    }

    private Latest modrinth(String slug) throws IOException, InterruptedException {
        HttpGetter.Response response = http.get(endpoints.modrinth() + "/v2/project/" + slug + "/version?loaders=" + LOADERS);
        if (response.status() != 200) {
            throw new IOException("Modrinth answered " + response.status());
        }
        JsonElement parsed = JsonParser.parseString(response.body());
        if (!parsed.isJsonArray()) {
            throw new IOException("Modrinth sent something unexpected");
        }
        JsonArray versions = parsed.getAsJsonArray();
        String bestVersion = null;
        Instant bestDate = Instant.MIN;
        for (JsonElement element : versions) {
            JsonObject v = element.getAsJsonObject();
            String type = v.has("version_type") ? v.get("version_type").getAsString() : "release";
            if (!includePrereleases && !type.equals("release")) {
                continue;
            }
            Instant date = Instant.parse(v.get("date_published").getAsString());
            if (date.isAfter(bestDate)) {
                bestDate = date;
                bestVersion = v.get("version_number").getAsString();
            }
        }
        return bestVersion == null ? null : new Latest(bestVersion, "https://modrinth.com/plugin/" + slug + "/version/"
                + URLEncoder.encode(bestVersion, StandardCharsets.UTF_8).replace("+", "%20"));
    }

    private Latest github(String repository) throws IOException, InterruptedException {
        HttpGetter.Response response = http.get(endpoints.github() + "/repos/" + repository + "/releases/latest");
        if (response.status() == 404) {
            return null;
        }
        if (response.status() != 200) {
            throw new IOException("GitHub answered " + response.status());
        }
        JsonObject release = JsonParser.parseString(response.body()).getAsJsonObject();
        if (!includePrereleases && release.has("prerelease") && release.get("prerelease").getAsBoolean()) {
            return null;
        }
        String tag = release.get("tag_name").getAsString();
        String url = release.has("html_url") ? release.get("html_url").getAsString() : "";
        return new Latest(tag, url);
    }

    /** Parses a stored source string. */
    public static Optional<UpdateSource> source(String text) {
        return UpdateSource.parse(text);
    }
}
