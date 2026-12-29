package com.flowkoin.web;

import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.service.AccountService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.util.RawValue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

class AccountApiTest extends AccountHttpTest {

    @Autowired
    private TransactionTemplate transactionTemplate;

    // ==========================================
    // CREATION AND QUERIES
    // ==========================================

    @Test
    void shouldCreateAccount() throws Exception {

        MockHttpServletResponse response = owner.post(ACCOUNTS, """
                {"name": " Visa ", "type": "CREDIT_CARD", "institution": "BCP",
                 "currency": "USD", "openingBalance": "-100.5"}
                """);

        assertEquals(201, response.getStatus());
        JsonNode created = json(response);
        String id = created.get("id").asString();
        assertEquals(ACCOUNTS + "/" + id, response.getHeader("Location"));

        // Exactly these fields: no user, no entity internals.
        assertEquals(jsonMapper.readTree("""
                {"id": "%s", "name": "Visa", "type": "CREDIT_CARD", "institution": "BCP",
                 "currency": "USD", "openingBalance": "-100.5000", "active": true,
                 "createdAt": "%s", "version": 0}
                """.formatted(id, created.get("createdAt").asString())), created);

        // The same representation once read back, including the time.
        assertEquals(created, stored(id));
    }

    @Test
    void shouldListOwnAccounts() throws Exception {

        String closed = create(owner, "Closed", "0");
        assertEquals(200, act(closed, "deactivate", 0).getStatus());

        JsonNode active = json(owner.get(ACCOUNTS));
        assertEquals(1, active.get("items").size());
        assertEquals(account, active.get("items").get(0).get("id").asString());

        JsonNode all = json(owner.get(ACCOUNTS + "?includeInactive=true"));
        assertEquals(List.of(closed, account),
                all.get("items").valueStream().map(item -> item.get("id").asString()).toList());
    }

    // JSON numbers lose digits in JavaScript, so amounts leave as strings.
    @ParameterizedTest
    @ValueSource(strings = {"\"999999999999999.9999\"", "999999999999999.9999"})
    void shouldKeepEveryDigit(String amount) throws Exception {
        MockHttpServletResponse response = createWith("openingBalance", amount);
        assertEquals(201, response.getStatus());
        JsonNode balance = json(response).get("openingBalance");
        assertTrue(balance.isString());
        assertEquals("999999999999999.9999", balance.asString());
    }

    // ==========================================
    // VALIDATION
    // ==========================================

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "openingBalance | \"0.00001\"",
            "openingBalance | 1.23456",
            "openingBalance | \"1000000000000000\"",
            "openingBalance | \"1e900000000\"",
            "openingBalance | \"abc\"",
            "openingBalance | \"NaN\"",
            "openingBalance | \"\"",
            "openingBalance | null",
            "openingBalance | true",
            "name | \"\"",
            "name | \"  \"",
            "name | null",
            "institution | \" \"",
            "type | \"SAVINGS\"",
            "type | 1",
            "type | null",
            "currency | \"pen\"",
            "currency | \"ZZZ\"",
            "currency | null"
    })
    void shouldRejectInvalidField(String field, String value) throws Exception {
        assertProblem(400, createWith(field, value));
        assertEquals(2, count("accounts"));
    }

    @Test
    void shouldRejectTextThatDoesNotFit() throws Exception {
        assertProblem(400, createWith("name", "\"" + "a".repeat(101) + "\""));
        assertProblem(400, createWith("institution", "\"" + "a".repeat(101) + "\""));
        // PostgreSQL cannot store this character.
        assertProblem(400, createWith("name", "\"a\\u0000b\""));
    }

    @Test
    void shouldExplainNegativeOpeningBalance() throws Exception {
        assertEquals("Opening balance cannot be negative for this account type",
                assertProblem(400, createWith("openingBalance", "\"-1\"")).get("detail").asString());
    }

    @Test
    void shouldNameEveryInvalidField() throws Exception {
        JsonNode problem = assertProblem(400, owner.post(ACCOUNTS, """
                {"name": "", "type": "BANK", "currency": "PEN", "openingBalance": "0.00001"}
                """));
        assertEquals(List.of("name", "openingBalance"), problem.get("errors").valueStream()
                .map(error -> error.get("field").asString()).sorted().toList());
        assertFalse(problem.toString().contains("0.00001"));
    }

    @Test
    void shouldNeverAcceptAnOwner() throws Exception {
        JsonNode problem = assertProblem(400,
                createWith("userId", "\"" + UUID.randomUUID() + "\""));
        assertEquals("userId", problem.get("errors").get(0).get("field").asString());
        assertEquals(2, count("accounts"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{", "[]", "null", "{\"name\": }", "{} {}"})
    void shouldRejectMalformedJson(String body) throws Exception {
        assertProblem(400, owner.post(ACCOUNTS, body));
        assertProblem(400, owner.put(path(account), body));
        assertProblem(400, owner.post(path(account) + "/deactivate", body));
    }

    @Test
    void shouldRejectMalformedIdentifier() throws Exception {
        assertProblem(400, owner.get(ACCOUNTS + "/not-a-uuid"));
    }

    // ==========================================
    // DETAILS
    // ==========================================

    @Test
    void shouldReplaceDetails() throws Exception {

        JsonNode updated = json(update(account, "Main", "\"BCP\"", "0"));
        assertEquals("Main", updated.get("name").asString());
        assertEquals("BCP", updated.get("institution").asString());
        assertEquals(1, updated.get("version").asInt());
        assertEquals(updated, stored(account));

        assertTrue(json(update(account, "Main", "null", "1")).get("institution").isNull());
    }

    // Forgetting the field must not clear it.
    @Test
    void shouldRequireInstitutionToBePresent() throws Exception {
        assertEquals(200, update(account, "Main", "\"BCP\"", "0").getStatus());
        JsonNode problem = assertProblem(400,
                owner.put(path(account), "{\"name\": \"Other\", \"version\": 1}"));
        assertEquals("institution", problem.get("errors").get(0).get("field").asString());
        assertEquals("BCP", stored(account).get("institution").asString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "-1", "0.5", "\"x\""})
    void shouldRejectInvalidVersion(String version) throws Exception {
        assertProblem(400, update(account, "Main", "null", version));
        assertProblem(400, owner.post(path(account) + "/deactivate",
                "{\"version\": %s}".formatted(version)));
        assertEquals("Savings", stored(account).get("name").asString());
    }

    @Test
    void shouldRejectChangeOfImmutableField() throws Exception {
        assertProblem(400, owner.put(path(account), """
                {"name": "Main", "institution": null, "version": 0, "currency": "USD"}
                """));
    }

    @Test
    void shouldRejectStaleVersion() throws Exception {
        assertEquals(200, update(account, "First", "null", "0").getStatus());

        assertStale(update(account, "Second", "null", "0"));
        assertStale(act(account, "deactivate", 0));

        JsonNode stored = stored(account);
        assertEquals("First", stored.get("name").asString());
        assertTrue(stored.get("active").asBoolean());
    }

    @Test
    void shouldAcceptOneOfTwoSimultaneousUpdates() throws Exception {
        List<Integer> statuses = inParallel(2, () -> {
            Client client = loggedIn();
            return client.put(path(account), """
                    {"name": "Renamed", "institution": null, "version": 0}
                    """).getStatus();
        });
        assertEquals(List.of(200, 409), statuses.stream().sorted().toList());
        assertEquals(1, stored(account).get("version").asInt());
    }

    // ==========================================
    // ACTIVATION
    // ==========================================

    @Test
    void shouldRepeatActivationChangesSafely() throws Exception {

        JsonNode inactive = json(act(account, "deactivate", 0));
        assertFalse(inactive.get("active").asBoolean());
        assertEquals(1, inactive.get("version").asInt());
        // A retry still carries the version it started from.
        assertEquals(inactive, json(act(account, "deactivate", 0)));

        JsonNode active = json(act(account, "reactivate", 1));
        assertTrue(active.get("active").asBoolean());
        assertEquals(2, active.get("version").asInt());
        assertEquals(active, json(act(account, "reactivate", 1)));

        assertStale(act(account, "deactivate", 0));
    }

    @Test
    void shouldNotDeactivateWithPendingTransactions() throws Exception {
        transactionService.registerExpense(ownerId, UUID.fromString(account), null,
                BigDecimal.ONE, LocalDate.now(ZONE), null,
                TransactionStatus.PENDING, null);

        assertEquals("urn:flowkoin:problem:pending-transactions",
                assertProblem(409, act(account, "deactivate", 0)).get("type").asString());
        assertTrue(stored(account).get("active").asBoolean());
    }

    // ==========================================
    // CONCURRENCY
    // ==========================================

    // Another update lands before the response is written.
    @Test
    void shouldAnswerWithTheStateItProduced() throws Exception {

        afterEachChange(() -> jdbcTemplate.update(
                "UPDATE accounts SET name = 'Overwritten', version = version + 1"));

        JsonNode updated = json(update(account, "Mine", "null", "0"));
        assertEquals("Mine", updated.get("name").asString());
        assertEquals(1, updated.get("version").asInt());

        JsonNode inactive = json(act(account, "deactivate", 2));
        assertFalse(inactive.get("active").asBoolean());
        assertEquals(3, inactive.get("version").asInt());

        assertEquals("Overwritten", stored(account).get("name").asString());
        assertEquals(4, stored(account).get("version").asInt());
    }

    private void afterEachChange(Runnable overwrite) {

        Answer<?> answer = invocation -> {
            Object result = invocation.callRealMethod();
            overwrite.run();
            return result;
        };
        AccountService service = AopTestUtils.getUltimateTargetObject(accountService);

        doAnswer(answer).when(service).updateDetails(any(), any(), any(), any(), any());
        doAnswer(answer).when(service).deactivateAccount(any(), any(), any());
    }

    @Test
    void shouldAnswerServiceUnavailableOnLockTimeout() throws Exception {
        for (Callable<MockHttpServletResponse> change
                : List.<Callable<MockHttpServletResponse>>of(
                        () -> act(account, "deactivate", 0),
                        () -> update(account, "Late", "null", "0"))) {

            MockHttpServletResponse response = whileAccountIsLocked(change);

            // The whole body: nothing about SQL, locks or tables.
            assertEquals(jsonMapper.readTree("""
                    {"status": 503, "title": "Service Unavailable",
                     "detail": "The resource is busy, try again shortly"}
                    """), assertProblem(503, response));
            assertEquals("1", response.getHeader("Retry-After"));
        }

        // Nothing was written, so the same version still works.
        assertEquals("Savings", stored(account).get("name").asString());
        assertEquals(200, update(account, "Retried", "null", "0").getStatus());
    }

    @Test
    void shouldBoundTheWaitOfRename() throws Exception {
        assertInstanceOf(PessimisticLockingFailureException.class, whileAccountIsLocked(() -> {
            try {
                return accountService.renameAccount(ownerId, UUID.fromString(account), "Late", 0L);
            } catch (PessimisticLockingFailureException exception) {
                return exception;
            }
        }));
    }

    // An operation that never gives up fails here and ends once the lock is released.
    private <T> T whileAccountIsLocked(Callable<T> operation) {
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        return transactionTemplate.execute(status -> {
            jdbcTemplate.queryForList(
                    "SELECT id FROM accounts WHERE id = ?::uuid FOR UPDATE", account);
            try {
                return executor.submit(operation).get(5, TimeUnit.SECONDS);
            } catch (Exception exception) {
                throw new AssertionError("The wait was not bounded", exception);
            } finally {
                executor.shutdown();
            }
        });
    }

    // ==========================================
    // ACCESS
    // ==========================================

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "GET  |                                                            |",
            "PUT  |                                                            | {\"name\": \"x\", \"institution\": null, \"version\": 0}",
            "POST | /deactivate                                                | {\"version\": 0}",
            "POST | /reactivate                                                | {\"version\": 0}",
            "GET  | /balance                                                   |",
            "GET  | /transactions?startDate=2026-01-01&endDate=2027-01-01      |"
    })
    void shouldHideForeignAccountsAndRequireLogin(String method, String suffix, String body)
            throws Exception {

        String tail = suffix == null ? "" : suffix;
        String missing = UUID.randomUUID().toString();

        MockHttpServletResponse foreignResponse = send(owner, method, foreign, tail, body);
        MockHttpServletResponse missingResponse = send(owner, method, missing, tail, body);

        assertEquals("Account not found",
                assertProblem(404, foreignResponse).get("detail").asString());
        assertEquals(missingResponse.getContentAsString().replace(missing, foreign),
                foreignResponse.getContentAsString());
        assertProblem(401, send(client(), method, account, tail, body));

        JsonNode untouched = json(stranger.get(path(foreign)));
        assertEquals("Foreign", untouched.get("name").asString());
        assertEquals(0, untouched.get("version").asInt());
    }

    @Test
    void shouldRequireLoginForCollection() throws Exception {
        assertProblem(401, client().get(ACCOUNTS));
        assertProblem(401, client().post(ACCOUNTS, "{}"));
    }

    @ParameterizedTest
    @CsvSource({"POST,", "PUT,/{id}", "POST,/{id}/deactivate", "POST,/{id}/reactivate"})
    void shouldRequireCsrfToken(String method, String suffix) throws Exception {
        String path = ACCOUNTS + (suffix == null ? "" : suffix.replace("{id}", account));
        assertProblem(403, mockMvc.perform(
                MockMvcRequestBuilders.request(HttpMethod.valueOf(method), path)
                        .cookie(owner.session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")).andReturn().getResponse());
    }

    // ==========================================
    // HELPERS
    // ==========================================

    private static String path(String id) {
        return ACCOUNTS + "/" + id;
    }

    private MockHttpServletResponse send(
            Client client, String method, String id, String suffix, String body) throws Exception {
        return switch (method) {
            case "GET" -> client.get(path(id) + suffix);
            case "PUT" -> client.put(path(id) + suffix, body);
            default -> client.post(path(id) + suffix, body);
        };
    }

    private MockHttpServletResponse update(
            String id, String name, String institution, String version) throws Exception {
        return owner.put(path(id), """
                {"name": "%s", "institution": %s, "version": %s}
                """.formatted(name, institution, version));
    }

    private MockHttpServletResponse act(String id, String action, int version) throws Exception {
        return owner.post(path(id) + "/" + action, "{\"version\": %d}".formatted(version));
    }

    // A valid creation request with one field replaced or added.
    private MockHttpServletResponse createWith(String field, String value) throws Exception {
        ObjectNode body = (ObjectNode)
                jsonMapper.readTree("""
                        {"name": "New", "type": "BANK", "currency": "PEN", "openingBalance": "0"}
                        """);
        body.putRawValue(field, new RawValue(value));
        return owner.post(ACCOUNTS, jsonMapper.writeValueAsString(body));
    }

    private void assertStale(MockHttpServletResponse response) throws Exception {
        assertEquals("urn:flowkoin:problem:stale-version",
                assertProblem(409, response).get("type").asString());
    }
}
