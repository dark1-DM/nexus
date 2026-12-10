package dev.nexus.pluginmanager.updates;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;

/**
 * HTTPS GET with the JDK client. Only hosts on the allow list are contacted, redirects are not followed, the
 * response is limited to {@value #MAX_BYTES} bytes, and the request carries a generic user agent with no personal data.
 */
public final class JdkHttpGetter implements HttpGetter {

    static final int MAX_BYTES = 1024 * 1024;

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final Set<String> allowedHosts;
    private final String userAgent;
    private final boolean allowPlainHttp;

    /**
     * @param allowedHosts   hosts that may be contacted
     * @param userAgent      value for the User-Agent header
     * @param allowPlainHttp true only in tests that talk to a local server
     */
    public JdkHttpGetter(Set<String> allowedHosts, String userAgent, boolean allowPlainHttp) {
        this.allowedHosts = Set.copyOf(allowedHosts);
        this.userAgent = userAgent;
        this.allowPlainHttp = allowPlainHttp;
    }

    @Override
    public Response get(String url) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) && !(allowPlainHttp && "http".equalsIgnoreCase(uri.getScheme()))) {
            throw new IOException("only https addresses are used");
        }
        if (uri.getHost() == null || !allowedHosts.contains(uri.getHost().toLowerCase(java.util.Locale.ROOT))) {
            throw new IOException("host " + uri.getHost() + " is not on the allow list");
        }
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15)).header("User-Agent", userAgent)
                .header("Accept", "application/json").GET().build();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body()) {
            byte[] data = in.readNBytes(MAX_BYTES + 1);
            if (data.length > MAX_BYTES) {
                throw new IOException("the response was larger than " + MAX_BYTES + " bytes");
            }
            return new Response(response.statusCode(), new String(data, StandardCharsets.UTF_8));
        }
    }
}
