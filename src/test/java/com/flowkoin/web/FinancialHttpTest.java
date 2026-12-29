package com.flowkoin.web;

import com.flowkoin.service.AccountService;
import com.flowkoin.service.BillPaymentService;
import com.flowkoin.service.BillService;
import com.flowkoin.service.CategoryService;
import com.flowkoin.service.TransactionLifecycleService;
import com.flowkoin.service.TransactionService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Two logged-in users. The zone is far from UTC and from the default one, so a
 * date taken from the wrong clock is noticed. The spies are declared here so
 * that every module shares one application context.
 */
@TestPropertySource(properties = {
        "flowkoin.time-zone=Pacific/Kiritimati",
        "flowkoin.financial.lock-timeout=300ms",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.flowkoin.web.BeforeCount",
        "logging.level.org.hibernate.session.metrics=OFF"
})
abstract class FinancialHttpTest extends AuthenticationHttpTest {

    static final ZoneId ZONE = ZoneId.of("Pacific/Kiritimati");

    @MockitoSpyBean
    AccountService accountService;

    @MockitoSpyBean
    CategoryService categoryService;

    @MockitoSpyBean
    TransactionService transactionService;

    @MockitoSpyBean
    TransactionLifecycleService lifecycleService;

    @MockitoSpyBean
    BillService billService;

    @MockitoSpyBean
    BillPaymentService billPaymentService;

    @Autowired
    JsonMapper jsonMapper;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    TransactionTemplate transactionTemplate;

    Client owner;
    Client stranger;
    UUID ownerId;

    @BeforeEach
    void logIn() throws Exception {
        owner = loggedIn();
        ownerId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = ?", UUID.class, email);

        String other = UUID.randomUUID() + "@example.com";
        assertEquals(201, client().register(other, PASSWORD));
        stranger = client();
        assertEquals(200, stranger.login(other, PASSWORD));
    }

    @AfterEach
    void deleteFinancialData() {
        for (String table : List.of(
                "bill_payments", "bills", "transactions", "categories", "accounts")) {
            jdbcTemplate.update("DELETE FROM " + table);
        }
    }

    // ==========================================
    // REQUESTS
    // ==========================================

    interface Request {
        MockHttpServletResponse send() throws Exception;
    }

    MockHttpServletResponse send(Client client, String method, String path, String body)
            throws Exception {
        return switch (method) {
            case "GET" -> client.get(path);
            case "PUT" -> client.put(path, body);
            default -> client.post(path, body);
        };
    }

    JsonNode json(MockHttpServletResponse response) throws Exception {
        return jsonMapper.readTree(response.getContentAsString());
    }

    // ==========================================
    // ERRORS
    // ==========================================

    JsonNode assertProblem(int status, MockHttpServletResponse response) throws Exception {
        assertEquals(status, response.getStatus(), response.getContentAsString());
        assertEquals("application/problem+json", response.getContentType());
        JsonNode problem = json(response);
        assertEquals(status, problem.get("status").asInt());
        return problem;
    }

    void assertStale(MockHttpServletResponse response) throws Exception {
        assertEquals("urn:flowkoin:problem:stale-version",
                assertProblem(409, response).get("type").asString());
    }

    void assertBusy(MockHttpServletResponse response) throws Exception {
        // The whole body: nothing about SQL, locks or tables.
        assertEquals(jsonMapper.readTree("""
                {"status": 503, "title": "Service Unavailable",
                 "detail": "The resource is busy, try again shortly"}
                """), assertProblem(503, response));
        assertEquals("1", response.getHeader("Retry-After"));
    }

    // ==========================================
    // DATABASE
    // ==========================================

    /**
     * Runs the operation while another transaction, left open, holds its locks.
     * One that never gives up fails here and ends once they are released.
     */
    <T> T whileOpen(Runnable first, Callable<T> operation) {
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        return transactionTemplate.execute(status -> {
            first.run();
            try {
                return executor.submit(operation).get(5, TimeUnit.SECONDS);
            } catch (Exception exception) {
                throw new AssertionError("The wait was not bounded", exception);
            } finally {
                executor.shutdown();
            }
        });
    }

    /** Statements that Hibernate prepares for a successful request. */
    long statements(Request request) throws Exception {
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        assertEquals(200, request.send().getStatus());
        return statistics.getPrepareStatementCount();
    }
}
