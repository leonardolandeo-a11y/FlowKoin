package com.flowkoin.web;

import com.flowkoin.service.AccountService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;

import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

/** Conventions that every endpoint shares. */
class ApiErrorTest extends AccountHttpTest {

    @Test
    void shouldHideUnexpectedErrors() throws Exception {
        fail(new IllegalStateException("secret: SELECT * FROM users"));

        JsonNode problem = assertProblem(500, owner.get(ACCOUNTS));
        assertEquals("Unexpected error", problem.get("detail").asString());
        assertFalse(problem.toString().contains("secret"));
    }

    // Thrown by the JDK, it means a bug and not a missing resource.
    @Test
    void shouldNotReportLibraryFailureAsNotFound() throws Exception {
        fail(new NoSuchElementException("No value present"));
        assertProblem(500, owner.get(ACCOUNTS));
    }

    @Test
    void shouldHideLibraryMessages() throws Exception {
        fail(new IllegalArgumentException("secret"));
        assertEquals("Invalid request",
                assertProblem(400, owner.get(ACCOUNTS)).get("detail").asString());
    }

    @Test
    void shouldKeepFrameworkStatuses() throws Exception {
        assertProblem(405, owner.put(ACCOUNTS, "{}"));
        assertProblem(404, owner.get("/api/nothing"));
    }

    @Test
    void shouldNotRepeatPasswordInErrors() throws Exception {
        String body = """
                {"email": "%s", "password": {"nested": "%s"}}
                """.formatted(email, PASSWORD);
        assertFalse(assertProblem(400, client().post("/api/auth/login", body))
                .toString().contains(PASSWORD));

        // Unknown fields are refused by the authentication endpoints too.
        assertProblem(400, client().post("/api/auth/login", """
                {"email": "%s", "password": "%s", "admin": true}
                """.formatted(email, PASSWORD)));
    }

    private void fail(RuntimeException exception) {
        doThrow(exception).when(AopTestUtils.<AccountService>
                getUltimateTargetObject(accountService)).listActiveAccounts(any());
    }
}
