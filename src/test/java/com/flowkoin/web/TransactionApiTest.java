package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Registration, idempotency and queries. */
class TransactionApiTest extends TransactionHttpTest {

    // ==========================================
    // REGISTRATION
    // ==========================================

    @Test
    void shouldRegisterExpense() throws Exception {

        String body = with(with(movement("EXPENSE", "10.5", "CONFIRMED"),
                "categoryId", '"' + food + '"'), "description", "\"Lunch\"");
        MockHttpServletResponse response = register(TRANSACTIONS, body, key());

        assertEquals(201, response.getStatus(), response.getContentAsString());
        JsonNode created = json(response);
        String id = created.get("id").asString();
        assertEquals(path(id), response.getHeader("Location"));
        // Exactly these fields: no key, fingerprint, source or user.
        String createdAt = created.get("createdAt").asString();
        assertEquals(jsonMapper.readTree("""
                {"id": "%s", "type": "EXPENSE", "status": "CONFIRMED", "amount": "10.5000",
                 "currency": "PEN", "transactionDate": "2026-12-05", "description": "Lunch",
                 "accountId": "%s", "destinationAccountId": null, "categoryId": "%s",
                 "createdAt": "%s", "version": 0, "confirmedAt": "%s", "cancelledAt": null,
                 "cancellationReason": null, "reversedAt": null, "reversalReason": null}
                """.formatted(id, account, food, createdAt, createdAt)), created);
        // The same once read back, including the times.
        assertEquals(created, transaction(id));
        assertBalance("989.5000", account);
    }

    @Test
    void shouldRegisterIncomeAndPendingExpense() throws Exception {
        registered("INCOME", "50", "CONFIRMED");
        // Reserves nothing, so it may exceed the balance.
        JsonNode pending = transaction(registered("EXPENSE", "5000", "PENDING"));
        assertEquals("PENDING", pending.get("status").asString());
        assertTrue(pending.get("confirmedAt").isNull());
        assertBalance("1050.0000", account);
    }

    @Test
    void shouldTransferAtomically() throws Exception {

        MockHttpServletResponse response = register(TRANSFERS, transfer("400"), key());

        assertEquals(201, response.getStatus(), response.getContentAsString());
        JsonNode created = json(response);
        assertEquals(path(created.get("id").asString()), response.getHeader("Location"));
        assertEquals("TRANSFER", created.get("type").asString());
        assertEquals("CONFIRMED", created.get("status").asString());
        assertEquals(savings, created.get("destinationAccountId").asString());
        assertBalance("600.0000", account);
        assertBalance("400.0000", savings);

        assertType(409, "insufficient-funds", register(TRANSFERS, transfer("600.0001"), key()));
        assertBalance("600.0000", account);
        assertBalance("400.0000", savings);
        assertEquals(1, count("transactions"));
    }

    // ==========================================
    // VALIDATION
    // ==========================================

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "amount | \"0\"", "amount | \"-1\"", "amount | \"0.00001\"", "amount | 1.23456",
            "amount | \"1000000000000000\"", "amount | \"1e900000000\"", "amount | \"NaN\"",
            "amount | null", "amount | true",
            "accountId | null", "accountId | \"x\"",
            "transactionDate | null", "transactionDate | \"2026-02-30\"",
            "transactionDate | \"1899-12-31\"", "transactionDate | \"2101-01-01\"",
            "description | \"a\\u0000b\"",
            "userId | \"x\"", "idempotencyKey | \"x\"", "requestFingerprint | \"x\"", "source | \"MANUAL\""
    })
    void shouldRejectInvalidField(String field, String value) throws Exception {
        assertProblem(400, register(TRANSACTIONS,
                with(movement("EXPENSE", "1", "CONFIRMED"), field, value), key()));
        assertProblem(400, register(TRANSFERS, with(transfer("1"), field, value), key()));
        assertEquals(0, count("transactions"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "type | \"TRANSFER\"", "type | 0", "type | null",
            "status | \"CANCELLED\"", "status | \"REVERSED\"", "status | 1", "status | null",
            "categoryId | \"x\"", "destinationAccountId | null"
    })
    void shouldRejectInvalidMovement(String field, String value) throws Exception {
        assertProblem(400, register(TRANSACTIONS,
                with(movement("EXPENSE", "1", "CONFIRMED"), field, value), key()));
    }

    @ParameterizedTest
    @ValueSource(strings = {TRANSACTIONS, TRANSFERS})
    void shouldNameEveryInvalidField(String path) throws Exception {

        String body = path.equals(TRANSFERS) ? transfer("0") : movement("EXPENSE", "0", "CONFIRMED");
        JsonNode problem = assertProblem(400, register(path,
                with(body, "transactionDate", "\"1899-12-31\""), "short"));

        assertEquals(List.of("amount", "idempotencyKey", "transactionDate"),
                problem.get("errors").valueStream()
                        .map(error -> error.get("field").asString()).sorted().toList());
        assertFalse(problem.toString().contains("1899"));
    }

    @Test
    void shouldLimitDescription() throws Exception {
        String body = movement("EXPENSE", "1", "CONFIRMED");
        assertEquals(201, register(TRANSACTIONS,
                with(body, "description", '"' + "a".repeat(500) + '"'), key()).getStatus());
        assertProblem(400, register(TRANSACTIONS,
                with(body, "description", '"' + "a".repeat(501) + '"'), key()));
    }

    // The message is written for the client, unlike that of a programming error.
    @Test
    void shouldExplainImpossibleOperations() throws Exception {

        String dollars = json(owner.post(ACCOUNTS, """
                {"name": "Dollars", "type": "BANK", "currency": "USD", "openingBalance": "0"}
                """)).get("id").asString();
        String salary = createCategory(owner, "Salary", "INCOME");

        assertDetail("Cross-currency transfers are not supported", register(TRANSFERS,
                with(transfer("1"), "destinationAccountId", '"' + dollars + '"'), key()));
        assertDetail("Origin and destination must be different", register(TRANSFERS,
                with(transfer("1"), "destinationAccountId", '"' + account + '"'), key()));
        assertDetail("Category and transaction types must match", register(TRANSACTIONS,
                with(movement("EXPENSE", "1", "CONFIRMED"), "categoryId", '"' + salary + '"'), key()));
        assertEquals(0, count("transactions"));
    }

    @Test
    void shouldRejectInactiveAccounts() throws Exception {
        assertEquals(200, owner.post(ACCOUNTS + "/" + savings + "/deactivate", "{\"version\": 0}").getStatus());
        assertType(409, "inactive-account", register(TRANSFERS, transfer("1"), key()));
        assertType(409, "inactive-account", register(TRANSACTIONS,
                with(movement("INCOME", "1", "CONFIRMED"), "accountId", '"' + savings + '"'), key()));
    }

    // ==========================================
    // IDEMPOTENCY KEY
    // ==========================================

    @ParameterizedTest
    @ValueSource(strings = {TRANSACTIONS, TRANSFERS})
    void shouldRequireOneValidKey(String path) throws Exception {

        String body = path.equals(TRANSFERS) ? transfer("1") : movement("EXPENSE", "1", "CONFIRMED");
        String key = key();

        assertProblem(400, register(path, body));
        for (String invalid : List.of("", " ", "short", "a".repeat(15), "a".repeat(101),
                '"' + key + '"', "spaces are not allowed", "ñ".repeat(20), key + "," + key)) {
            assertProblem(400, register(path, body, invalid));
        }
        // Twice, even if both are equal: proxies may disagree on which one counts.
        assertProblem(400, register(path, body, key, key));
        assertProblem(400, register(path, body, key, key()));
        assertEquals(0, count("transactions"));

        assertEquals(201, register(path, body, "a".repeat(16)).getStatus());
        assertEquals(201, register(path, body, "A_-9".repeat(25)).getStatus());
    }

    @Test
    void shouldReplayRequest() throws Exception {

        String key = key();
        JsonNode created = json(register(TRANSACTIONS, movement("EXPENSE", "10", "CONFIRMED"), key));

        // The same amount written differently is the same request.
        MockHttpServletResponse replay =
                register(TRANSACTIONS, movement("EXPENSE", "10.00", "CONFIRMED"), key);
        assertEquals(200, replay.getStatus());
        assertNull(replay.getHeader("Location"));
        assertEquals(created, json(replay));

        String transferKey = key();
        JsonNode moved = json(register(TRANSFERS, transfer("5"), transferKey));
        MockHttpServletResponse movedAgain = register(TRANSFERS, transfer("5"), transferKey);
        assertEquals(200, movedAgain.getStatus());
        assertEquals(moved, json(movedAgain));
        assertEquals(2, count("transactions"));
    }

    // Not a stored copy of the first response, and no later rule can fail it.
    @Test
    void shouldReplayWithCurrentState() throws Exception {

        String key = key();
        String body = movement("EXPENSE", "10", "CONFIRMED");
        String id = json(register(TRANSACTIONS, body, key)).get("id").asString();
        assertEquals(200, categorize(id, food, 0).getStatus());
        assertEquals(200, close(id, "reverse", "Mistake").getStatus());
        assertEquals(200, owner.post(ACCOUNTS + "/" + account + "/deactivate", "{\"version\": 0}").getStatus());

        MockHttpServletResponse replay = register(TRANSACTIONS, body, key);
        assertEquals(200, replay.getStatus());
        assertEquals("REVERSED", json(replay).get("status").asString());
        assertEquals("Mistake", json(replay).get("reversalReason").asString());
        assertEquals(transaction(id), json(replay));
    }

    @Test
    void shouldRejectKeyOfDifferentRequest() throws Exception {

        String key = key();
        String body = movement("EXPENSE", "10", "CONFIRMED");
        assertEquals(201, register(TRANSACTIONS, body, key).getStatus());

        for (String other : List.of(
                movement("EXPENSE", "11", "CONFIRMED"),
                movement("EXPENSE", "10", "PENDING"),
                movement("INCOME", "10", "CONFIRMED"),
                with(body, "accountId", '"' + savings + '"'),
                with(body, "categoryId", '"' + food + '"'),
                with(body, "description", "\"Other\""),
                with(body, "transactionDate", "\"2026-12-06\""))) {
            assertType(422, "idempotency-conflict", register(TRANSACTIONS, other, key));
        }
        MockHttpServletResponse conflict = register(TRANSFERS, transfer("10"), key);
        assertType(422, "idempotency-conflict", conflict);
        // Neither the key nor the original request is repeated.
        assertFalse(conflict.getContentAsString().contains(key));

        String transferKey = key();
        assertEquals(201, register(TRANSFERS, transfer("10"), transferKey).getStatus());
        assertType(422, "idempotency-conflict", register(TRANSACTIONS, body, transferKey));
        assertEquals(2, count("transactions"));
    }

    @Test
    void shouldScopeKeyToUser() throws Exception {
        String key = key();
        String body = movement("INCOME", "10", "CONFIRMED");
        JsonNode mine = json(register(TRANSACTIONS, body, key));
        MockHttpServletResponse theirs = stranger.write(HttpMethod.POST, TRANSACTIONS,
                with(body, "accountId", '"' + foreign + '"'), key);
        assertEquals(201, theirs.getStatus());
        assertNotEquals(mine.get("id"), json(theirs).get("id"));
    }

    @Test
    void shouldNotUseUpKeyOfFailedRequest() throws Exception {
        String key = key();
        String body = movement("EXPENSE", "1200", "CONFIRMED");
        assertType(409, "insufficient-funds", register(TRANSACTIONS, body, key));
        registered("INCOME", "200", "CONFIRMED");
        assertEquals(201, register(TRANSACTIONS, body, key).getStatus());
        assertBalance("0.0000", account);
    }

    // ==========================================
    // CONCURRENCY
    // ==========================================

    @ParameterizedTest
    @ValueSource(strings = {TRANSACTIONS, TRANSFERS})
    void shouldRegisterOnceUnderLoad(String path) throws Exception {

        String key = key();
        String body = path.equals(TRANSFERS) ? transfer("10") : movement("EXPENSE", "10", "CONFIRMED");
        Queue<String> ids = new ConcurrentLinkedQueue<>();

        List<Integer> statuses = inParallel(6, () -> {
            MockHttpServletResponse response = register(path, body, key);
            ids.add(json(response).get("id").asString());
            return response.getStatus();
        });

        assertEquals(List.of(200, 200, 200, 200, 200, 201), statuses.stream().sorted().toList());
        assertEquals(1, Set.copyOf(ids).size());
        assertEquals(1, count("transactions"));
        assertBalance("990.0000", account);
    }

    @Test
    void shouldAcceptOneOfConflictingRequestsUnderLoad() throws Exception {
        String key = key();
        Queue<String> amounts = new ConcurrentLinkedQueue<>(List.of("1", "2", "3", "4"));
        List<Integer> statuses = inParallel(4, () -> register(TRANSACTIONS,
                movement("EXPENSE", amounts.remove(), "CONFIRMED"), key).getStatus());
        assertEquals(List.of(201, 422, 422, 422), statuses.stream().sorted().toList());
        assertEquals(1, count("transactions"));
    }

    @Test
    void shouldNotOverspendUnderLoad() throws Exception {
        Queue<String> paths = new ConcurrentLinkedQueue<>(List.of(
                TRANSACTIONS, TRANSFERS, TRANSACTIONS, TRANSFERS, TRANSACTIONS, TRANSFERS));
        List<Integer> statuses = inParallel(6, () -> {
            String path = paths.remove();
            return register(path, path.equals(TRANSFERS) ? transfer("300")
                    : movement("EXPENSE", "300", "CONFIRMED"), key()).getStatus();
        });
        assertEquals(List.of(201, 201, 201, 409, 409, 409), statuses.stream().sorted().toList());
        assertBalance("100.0000", account);
    }

    @Test
    void shouldAnswerServiceUnavailableOnLockTimeout() throws Exception {

        for (String path : List.of(TRANSACTIONS, TRANSFERS)) {
            String key = key();
            String body = path.equals(TRANSFERS) ? transfer("1") : movement("EXPENSE", "1", "CONFIRMED");
            assertBusy(whileOpen(() -> jdbcTemplate.queryForList(
                    "SELECT id FROM accounts WHERE id = ?::uuid FOR UPDATE", account),
                    () -> register(path, body, key)));
            // The key was not used up.
            assertEquals(201, register(path, body, key).getStatus());
        }
    }

    // ==========================================
    // QUERIES
    // ==========================================

    @Test
    void shouldPageOwnHistory() throws Exception {

        Set<String> expected = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            expected.add(registered("EXPENSE", "1", "CONFIRMED"));
        }
        expected.add(json(register(TRANSFERS, transfer("1"), key())).get("id").asString());
        // Equal dates and times leave the identifier as the only difference.
        jdbcTemplate.update("UPDATE transactions SET created_at = NOW()");
        assertEquals(201, stranger.write(HttpMethod.POST, TRANSACTIONS, with(
                movement("INCOME", "1", "CONFIRMED"), "accountId", '"' + foreign + '"'), key()).getStatus());

        List<String> seen = Stream.of(0, 1, 2).flatMap(page -> {
            try {
                JsonNode body = json(owner.get(TRANSACTIONS
                        + "?startDate=2026-12-05&endDate=2026-12-06&size=2&page=" + page));
                assertEquals(5, body.get("totalElements").asInt());
                assertEquals(3, body.get("totalPages").asInt());
                return body.get("items").valueStream().map(item -> item.get("id").asString());
            } catch (Exception exception) {
                throw new AssertionError(exception);
            }
        }).toList();
        assertEquals(5, seen.size());
        assertEquals(expected, Set.copyOf(seen));
        assertEquals(seen.stream().sorted().toList(), seen);

        // The end date is exclusive.
        assertEquals(0, json(owner.get(TRANSACTIONS + "?startDate=2026-12-04&endDate=2026-12-05"))
                .get("totalElements").asInt());
    }

    // Another transaction commits after the page is read and before it is counted.
    @Test
    void shouldCountTheSameSnapshotAsThePage() throws Exception {
        for (String path : List.of(TRANSACTIONS, ACCOUNTS + "/" + account + "/transactions")) {
            jdbcTemplate.update("DELETE FROM transactions");
            registered("INCOME", "1", "CONFIRMED");
            registered("INCOME", "1", "CONFIRMED");
            String page = path + "?startDate=2026-12-01&endDate=2027-01-01&size=1";

            BeforeCount.run(() -> registered("INCOME", "1", "CONFIRMED"));
            assertEquals(2, json(owner.get(page)).get("totalElements").asInt());
            assertEquals(3, json(owner.get(page)).get("totalElements").asInt());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "?startDate=2026-01-01", "?startDate=2026-01-02&endDate=2026-01-02",
            "?startDate=2026-01-01&endDate=2027-01-01&page=-1",
            "?startDate=2026-01-01&endDate=2027-01-01&page=10001",
            "?startDate=2026-01-01&endDate=2027-01-01&size=101",
            "?startDate=1899-01-01&endDate=2027-01-01"
    })
    void shouldRejectInvalidHistoryRequest(String query) throws Exception {
        assertProblem(400, owner.get(TRANSACTIONS + query));
    }

    // Each request also checks the user behind the session, with one statement.
    @Test
    void shouldNotRunExtraQueries() throws Exception {
        String id = null;
        for (int i = 0; i < 3; i++) {
            id = registered("EXPENSE", "1", "PENDING");
        }
        String last = id;
        assertEquals(2, statements(() -> owner.get(path(last))));
        assertEquals(2, statements(() -> owner.get(
                TRANSACTIONS + "?startDate=2026-12-01&endDate=2027-01-01")));
        // Transaction, new category and update.
        assertEquals(4, statements(() -> categorize(last, food, 0)));
    }

    // ==========================================
    // ACCESS
    // ==========================================

    @Test
    void shouldTreatForeignResourcesAsMissing() throws Exception {

        String foreignCategory = createCategory(stranger, "Secret", "EXPENSE");
        String body = movement("EXPENSE", "1", "CONFIRMED");

        for (String id : List.of(foreign, UUID.randomUUID().toString())) {
            assertNotFound("Account not found",
                    register(TRANSACTIONS, with(body, "accountId", '"' + id + '"'), key()));
            assertNotFound("Account not found",
                    register(TRANSFERS, with(transfer("1"), "accountId", '"' + id + '"'), key()));
            assertNotFound("Account not found",
                    register(TRANSFERS, with(transfer("1"), "destinationAccountId", '"' + id + '"'), key()));
        }
        for (String id : List.of(foreignCategory, UUID.randomUUID().toString())) {
            assertNotFound("Category not found",
                    register(TRANSACTIONS, with(body, "categoryId", '"' + id + '"'), key()));
        }
        assertEquals(0, count("transactions"));
        assertEquals("1000.0000",
                json(stranger.get(ACCOUNTS + "/" + foreign + "/balance")).get("amount").asString());
    }

    @ParameterizedTest
    @ValueSource(strings = {TRANSACTIONS, TRANSFERS})
    void shouldRequireLoginAndCsrfToken(String path) throws Exception {
        String body = path.equals(TRANSFERS) ? transfer("1") : movement("EXPENSE", "1", "CONFIRMED");
        assertProblem(401, client().write(HttpMethod.POST, path, body, key()));
        assertProblem(403, mockMvc.perform(MockMvcRequestBuilders.post(path)
                .cookie(owner.session)
                .header("Idempotency-Key", key())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn().getResponse());
        assertProblem(401, client().get(TRANSACTIONS + "?startDate=2026-01-01&endDate=2027-01-01"));
        assertEquals(0, count("transactions"));
    }

    private void assertNotFound(String detail, MockHttpServletResponse response) throws Exception {
        assertEquals(detail, assertProblem(404, response).get("detail").asString());
    }

    private void assertDetail(String detail, MockHttpServletResponse response) throws Exception {
        assertEquals(detail, assertProblem(400, response).get("detail").asString());
    }
}
