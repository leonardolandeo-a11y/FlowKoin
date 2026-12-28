package com.flowkoin.web;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AuthenticationTest extends AuthenticationHttpTest {

    // ==========================================
    // REGISTRATION
    // ==========================================

    @Test
    void shouldStoreOnlyAPasswordHash() {
        String hash = jdbcTemplate.queryForObject(
                "SELECT password_hash FROM users WHERE email = ?", String.class, email);
        assertTrue(hash.startsWith("{bcrypt}$2"));
        assertFalse(hash.contains(PASSWORD));
    }

    @Test
    void shouldValidateRegistration() throws Exception {

        Client client = client();

        assertEquals(409, client.register(email.toUpperCase(), PASSWORD));
        assertEquals(400, client.register("not-an-email", PASSWORD));
        assertEquals(400, client.register("a@example.com", "eleven char"));
        assertEquals(400, client.register("a@example.com", " ".repeat(12)));
        assertEquals(400, client.register("a@example.com", "ñ".repeat(37)));
        assertEquals(400, client.post("/api/auth/register", """
                {"name": "x", "email": "a@example.com", "password": "%s", "defaultCurrency": "XXXX"}
                """.formatted(PASSWORD)).getStatus());
        assertEquals(400, client.post("/api/auth/register", "{}").getStatus());
        assertEquals(1, count("users"));

        assertEquals(201, client.register("a@example.com", "ñ".repeat(36)));
    }

    @Test
    void shouldRegisterEmailOnceConcurrently() throws Exception {

        List<Integer> statuses = inParallel(4, () -> client().register("same@example.com", PASSWORD));

        assertEquals(1, statuses.stream().filter(status -> status == 201).count());
        assertEquals(3, statuses.stream().filter(status -> status == 409).count());
    }

    // ==========================================
    // LOGIN AND LOGOUT
    // ==========================================

    @Test
    void shouldLogInAndOut() throws Exception {

        Client client = client();
        assertEquals(401, client.me());
        assertEquals(200, client.login(" " + email.toUpperCase() + " ", PASSWORD));

        MockHttpServletResponse me = client.get("/api/auth/me");
        assertEquals(200, me.getStatus());
        assertTrue(me.getContentAsString().contains(email));

        Cookie stolen = client.session;
        assertEquals(204, client.post("/api/auth/logout", "").getStatus());
        assertEquals(0, count("spring_session"));

        // The old session ID no longer works anywhere.
        Client thief = client();
        thief.session = stolen;
        assertEquals(401, thief.me());
    }

    @Test
    void shouldProtectSessionCookie() throws Exception {
        Client client = loggedIn();
        assertTrue(client.session.isHttpOnly());
        assertTrue(client.session.getSecure());
        assertEquals("Strict", client.session.getAttribute("SameSite"));
        assertTrue(client.csrf.getSecure());
        assertFalse(client.csrf.isHttpOnly());
    }

    @Test
    void shouldSendProtectedCookiesOverHttp() throws Exception {

        try (HttpClient http = HttpClient.newHttpClient()) {

            URI base = URI.create("http://localhost:" + port);
            String csrf = http.send(
                    HttpRequest.newBuilder(base.resolve("/api/auth/me")).build(),
                    HttpResponse.BodyHandlers.ofString()
            ).headers().firstValue("Set-Cookie").orElseThrow().split("[=;]")[1];

            HttpResponse<String> login = http.send(
                    HttpRequest.newBuilder(base.resolve("/api/auth/login"))
                            .header("Content-Type", "application/json")
                            .header("Cookie", CSRF + "=" + csrf)
                            .header("X-XSRF-TOKEN", csrf)
                            .POST(HttpRequest.BodyPublishers.ofString("""
                                    {"email": "%s", "password": "%s"}
                                    """.formatted(email, PASSWORD)))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );

            assertEquals(200, login.statusCode());
            List<String> cookies = login.headers().allValues("Set-Cookie");
            assertTrue(cookies.stream().anyMatch(cookie -> cookie.startsWith(SESSION + "=")));

            for (String cookie : cookies) {
                assertTrue(cookie.contains("; Secure"));
                assertTrue(cookie.contains("; SameSite=Strict"));
                assertEquals(cookie.startsWith(SESSION), cookie.contains("; HttpOnly"));
            }
        }
    }

    @Test
    void shouldGiveTheSameAnswerForEveryFailedLogin() throws Exception {

        jdbcTemplate.update("""
                INSERT INTO users (id, name, email, password_hash, default_currency, active, created_at)
                SELECT gen_random_uuid(), name, 'inactive@example.com', password_hash, 'PEN', FALSE, NOW()
                FROM users WHERE email = ?
                """, email);

        List<String> bodies = new ArrayList<>();
        for (String[] credentials : new String[][]{
                {email, "wrong password"},
                {"unknown@example.com", PASSWORD},
                {"inactive@example.com", PASSWORD}
        }) {
            MockHttpServletResponse response = client().post("/api/auth/login", """
                    {"email": "%s", "password": "%s"}
                    """.formatted(credentials[0], credentials[1]));
            assertEquals(401, response.getStatus());
            bodies.add(response.getContentAsString());
        }

        assertEquals(1, bodies.stream().distinct().count());
        assertEquals(0, count("spring_session"));
    }

    @Test
    void shouldNotAcceptPasswordExtendedBeyondBcryptLimit() throws Exception {
        String longest = "x".repeat(72);
        assertEquals(201, client().register("long@example.com", longest));
        assertEquals(401, client().login("long@example.com", longest + "y"));
        assertEquals(200, client().login("long@example.com", longest));
    }

    @Test
    void shouldReplaceSessionAndCsrfTokenOnLogin() throws Exception {

        Client client = loggedIn();
        Cookie firstSession = client.session;
        Cookie firstCsrf = client.csrf;

        assertEquals(200, client.login(email, PASSWORD));
        assertNotEquals(firstSession.getValue(), client.session.getValue());
        assertNotEquals(firstCsrf.getValue(), client.csrf.getValue());
        assertEquals(1, count("spring_session"));
    }

    // ==========================================
    // ACCESS CONTROL
    // ==========================================

    @Test
    void shouldBeClosedByDefaultWithoutCreatingSessions() throws Exception {
        assertEquals(401, client().get("/api/anything").getStatus());
        assertEquals(401, client().get("/actuator/env").getStatus());
        assertEquals(401, client().changePassword(PASSWORD, NEW_PASSWORD));
        assertEquals(200, client().get("/actuator/health").getStatus());
        assertEquals(404, loggedIn().get("/api/anything").getStatus());
        assertEquals(1, count("spring_session"));
    }

    @Test
    void shouldRequireCsrfToken() throws Exception {

        Client client = loggedIn();
        String login = "{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, PASSWORD);

        for (String path : List.of("/api/auth/login", "/api/auth/logout", "/api/auth/password")) {
            assertEquals(403, mockMvc.perform(MockMvcRequestBuilders.post(path)
                    .cookie(client.session, client.csrf)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(login)).andReturn().getResponse().getStatus());
        }

        assertEquals(200, client.me());
    }

    // ==========================================
    // PASSWORD CHANGE
    // ==========================================

    @Test
    void shouldChangePasswordAndCloseOtherSessions() throws Exception {

        Client current = loggedIn();
        Client other = loggedIn();
        Cookie previous = current.session;

        assertEquals(204, current.changePassword(PASSWORD, NEW_PASSWORD));

        assertEquals(200, current.me());
        assertNotEquals(previous.getValue(), current.session.getValue());
        assertEquals(401, other.me());
        assertEquals(401, client().login(email, PASSWORD));
        assertEquals(200, client().login(email, NEW_PASSWORD));
    }

    @Test
    void shouldNotCloseSessionsOfOtherUsers() throws Exception {
        assertEquals(201, client().register("other@example.com", PASSWORD));
        Client other = client();
        assertEquals(200, other.login("other@example.com", PASSWORD));

        assertEquals(204, loggedIn().changePassword(PASSWORD, NEW_PASSWORD));
        assertEquals(200, other.me());
    }

    @Test
    void shouldRejectInvalidPasswordChange() throws Exception {

        Client client = loggedIn();

        assertEquals(400, client.changePassword("wrong password", NEW_PASSWORD));
        assertEquals(400, client.changePassword(PASSWORD, "short"));
        assertEquals(400, client.changePassword(PASSWORD, PASSWORD));
        assertEquals(200, client.me());
        assertEquals(200, client().login(email, PASSWORD));
    }

    // ==========================================
    // LOGIN LIMITS
    // ==========================================

    @Test
    void shouldBlockEmailOnlyFromTheSameAddress() throws Exception {

        for (int i = 0; i < 5; i++) {
            assertEquals(401, client().login(email, "wrong password"));
        }

        assertEquals(429, client().login(email, PASSWORD));
        assertEquals(200, new Client("192.0.2.2").login(email, PASSWORD));

        jdbcTemplate.update("UPDATE login_attempts SET attempted_at = attempted_at - INTERVAL '15 minutes'");
        assertEquals(200, client().login(email, PASSWORD));
        assertEquals(0, count("login_attempts"));
    }

    @Test
    void shouldForgetFailuresAfterSuccess() throws Exception {
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 4; i++) {
                assertEquals(401, client().login(email, "wrong password"));
            }
            assertEquals(200, client().login(email, PASSWORD));
        }
    }

    @Test
    void shouldBlockAddressThatTriesManyEmails() throws Exception {

        jdbcTemplate.update("""
                INSERT INTO login_attempts (email_hash, ip_address, attempted_at)
                SELECT 'hash-' || i, '192.0.2.1', NOW() FROM GENERATE_SERIES(1, 50) i
                """);

        assertEquals(429, client().login(email, PASSWORD));
        assertEquals(200, new Client("192.0.2.2").login(email, PASSWORD));
    }

    @Test
    void shouldLimitPasswordGuessingFromOpenSession() throws Exception {
        Client client = loggedIn();
        for (int i = 0; i < 5; i++) {
            assertEquals(400, client.changePassword("wrong password", NEW_PASSWORD));
        }
        assertEquals(429, client.changePassword(PASSWORD, NEW_PASSWORD));
    }

    @Test
    void shouldCountParallelGuesses() throws Exception {

        List<Integer> statuses = inParallel(8, () -> client().login(email, "wrong password"));

        assertEquals(5, statuses.stream().filter(status -> status == 401).count());
        assertEquals(3, statuses.stream().filter(status -> status == 429).count());
    }
}
