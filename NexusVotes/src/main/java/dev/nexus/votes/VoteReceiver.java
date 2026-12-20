package dev.nexus.votes;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Logger;

/**
 * Votifier protocol 2 (token) over TCP. The server greets with a challenge; the site answers with {@code 0x733A}, a length and a JSON
 * envelope {@code {payload, signature}} where the signature is HMAC-SHA256 of the payload with the shared token. Only a vote that is signed
 * with the token, that carries this connection's challenge and that is of a sane size and age is handed on.
 */
public final class VoteReceiver implements AutoCloseable {

    static final int MAGIC = 0x733A;
    static final int MAX_PAYLOAD = 8192;

    private final Logger log;
    private final byte[] token;
    private final VoteService service;
    private final SecureRandom random = new SecureRandom();
    private final ExecutorService workers = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "nexusvotes-receiver");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, long[]> recent = new ConcurrentHashMap<>();
    private volatile ServerSocket server;
    private volatile boolean running;
    private Thread acceptor;

    public VoteReceiver(Logger log, String token, VoteService service) {
        this.log = log;
        this.token = token.getBytes(StandardCharsets.UTF_8);
        this.service = service;
    }

    public void start(String host, int port) throws IOException {
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(InetAddress.getByName(host), port));
        server = s;
        running = true;
        acceptor = new Thread(this::acceptLoop, "nexusvotes-accept");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public int port() {
        return server == null ? -1 : server.getLocalPort();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = server.accept();
                if (tooBusy(socket.getInetAddress().getHostAddress())) {
                    socket.close();
                    continue;
                }
                workers.execute(() -> handle(socket));
            } catch (IOException e) {
                if (running) {
                    log.warning("Vote listener: " + e.getMessage());
                }
            }
        }
    }

    /** At most 30 connections a minute from one address. */
    private boolean tooBusy(String address) {
        long now = System.currentTimeMillis();
        long[] slot = recent.computeIfAbsent(address, k -> new long[]{now, 0});
        synchronized (slot) {
            if (now - slot[0] > 60_000) {
                slot[0] = now;
                slot[1] = 0;
            }
            slot[1]++;
            if (recent.size() > 5000) {
                recent.entrySet().removeIf(e -> now - e.getValue()[0] > 60_000);
            }
            return slot[1] > 30;
        }
    }

    private void handle(Socket socket) {
        try (socket) {
            socket.setSoTimeout(5000);
            byte[] c = new byte[16];
            random.nextBytes(c);
            String challenge = HexFormat.of().formatHex(c);
            OutputStream out = socket.getOutputStream();
            out.write(("VOTIFIER 2 " + challenge + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            DataInputStream in = new DataInputStream(socket.getInputStream());
            if (in.readUnsignedShort() != MAGIC) {
                reply(out, "error", "Unsupported protocol");
                return;
            }
            int length = in.readUnsignedShort();
            if (length <= 0 || length > MAX_PAYLOAD) {
                reply(out, "error", "Bad length");
                return;
            }
            byte[] body = new byte[length];
            in.readFully(body);
            String error = accept(new String(body, StandardCharsets.UTF_8), challenge, socket.getInetAddress().getHostAddress());
            if (error == null) {
                reply(out, "ok", null);
            } else {
                reply(out, "error", error);
            }
        } catch (SocketTimeoutException e) {
            // a client that does not finish is dropped
        } catch (IOException e) {
            // closed early
        } catch (RuntimeException e) {
            log.warning("Vote listener: " + e);
        }
    }

    /** Checks the envelope and queues the vote. Returns an error text, or null when the vote was taken (or was a resend). */
    String accept(String envelope, String challenge, String remote) {
        JsonObject outer;
        String payloadText;
        String signature;
        try {
            outer = JsonParser.parseString(envelope).getAsJsonObject();
            payloadText = outer.get("payload").getAsString();
            signature = outer.get("signature").getAsString();
        } catch (RuntimeException e) {
            return "Malformed vote";
        }
        if (!signed(payloadText, signature)) {
            log.warning("Vote from " + remote + " refused: wrong signature.");
            return "Signature does not match";
        }
        try {
            JsonObject p = JsonParser.parseString(payloadText).getAsJsonObject();
            if (!challenge.equals(p.get("challenge").getAsString())) {
                return "Challenge does not match";
            }
            String name = p.get("username").getAsString();
            String site = p.get("serviceName").getAsString();
            String address = p.has("address") ? p.get("address").getAsString() : "";
            long at = p.has("timestamp") ? p.get("timestamp").getAsLong() : System.currentTimeMillis();
            VoteService.Ingest r = service.ingest(Vote.of(name, site, address, at)).join();
            return switch (r) {
                case QUEUED, DUPLICATE -> null;
                case INVALID -> "Invalid vote";
                case TOO_OLD -> "Vote is too old";
                case FUTURE -> "Vote is from the future";
            };
        } catch (RuntimeException e) {
            return "Malformed vote";
        }
    }

    private boolean signed(String payload, String signature) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(token, "HmacSHA256"));
            byte[] expected = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            byte[] given = Base64.getDecoder().decode(signature);
            return MessageDigest.isEqual(expected, given);
        } catch (java.security.GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }

    private static void reply(OutputStream out, String status, String cause) throws IOException {
        JsonObject o = new JsonObject();
        o.addProperty("status", status);
        if (cause != null) {
            o.addProperty("cause", "VotifierError");
            o.addProperty("errorMessage", cause);
        }
        out.write((o + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    @Override
    public void close() {
        running = false;
        try {
            if (server != null) {
                server.close();
            }
        } catch (IOException ignored) {
            // closing
        }
        workers.shutdownNow();
    }
}
