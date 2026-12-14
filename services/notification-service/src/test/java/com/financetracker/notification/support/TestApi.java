package com.financetracker.notification.support;

import java.net.HttpCookie;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A small HTTP client for integration tests. It never throws on 4xx/5xx: tests assert on the
 * status, headers and body of error responses as much as on successful ones.
 */
public final class TestApi {

    public static final JsonMapper JSON = JsonMapper.builder().build();

    private final RestClient client;

    public TestApi(int port) {
        this.client = RestClient.builder()
                // Buffer bodies so requests carry a Content-Length (as browsers send), not chunks.
                .requestFactory(new BufferingClientHttpRequestFactory(new JdkClientHttpRequestFactory()))
                .baseUrl("http://localhost:" + port)
                .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> { })
                .build();
    }

    public Request get(String path) {
        return new Request(HttpMethod.GET, path);
    }

    public Request post(String path) {
        return new Request(HttpMethod.POST, path);
    }

    public Request put(String path) {
        return new Request(HttpMethod.PUT, path);
    }

    public Request delete(String path) {
        return new Request(HttpMethod.DELETE, path);
    }

    public final class Request {
        private final HttpMethod method;
        private final String path;
        private final HttpHeaders headers = new HttpHeaders();
        private Object body;
        private MediaType contentType;

        private Request(HttpMethod method, String path) {
            this.method = method;
            this.path = path;
        }

        public Request bearer(String accessToken) {
            headers.setBearerAuth(accessToken);
            return this;
        }

        public Request cookie(String name, String value) {
            headers.add(HttpHeaders.COOKIE, name + "=" + value);
            return this;
        }

        public Request header(String name, String value) {
            headers.add(name, value);
            return this;
        }

        /** Simulates a client IP behind the proxy (Tomcat trusts X-Forwarded-For from localhost). */
        public Request fromIp(String ip) {
            return header("X-Forwarded-For", ip);
        }

        public Request json(Object value) {
            return rawJson(JSON.writeValueAsString(value));
        }

        public Request rawJson(String json) {
            this.body = json;
            this.contentType = MediaType.APPLICATION_JSON;
            return this;
        }

        public Request multipart(MultiValueMap<String, Object> parts) {
            this.body = parts;
            this.contentType = MediaType.MULTIPART_FORM_DATA;
            return this;
        }

        public Response send() {
            ResponseEntity<byte[]> entity = spec().retrieve().toEntity(byte[].class);
            return new Response(entity.getStatusCode().value(), entity.getBody(), entity.getHeaders());
        }

        private RestClient.RequestHeadersSpec<?> spec() {
            RestClient.RequestBodySpec spec = client.method(method).uri(path).headers(h -> h.addAll(headers));
            if (body != null) {
                spec.contentType(contentType).body(body);
            }
            return spec;
        }
    }

    public record Response(int status, byte[] bytes, HttpHeaders headers) {

        public String text() {
            return bytes == null ? "" : new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        }

        public JsonNode json() {
            return JSON.readTree(text());
        }

        /** A top-level string field of the JSON body. */
        public String field(String name) {
            return json().path(name).asString();
        }

        /** The value of a cookie set by this response, if any. */
        public Optional<String> cookie(String name) {
            return setCookie(name).map(header -> HttpCookie.parse(header).getFirst().getValue());
        }

        /** The full Set-Cookie header for this cookie, with its attributes. */
        public Optional<String> setCookie(String name) {
            List<String> all = headers.getOrEmpty(HttpHeaders.SET_COOKIE);
            return all.stream().filter(header -> header.startsWith(name + "=")).findFirst();
        }

        @Override
        public String toString() {
            return "HTTP " + status + " " + text();
        }
    }
}
