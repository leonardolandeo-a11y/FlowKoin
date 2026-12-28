package com.flowkoin.web;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** Over real HTTP: a chunked body declares no length. */
class RequestBodyLimitTest extends AuthenticationHttpTest {

    private static final int LIMIT = 16 * 1024;

    @Test
    void shouldAcceptBodyAtTheLimit() throws Exception {
        assertEquals(401, send(declared(LIMIT)).statusCode());
        assertEquals(401, send(chunked(LIMIT)).statusCode());
    }

    @Test
    void shouldRejectDeclaredBodyOverTheLimit() throws Exception {
        assertTooLarge(send(declared(LIMIT + 1)));
    }

    @Test
    void shouldRejectChunkedBodyOverTheLimit() throws Exception {
        assertTooLarge(send(chunked(LIMIT + 1)));
    }

    private void assertTooLarge(HttpResponse<String> response) {
        assertEquals(413, response.statusCode());
        assertEquals("application/problem+json",
                response.headers().firstValue("Content-Type").orElse(""));
    }

    // A login with a wrong password, padded with spaces to the wanted size.
    private static byte[] login(int size) {
        String json = "{\"email\": \"nobody@example.com\", \"password\": \"wrong password\"}";
        return (json + " ".repeat(size - json.length())).getBytes(StandardCharsets.UTF_8);
    }

    private static HttpRequest.BodyPublisher declared(int size) {
        return HttpRequest.BodyPublishers.ofByteArray(login(size));
    }

    private static HttpRequest.BodyPublisher chunked(int size) {
        return HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(login(size)));
    }

    private HttpResponse<String> send(HttpRequest.BodyPublisher body) throws Exception {
        String base = "http://localhost:" + port + "/api/auth/";

        try (HttpClient http = HttpClient.newHttpClient()) {

            String cookie = http.send(
                            HttpRequest.newBuilder(URI.create(base + "me")).build(),
                            HttpResponse.BodyHandlers.discarding())
                    .headers().allValues("Set-Cookie").stream()
                    .filter(value -> value.startsWith("XSRF-TOKEN="))
                    .findFirst().orElseThrow()
                    .split(";")[0];

            return http.send(HttpRequest.newBuilder(URI.create(base + "login"))
                            .header("Content-Type", "application/json")
                            .header("Cookie", cookie)
                            .header("X-XSRF-TOKEN", cookie.substring(cookie.indexOf('=') + 1))
                            .POST(body)
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }
}
