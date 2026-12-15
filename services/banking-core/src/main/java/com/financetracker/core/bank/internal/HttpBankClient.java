package com.financetracker.core.bank.internal;

import com.financetracker.core.bank.BankClient;
import com.financetracker.core.shared.config.CoreProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link BankClient} over HTTP. Short timeouts: a hanging bank must not pile up threads here,
 * and after a timeout the payout dispatcher simply tries again later with the same key.
 */
@Component
class HttpBankClient implements BankClient {

    private final RestClient http;
    private final JsonMapper json;

    HttpBankClient(CoreProperties properties, JsonMapper json) {
        CoreProperties.Bank bank = properties.bank();
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(bank.timeout());
        this.http = RestClient.builder()
                .requestFactory(factory)
                .baseUrl(bank.baseUrl())
                .defaultHeader("Authorization", "Bearer " + bank.apiKey())
                // Status codes are handled by the caller of each request, not as exceptions.
                .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> { })
                .build();
        this.json = json;
    }

    @Override
    public VirtualAccount openVirtualAccount(String customerRef) {
        JsonNode body = call(() -> http.post().uri("/v1/virtual-accounts")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("customerRef", customerRef))
                .retrieve().toEntity(String.class));
        return new VirtualAccount(body.path("accountNumber").asString(), body.path("bankName").asString());
    }

    @Override
    public PayoutAnswer createPayout(String idempotencyKey, PayoutRequest request) {
        ResponseEntity<String> response;
        try {
            response = http.post().uri("/v1/payouts")
                    .header("Idempotency-Key", idempotencyKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve().toEntity(String.class);
        } catch (RestClientException e) {
            // Timeout or connection error: the bank may have the payout. Only a retry with the
            // same key can tell.
            return new PayoutAnswer(PayoutAnswer.Outcome.UNKNOWN, null, e.getClass().getSimpleName());
        }
        int status = response.getStatusCode().value();
        if (status >= 200 && status < 300) {
            return new PayoutAnswer(PayoutAnswer.Outcome.ACCEPTED, payout(json.readTree(response.getBody())), null);
        }
        if (status >= 400 && status < 500 && status != 401 && status != 408 && status != 429) {
            String code = response.getBody() == null ? "" : json.readTree(response.getBody()).path("code").asString();
            return new PayoutAnswer(PayoutAnswer.Outcome.REJECTED, null, "HTTP " + status + " " + code);
        }
        // 5xx, and 4xx that are about us or the moment (bad API key, throttling): not the
        // payout's fault, so never a reason to fail the customer's withdrawal.
        return new PayoutAnswer(PayoutAnswer.Outcome.UNKNOWN, null, "HTTP " + status);
    }

    @Override
    public Optional<Payout> findPayout(UUID payoutId) {
        ResponseEntity<String> response = exchange(() -> http.get().uri("/v1/payouts/{id}", payoutId)
                .retrieve().toEntity(String.class));
        if (response.getStatusCode().value() == 404) {
            return Optional.empty();
        }
        return Optional.of(payout(ok(response)));
    }

    @Override
    public List<StatementLine> statement(Instant from, Instant to) {
        JsonNode body = call(() -> http.get()
                .uri("/v1/statement?from={from}&to={to}", from.toString(), to.toString())
                .retrieve().toEntity(String.class));
        List<StatementLine> lines = new ArrayList<>();
        for (JsonNode line : body) {
            JsonNode transaction = line.path("transactionId");
            lines.add(new StatementLine(UUID.fromString(line.path("id").asString()), line.path("direction").asString(),
                    line.path("amount").asLong(), line.path("currency").asString(),
                    line.path("counterparty").asString(), line.path("reference").asString(),
                    transaction.isString() ? UUID.fromString(transaction.asString()) : null,
                    Instant.parse(line.path("createdAt").asString())));
        }
        return lines;
    }

    @Override
    public UUID simulateIncomingTransfer(String accountNumber, long amount, String senderName) {
        JsonNode body = call(() -> http.post().uri("/v1/simulate/incoming-transfers")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("accountNumber", accountNumber, "amount", amount, "senderName", senderName))
                .retrieve().toEntity(String.class));
        return UUID.fromString(body.path("transactionId").asString());
    }

    private static Payout payout(JsonNode body) {
        String reason = body.path("failureReason").isString() ? body.path("failureReason").asString() : null;
        return new Payout(UUID.fromString(body.path("id").asString()), body.path("status").asString(), reason);
    }

    private JsonNode call(java.util.function.Supplier<ResponseEntity<String>> request) {
        return ok(exchange(request));
    }

    private static ResponseEntity<String> exchange(java.util.function.Supplier<ResponseEntity<String>> request) {
        try {
            return request.get();
        } catch (RestClientException e) {
            throw new BankUnavailableException("The bank did not answer", e);
        }
    }

    private JsonNode ok(ResponseEntity<String> response) {
        if (!response.getStatusCode().is2xxSuccessful()) {
            throw new BankUnavailableException("The bank answered HTTP " + response.getStatusCode().value(), null);
        }
        return json.readTree(response.getBody());
    }
}
