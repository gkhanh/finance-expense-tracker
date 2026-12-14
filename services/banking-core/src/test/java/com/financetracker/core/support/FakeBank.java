package com.financetracker.core.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;

/**
 * Plays the partner bank for banking-core's tests, with switchable behaviour per test: accept,
 * reject, fail with 500, or accept and then answer too late (the case that must not pay twice).
 * Like the real simulator it keeps one payout per idempotency key.
 */
public final class FakeBank {

    public static final String API_KEY = "test-bank-key";
    public static final String WEBHOOK_SECRET = "test-webhook-secret";
    /** Longer than banking.bank.timeout in application-test.yml. */
    private static final long SLOW_ANSWER_MS = 1_500;

    public enum PayoutMode { ACCEPT, REJECT, ERROR, ACCEPT_THEN_TIMEOUT }

    public record Payout(UUID id, String key, JsonNode request) {}

    public record IncomingTransfer(String accountNumber, long amount, String senderName) {}

    private static final FakeBank INSTANCE = new FakeBank();

    private final String url;
    private volatile PayoutMode mode = PayoutMode.ACCEPT;
    private final Map<String, Payout> payoutsByKey = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> callsByKey = new ConcurrentHashMap<>();
    private final Map<UUID, String[]> statusById = new ConcurrentHashMap<>();
    private final Map<String, String> accountsByCustomer = new ConcurrentHashMap<>();
    private final List<IncomingTransfer> incoming = new CopyOnWriteArrayList<>();
    private final AtomicInteger accountCounter = new AtomicInteger(10_000_000);

    private FakeBank() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.createContext("/v1/", this::handle);
            Thread starter = new Thread(server::start, "fake-bank-starter");
            starter.setDaemon(true);
            starter.start();
            starter.join();
            url = "http://127.0.0.1:" + server.getAddress().getPort();
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    public static FakeBank get() {
        return INSTANCE;
    }

    public String url() {
        return url;
    }

    public void mode(PayoutMode mode) {
        this.mode = mode;
    }

    /** Back to accepting payouts; recorded payouts stay (tests look them up by key). */
    public void reset() {
        mode = PayoutMode.ACCEPT;
    }

    /** How many payouts exist for this key: must never be more than 1. */
    public int payoutsFor(String key) {
        return payoutsByKey.containsKey(key) ? 1 : 0;
    }

    public Payout payout(String key) {
        return payoutsByKey.get(key);
    }

    /** How many times banking-core asked for a payout with this key (retries included). */
    public int callsFor(String key) {
        AtomicInteger calls = callsByKey.get(key);
        return calls == null ? 0 : calls.get();
    }

    /** What GET /v1/payouts/{id} answers (the stuck-withdrawal job asks this). */
    public void settle(UUID payoutId, String status, String failureReason) {
        statusById.put(payoutId, new String[] {status, failureReason});
    }

    public List<IncomingTransfer> incomingTransfers() {
        return List.copyOf(incoming);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!("Bearer " + API_KEY).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                respond(exchange, 401, "{\"code\":\"invalid_api_key\"}");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            JsonNode body = method.equals("POST")
                    ? TestApi.JSON.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                    : null;
            if (method.equals("POST") && path.equals("/v1/virtual-accounts")) {
                String number = accountsByCustomer.computeIfAbsent(body.path("customerRef").asString(),
                        ref -> "9704" + accountCounter.incrementAndGet());
                respond(exchange, 200, TestApi.JSON.writeValueAsString(
                        Map.of("accountNumber", number, "bankName", "Fake Bank")));
            } else if (method.equals("POST") && path.equals("/v1/simulate/incoming-transfers")) {
                incoming.add(new IncomingTransfer(body.path("accountNumber").asString(), body.path("amount").asLong(),
                        body.path("senderName").asString()));
                respond(exchange, 201, "{\"transactionId\":\"" + UUID.randomUUID() + "\"}");
            } else if (method.equals("POST") && path.equals("/v1/payouts")) {
                createPayout(exchange, body);
            } else if (method.equals("GET") && path.startsWith("/v1/payouts/")) {
                UUID id = UUID.fromString(path.substring("/v1/payouts/".length()));
                String[] status = statusById.get(id);
                boolean known = payoutsByKey.values().stream().anyMatch(p -> p.id().equals(id));
                if (!known) {
                    respond(exchange, 404, "{\"code\":\"payout_not_found\"}");
                    return;
                }
                respond(exchange, 200, payoutJson(id, status == null ? "PENDING" : status[0],
                        status == null ? null : status[1]));
            } else {
                respond(exchange, 404, "{}");
            }
        }
    }

    private void createPayout(HttpExchange exchange, JsonNode body) throws IOException {
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        callsByKey.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
        PayoutMode current = mode;
        switch (current) {
            case REJECT -> respond(exchange, 422, "{\"code\":\"beneficiary_account_invalid\"}");
            case ERROR -> respond(exchange, 500, "{\"code\":\"internal_error\"}");
            case ACCEPT, ACCEPT_THEN_TIMEOUT -> {
                Payout payout = payoutsByKey.computeIfAbsent(key, k -> new Payout(UUID.randomUUID(), k, body));
                if (current == PayoutMode.ACCEPT_THEN_TIMEOUT) {
                    try {
                        Thread.sleep(SLOW_ANSWER_MS);   // the payout exists, the answer comes too late
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                respond(exchange, 202, payoutJson(payout.id(), "PENDING", null));
            }
        }
    }

    private static String payoutJson(UUID id, String status, String failureReason) {
        Map<String, Object> json = new java.util.LinkedHashMap<>();
        json.put("id", id.toString());
        json.put("status", status);
        json.put("failureReason", failureReason);
        return TestApi.JSON.writeValueAsString(json);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        try {
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (IOException e) {
            // The client already gave up (timeout case): nothing to answer.
        }
    }
}
