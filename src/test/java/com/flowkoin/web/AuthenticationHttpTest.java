package com.flowkoin.web;

import com.flowkoin.TestcontainersConfiguration;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springdoc.webmvc.api.OpenApiWebMvcResource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs through the real security and session filters. The embedded server is
 * needed even with MockMvc: without it Spring Boot ignores the cookie settings.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "flowkoin.security.password-strength=4"
)
// Every response of these tests is checked against the document.
@TestPropertySource(properties = "springdoc.api-docs.enabled=true")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
abstract class AuthenticationHttpTest {

    static final String PASSWORD = "correct horse battery";
    static final String NEW_PASSWORD = "another long password";
    static final String SESSION = "FLOWKOIN_SESSION";
    static final String CSRF = "XSRF-TOKEN";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @LocalServerPort
    int port;

    @Autowired
    ObjectProvider<OpenApiWebMvcResource> documentation;

    // The document is the same in every context, so it is generated once.
    static ApiDocument document;

    String email;

    /** Keeps cookies between requests and sends the CSRF header, like a browser app. */
    class Client {

        private final String ipAddress;
        Cookie session;
        Cookie csrf;

        Client(String ipAddress) {
            this.ipAddress = ipAddress;
        }

        // Already encoded.
        MockHttpServletResponse get(URI uri) throws Exception {
            return send(MockMvcRequestBuilders.get(uri));
        }

        MockHttpServletResponse get(String path) throws Exception {
            return send(MockMvcRequestBuilders.get(path));
        }

        MockHttpServletResponse post(String path, String body) throws Exception {
            return write(HttpMethod.POST, path, body);
        }

        MockHttpServletResponse put(String path, String body) throws Exception {
            return write(HttpMethod.PUT, path, body);
        }

        MockHttpServletResponse write(
                HttpMethod method, String path, String body, String... idempotencyKeys
        ) throws Exception {

            if (csrf == null) {
                get("/api/auth/me");
            }

            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(method, path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body)
                    .header("X-XSRF-TOKEN", csrf.getValue());

            for (String key : idempotencyKeys) {
                request.header("Idempotency-Key", key);
            }

            return send(request);
        }

        private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {

            request.with(raw -> {
                raw.setRemoteAddr(ipAddress);
                return raw;
            });
            if (session != null) {
                request.cookie(session);
            }
            if (csrf != null) {
                request.cookie(csrf);
            }

            MvcResult result = mockMvc.perform(request).andReturn();
            MockHttpServletResponse response = result.getResponse();
            if (document != null) {
                document.check(result.getRequest().getMethod(), result.getRequest().getRequestURI(), response);
            }
            assertFalse(response.getContentAsString().contains("bcrypt"), "password hash exposed");

            for (Cookie cookie : response.getCookies()) {
                Cookie kept = cookie.getMaxAge() == 0 ? null : cookie;
                if (cookie.getName().equals(SESSION)) {
                    session = kept;
                } else if (cookie.getName().equals(CSRF)) {
                    csrf = kept;
                }
            }

            return response;
        }

        int register(String email, String password) throws Exception {
            return post("/api/auth/register", """
                    {"name": "Test", "email": "%s", "password": "%s", "defaultCurrency": "PEN"}
                    """.formatted(email, password)).getStatus();
        }

        int login(String email, String password) throws Exception {
            return post("/api/auth/login", """
                    {"email": "%s", "password": "%s"}
                    """.formatted(email, password)).getStatus();
        }

        int changePassword(String current, String replacement) throws Exception {
            return post("/api/auth/password", """
                    {"currentPassword": "%s", "newPassword": "%s"}
                    """.formatted(current, replacement)).getStatus();
        }

        int me() throws Exception {
            return get("/api/auth/me").getStatus();
        }
    }

    Client client() {
        return new Client("192.0.2.1");
    }

    Client loggedIn() throws Exception {
        Client client = client();
        assertEquals(200, client.login(email, PASSWORD));
        return client;
    }

    int count(String table) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    @BeforeEach
    void registerUser() throws Exception {
        email = UUID.randomUUID() + "@example.com";
        assertEquals(201, client().register(email, PASSWORD));
    }

    @BeforeEach
    void loadDocument() throws Exception {
        OpenApiWebMvcResource resource = documentation.getIfAvailable();
        if (document == null && resource != null) {
            document = new ApiDocument(
                    resource.openapiJson(new MockHttpServletRequest(), "/v3/api-docs", Locale.ROOT));
        }
    }

    @AfterEach
    void cleanUp() {
        for (String table : List.of("spring_session", "login_attempts", "registration_attempts", "users")) {
            jdbcTemplate.update("DELETE FROM " + table);
        }
    }

    interface Request {
        int send() throws Exception;
    }

    static List<Integer> inParallel(int requests, Request request) throws Exception {

        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {

            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return request.send();
                }));
            }
            start.countDown();

            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(20, TimeUnit.SECONDS));
            }
            return statuses;
        }
    }
}
