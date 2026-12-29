package com.flowkoin.web;

import com.flowkoin.service.AccountService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;

import java.util.List;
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

    // Only InvalidRequestException blames the client. Anything else is a bug.
    @Test
    void shouldNotReportProgrammingErrorAsClientError() throws Exception {
        for (RuntimeException exception : List.of(
                new IllegalArgumentException("secret"), new IllegalStateException("secret"),
                new NullPointerException("secret"), new ArithmeticException("secret"))) {
            fail(exception);
            JsonNode problem = assertProblem(500, owner.get(ACCOUNTS));
            assertEquals("Unexpected error", problem.get("detail").asString());
        }
    }

    // Every module: no invalid value may reach a check that nobody maps.
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', value = {
            "/api/auth/register | {`name`: `a\\u0000b`, `email`: `a@example.com`, `password`: `long enough password`, `defaultCurrency`: `PEN`}",
            "/api/auth/register | {`name`: `Ana`, `email`: `a\\u0000@example.com`, `password`: `long enough password`, `defaultCurrency`: `PEN`}",
            "/api/auth/register | {`name`: `Ana`, `email`: `a@example.com`, `password`: `short`, `defaultCurrency`: `PEN`}",
            "/api/auth/register | {`name`: `Ana`, `email`: `a@example.com`, `password`: `ññññññññññññññññññññññññññññññññññññññññ`, `defaultCurrency`: `PEN`}",
            "/api/auth/register | {`name`: `Ana`, `email`: `a@example.com`, `password`: `long enough password`, `defaultCurrency`: `ZZZ`}",
            "/api/auth/register | {`name`: `Ana`, `email`: `not an email`, `password`: `long enough password`, `defaultCurrency`: `PEN`}",
            "/api/auth/login    | {`email`: `a\\u0000@example.com`, `password`: `long enough password`}",
            "/api/accounts      | {`name`: `a\\u0000b`, `type`: `BANK`, `currency`: `PEN`, `openingBalance`: `0`}",
            "/api/accounts      | {`name`: `A`, `type`: `BANK`, `institution`: `a\\u0000b`, `currency`: `PEN`, `openingBalance`: `0`}",
            "/api/accounts      | {`name`: `A`, `type`: `BANK`, `currency`: `a\\u0000`, `openingBalance`: `0`}",
            "/api/accounts      | {`name`: `A`, `type`: `BANK`, `currency`: `PEN`, `openingBalance`: `-1`}",
            "/api/accounts      | {`name`: `A`, `type`: `BANK`, `currency`: `PEN`, `openingBalance`: `0.00001`}",
            "/api/categories    | {`name`: `a\\u0000b`, `type`: `EXPENSE`}",
            "/api/categories    | {`name`: ` `, `type`: `EXPENSE`}"
    })
    void shouldBlameTheClientForInvalidInput(String path, String body) throws Exception {
        Client client = path.startsWith("/api/auth") ? client() : owner;
        assertProblem(400, client.post(path, body.replace('`', '"')));
    }

    @Test
    void shouldAnswerInvalidCredentialsForUnusualInput() throws Exception {
        assertProblem(401, client().post("/api/auth/login", """
                {"email": "not an email", "password": "a\\u0000%s"}
                """.formatted("ñ".repeat(60))));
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
