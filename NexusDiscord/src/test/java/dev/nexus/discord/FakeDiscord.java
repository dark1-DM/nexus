package dev.nexus.discord;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** A local stand-in for Discord's webhook API that records every request. */
final class FakeDiscord implements AutoCloseable {

    record Request(String method, String path, String query, JsonObject body) {
    }

    record Response(int code, String body) {
    }

    final List<Request> requests = new CopyOnWriteArrayList<>();
    private final Deque<Response> scripted = new ArrayDeque<>();
    private final HttpServer server;
    private final AtomicLong ids = new AtomicLong(1000);
    volatile CountDownLatch gate;

    FakeDiscord() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                CountDownLatch g = gate;
                if (g != null) {
                    g.await(5, TimeUnit.SECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonObject json = body.isBlank() ? new JsonObject() : JsonParser.parseString(body).getAsJsonObject();
            requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestURI().getQuery(), json));
            Response r;
            synchronized (scripted) {
                r = scripted.pollFirst();
            }
            if (r == null) {
                String path = exchange.getRequestURI().getPath();
                String id = path.contains("/messages/") ? path.substring(path.lastIndexOf('/') + 1)
                        : String.valueOf(ids.incrementAndGet());
                r = new Response(200, "{\"id\":\"" + id + "\"}");
            }
            byte[] out = r.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(r.code(), out.length == 0 ? -1 : out.length);
            if (out.length > 0) {
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(out);
                }
            }
            exchange.close();
        });
        server.start();
    }

    void respond(int code, String body) {
        synchronized (scripted) {
            scripted.addLast(new Response(code, body));
        }
    }

    String url(String name) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/api/webhooks/1/" + name;
    }

    /** Waits until at least {@code count} requests arrived. */
    boolean await(int count) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (requests.size() < count && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        return requests.size() >= count;
    }

    /** Waits until at least {@code count} requests arrived for one webhook. */
    boolean awaitTo(String name, int count) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (to(name).size() < count && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        return to(name).size() >= count;
    }

    List<Request> to(String name) {
        return requests.stream().filter(r -> r.path().contains("/webhooks/1/" + name)).toList();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
