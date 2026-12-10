package dev.nexus.pluginmanager.updates;

import java.io.IOException;

/** Fetches a URL. A small seam so the checker can be tested without a network. */
public interface HttpGetter {

    /** An HTTP response. */
    record Response(int status, String body) {
    }

    /** Performs a GET and returns the status and (size-limited) body; throws on connection problems. */
    Response get(String url) throws IOException, InterruptedException;
}
