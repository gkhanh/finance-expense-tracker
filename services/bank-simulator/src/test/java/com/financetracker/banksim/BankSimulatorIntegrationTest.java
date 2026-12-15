package com.financetracker.banksim;

import static org.assertj.core.api.Assertions.assertThat;

import com.financetracker.banksim.config.ChaosSettings;
import com.financetracker.banksim.payout.Payouts;
import com.financetracker.banksim.webhook.Webhooks;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The simulator against real Postgres, with its background jobs off: each test settles payouts
 * and delivers webhooks by hand, and a local HTTP server plays Finance Tracker's webhook endpoint.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "bank.api-key=test-api-key",
        "bank.webhook.secret=test-webhook-secret",
        "bank.jobs.enabled=false",
        "bank.chaos.settle-delay-ms=1000"
})
@Import(BankSimulatorIntegrationTest.Containers.class)
class BankSimulatorIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Receiver RECEIVER = new Receiver();

    @TestConfiguration(proxyBeanMethods = false)
    static class Containers {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:16.16-alpine");
        }

        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    @DynamicPropertySource
    static void webhookUrl(DynamicPropertyRegistry registry) {
        registry.add("bank.webhook.url", RECEIVER::url);
    }

    @LocalServerPort
    int port;

    @Autowired
    TestClock clock;

    @Autowired
    Payouts payouts;

    @Autowired
    Webhooks webhooks;

    @Autowired
    ChaosSettings chaos;

    @Autowired
    JdbcClient jdbc;

    RestClient http;

    @BeforeEach
    void setUp() {
        http = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .defaultHeader("Authorization", "Bearer test-api-key")
                .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> { })
                .build();
        clock.now = Instant.ofEpochSecond(Instant.now().getEpochSecond());
        chaos.reset();
        // Earlier tests may leave undelivered webhooks; only this test's webhooks matter.
        jdbc.sql("UPDATE webhooks SET delivered_at = created_at WHERE delivered_at IS NULL").update();
        RECEIVER.reset();
    }

    @AfterAll
    static void stop() {
        RECEIVER.server.stop(0);
    }

    @Test
    void callsWithoutTheApiKeyAreRefused() {
        ResponseEntity<String> response = RestClient.builder().baseUrl("http://localhost:" + port)
                .defaultStatusHandler(HttpStatusCode::isError, (request, res) -> { }).build()
                .get().uri("/v1/chaos").retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(401);

        ResponseEntity<String> wrongKey = http.get().uri("/v1/chaos").header("Authorization", "Bearer nope")
                .retrieve().toEntity(String.class);
        assertThat(wrongKey.getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void aRetriedPayoutReturnsTheSamePayout() {
        String key = UUID.randomUUID().toString();
        Map<String, Object> body = payout(150_000, "123456789", "ref-" + UUID.randomUUID());

        ResponseEntity<String> first = postPayout(key, body);
        ResponseEntity<String> second = postPayout(key, body);

        assertThat(first.getStatusCode().value()).isEqualTo(202);
        assertThat(second.getStatusCode().value()).isEqualTo(202);
        assertThat(json(second).path("id").asString()).isEqualTo(json(first).path("id").asString());
        assertThat(countPayouts(body)).isEqualTo(1);
    }

    @Test
    void theSameKeyForADifferentPayoutIsRejected() {
        String key = UUID.randomUUID().toString();
        String reference = "ref-" + UUID.randomUUID();
        postPayout(key, payout(150_000, "123456789", reference));

        ResponseEntity<String> changed = postPayout(key, payout(999_000, "123456789", reference));

        assertThat(changed.getStatusCode().value()).isEqualTo(422);
        assertThat(json(changed).path("code").asString()).isEqualTo("idempotency_key_reused");
    }

    @Test
    void parallelRetriesCreateOnePayout() throws Exception {
        String key = UUID.randomUUID().toString();
        Map<String, Object> body = payout(200_000, "123456789", "ref-" + UUID.randomUUID());
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<ResponseEntity<String>>> calls = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                calls.add(pool.submit(() -> postPayout(key, body)));
            }
            Set<String> ids = new HashSet<>();
            for (Future<ResponseEntity<String>> call : calls) {
                ResponseEntity<String> response = call.get();
                assertThat(response.getStatusCode().value()).isEqualTo(202);
                ids.add(json(response).path("id").asString());
            }
            assertThat(ids).hasSize(1);
        }
        assertThat(countPayouts(body)).isEqualTo(1);
    }

    @Test
    void aPayoutSettlesAfterTheDelayAndTellsFinanceTracker() {
        String reference = "ref-" + UUID.randomUUID();
        String id = json(postPayout(UUID.randomUUID().toString(), payout(300_000, "123456789", reference)))
                .path("id").asString();

        payouts.settleDue();
        assertThat(status(id)).isEqualTo("PENDING");   // not due yet

        clock.now = clock.now.plusSeconds(2);
        payouts.settleDue();
        assertThat(status(id)).isEqualTo("SETTLED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM statement_lines WHERE direction = 'DEBIT' AND reference = :r")
                .param("r", reference).query(Long.class).single()).isEqualTo(1);

        webhooks.deliverDue();
        JsonNode webhook = RECEIVER.only(reference);
        assertThat(webhook.path("type").asString()).isEqualTo("payout.settled");
        assertThat(webhook.path("data").path("reference").asString()).isEqualTo(reference);
        assertThat(webhook.path("data").path("amount").asLong()).isEqualTo(300_000);
    }

    @Test
    void aPayoutToAClosedAccountFailsWithoutMovingMoney() {
        String reference = "ref-" + UUID.randomUUID();
        String id = json(postPayout(UUID.randomUUID().toString(), payout(300_000, "000123456", reference)))
                .path("id").asString();

        clock.now = clock.now.plusSeconds(2);
        payouts.settleDue();
        webhooks.deliverDue();

        assertThat(status(id)).isEqualTo("FAILED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM statement_lines WHERE reference = :r")
                .param("r", reference).query(Long.class).single()).isZero();
        assertThat(RECEIVER.only(reference).path("type").asString()).isEqualTo("payout.failed");
    }

    @Test
    void anIncomingTransferIsReportedForTheRightCustomer() {
        String customer = UUID.randomUUID().toString();
        String number = json(http.post().uri("/v1/virtual-accounts").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("customerRef", customer)).retrieve().toEntity(String.class)).path("accountNumber").asString();
        String again = json(http.post().uri("/v1/virtual-accounts").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("customerRef", customer)).retrieve().toEntity(String.class)).path("accountNumber").asString();
        assertThat(again).isEqualTo(number).hasSize(12);

        ResponseEntity<String> incoming = http.post().uri("/v1/simulate/incoming-transfers")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("accountNumber", number, "amount", 500_000, "senderName", "NGUYEN VAN A"))
                .retrieve().toEntity(String.class);
        assertThat(incoming.getStatusCode().value()).isEqualTo(201);

        webhooks.deliverDue();
        JsonNode webhook = RECEIVER.only(number);
        assertThat(webhook.path("type").asString()).isEqualTo("deposit.received");
        assertThat(webhook.path("data").path("accountNumber").asString()).isEqualTo(number);
        assertThat(webhook.path("data").path("transactionId").asString())
                .isEqualTo(json(incoming).path("transactionId").asString());

        ResponseEntity<String> unknown = http.post().uri("/v1/simulate/incoming-transfers")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("accountNumber", "111111111111", "amount", 1, "senderName", "X"))
                .retrieve().toEntity(String.class);
        assertThat(unknown.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void webhooksAreSignedAndRetriedUntilAccepted() {
        RECEIVER.failNext.set(2);
        String number = json(http.post().uri("/v1/virtual-accounts").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("customerRef", UUID.randomUUID().toString())).retrieve().toEntity(String.class))
                .path("accountNumber").asString();
        http.post().uri("/v1/simulate/incoming-transfers").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("accountNumber", number, "amount", 10_000, "senderName", "A"))
                .retrieve().toBodilessEntity();

        webhooks.deliverDue();                       // attempt 1: 500
        assertThat(RECEIVER.accepted).isEmpty();
        webhooks.deliverDue();                       // backoff not over: nothing sent
        assertThat(RECEIVER.attempts.get()).isEqualTo(1);

        clock.now = clock.now.plusSeconds(1);
        webhooks.deliverDue();                       // attempt 2: 500
        clock.now = clock.now.plusSeconds(2);
        webhooks.deliverDue();                       // attempt 3: accepted
        assertThat(RECEIVER.attempts.get()).isEqualTo(3);

        Received received = RECEIVER.accepted.getFirst();
        long timestamp = Long.parseLong(received.signature().split(",")[0].substring(2));
        assertThat(received.signature())
                .isEqualTo(Webhooks.signature("test-webhook-secret", timestamp, received.body()));
        assertThat(received.eventId()).isEqualTo(JSON.readTree(received.body()).path("eventId").asString());
    }

    @Test
    void duplicateChaosSendsTheSameEventTwice() {
        var defaults = chaos.get();
        chaos.set(new com.financetracker.banksim.config.BankProperties.Chaos(
                defaults.payoutFailureRate(), defaults.settleDelayMs(), 0, true, false, false));
        String number = json(http.post().uri("/v1/virtual-accounts").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("customerRef", UUID.randomUUID().toString())).retrieve().toEntity(String.class))
                .path("accountNumber").asString();
        http.post().uri("/v1/simulate/incoming-transfers").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("accountNumber", number, "amount", 10_000, "senderName", "A"))
                .retrieve().toBodilessEntity();

        webhooks.deliverDue();

        assertThat(RECEIVER.accepted).hasSize(2);
        assertThat(RECEIVER.accepted.get(0).eventId()).isEqualTo(RECEIVER.accepted.get(1).eventId());
    }

    @Test
    void aLostWebhookLeavesTheMoneyOnTheStatementWithItsTransactionId() {
        var defaults = chaos.get();
        chaos.set(new com.financetracker.banksim.config.BankProperties.Chaos(
                defaults.payoutFailureRate(), defaults.settleDelayMs(), 0, false, false, true));
        String number = json(http.post().uri("/v1/virtual-accounts").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("customerRef", UUID.randomUUID().toString())).retrieve().toEntity(String.class))
                .path("accountNumber").asString();
        String transactionId = json(http.post().uri("/v1/simulate/incoming-transfers")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("accountNumber", number, "amount", 10_000, "senderName", "A"))
                .retrieve().toEntity(String.class)).path("transactionId").asString();

        webhooks.deliverDue();

        assertThat(RECEIVER.accepted).isEmpty();
        JsonNode statement = json(http.get().uri("/v1/statement?from={from}&to={to}",
                clock.now.minusSeconds(60).toString(), clock.now.plusSeconds(60).toString())
                .retrieve().toEntity(String.class));
        assertThat(statement).anySatisfy(line -> {
            assertThat(line.path("reference").asString()).isEqualTo(number);
            assertThat(line.path("transactionId").asString()).isEqualTo(transactionId);
        });
    }

    private ResponseEntity<String> postPayout(String key, Map<String, Object> body) {
        return http.post().uri("/v1/payouts").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toEntity(String.class);
    }

    private static Map<String, Object> payout(long amount, String account, String reference) {
        return Map.of("amount", amount, "currency", "VND", "beneficiaryAccount", account,
                "beneficiaryName", "TRAN THI B", "reference", reference);
    }

    private long countPayouts(Map<String, Object> body) {
        return jdbc.sql("SELECT COUNT(*) FROM payouts WHERE reference = :r")
                .param("r", body.get("reference")).query(Long.class).single();
    }

    private String status(String id) {
        return json(http.get().uri("/v1/payouts/{id}", id).retrieve().toEntity(String.class)).path("status").asString();
    }

    private static JsonNode json(ResponseEntity<String> response) {
        return JSON.readTree(response.getBody());
    }

    record Received(String eventId, String signature, String body) {}

    /** Finance Tracker's webhook endpoint: answers 500 {@code failNext} times, then 200. */
    static final class Receiver {
        final HttpServer server;
        final List<Received> accepted = new CopyOnWriteArrayList<>();
        final AtomicInteger attempts = new AtomicInteger();
        final AtomicInteger failNext = new AtomicInteger();

        Receiver() {
            try {
                server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            server.createContext("/webhooks/bank", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                attempts.incrementAndGet();
                int status = 200;
                if (failNext.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                    status = 500;
                } else {
                    accepted.add(new Received(exchange.getRequestHeaders().getFirst(Webhooks.EVENT_ID_HEADER),
                            exchange.getRequestHeaders().getFirst(Webhooks.SIGNATURE_HEADER), body));
                }
                exchange.sendResponseHeaders(status, -1);
                exchange.close();
            });
            server.start();
        }

        String url() {
            return "http://localhost:" + server.getAddress().getPort() + "/webhooks/bank";
        }

        void reset() {
            accepted.clear();
            attempts.set(0);
            failNext.set(0);
        }

        /** The one accepted webhook about this test's payout reference or account number. */
        JsonNode only(String about) {
            List<Received> mine = accepted.stream().filter(r -> r.body().contains("\"" + about + "\"")).toList();
            assertThat(mine).hasSize(1);
            return JSON.readTree(mine.getFirst().body());
        }
    }

    static final class TestClock extends Clock {
        volatile Instant now = Instant.now();

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    }
}
