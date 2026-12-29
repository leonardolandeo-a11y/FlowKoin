package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.Answer;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import com.flowkoin.service.TransactionLifecycleService;
import com.flowkoin.service.TransactionService;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/** Confirmation, cancellation, reversal and recategorization. */
class TransactionLifecycleApiTest extends TransactionHttpTest {

    // ==========================================
    // TRANSITIONS
    // ==========================================

    @Test
    void shouldConfirmAndReverse() throws Exception {

        String id = registered("EXPENSE", "100", "PENDING");
        assertBalance("1000.0000", account);

        JsonNode confirmed = json(confirm(id));
        assertEquals("CONFIRMED", confirmed.get("status").asString());
        assertEquals(1, confirmed.get("version").asInt());
        assertEquals(confirmed, transaction(id));
        assertBalance("900.0000", account);
        // Repeating it changes nothing, not even the time.
        assertEquals(confirmed, json(confirm(id)));

        JsonNode reversed = json(close(id, "reverse", " Mistake "));
        assertEquals("REVERSED", reversed.get("status").asString());
        assertEquals("Mistake", reversed.get("reversalReason").asString());
        assertEquals(confirmed.get("confirmedAt"), reversed.get("confirmedAt"));
        assertEquals(reversed, transaction(id));
        assertBalance("1000.0000", account);
        assertEquals(reversed, json(close(id, "reverse", "Mistake")));

        assertType(409, "invalid-transition", close(id, "reverse", "Another reason"));
        assertType(409, "invalid-transition", confirm(id));
        assertType(409, "invalid-transition", close(id, "cancel", "Mistake"));
        assertEquals(reversed, transaction(id));
    }

    @Test
    void shouldCancelPending() throws Exception {

        String id = registered("EXPENSE", "100", "PENDING");
        JsonNode cancelled = json(close(id, "cancel", "Not needed"));
        assertEquals("CANCELLED", cancelled.get("status").asString());
        assertEquals("Not needed", cancelled.get("cancellationReason").asString());
        assertEquals(cancelled, transaction(id));
        assertEquals(cancelled, json(close(id, "cancel", "Not needed")));

        assertType(409, "invalid-transition", confirm(id));
        assertType(409, "invalid-transition", close(id, "reverse", "Not needed"));
        assertType(409, "invalid-transition",
                close(registered("EXPENSE", "1", "CONFIRMED"), "cancel", "Too late"));
    }

    @Test
    void shouldRestoreBothBalancesAfterReversingTransfer() throws Exception {
        String id = json(register(TRANSFERS, transfer("400"), key())).get("id").asString();
        // Already spent there: a correction may leave a negative balance.
        assertEquals(201, register(TRANSACTIONS, with(movement("EXPENSE", "150", "CONFIRMED"),
                "accountId", '"' + savings + '"'), key()).getStatus());
        assertEquals(200, close(id, "reverse", "Wrong account").getStatus());
        assertBalance("1000.0000", account);
        assertBalance("-150.0000", savings);
    }

    @Test
    void shouldApplySpendingRulesOnConfirmation() throws Exception {

        String tooMuch = registered("EXPENSE", "1000.0001", "PENDING");
        MockHttpServletResponse response = confirm(tooMuch);
        assertType(409, "insufficient-funds", response);
        assertFalse(response.getContentAsString().contains("1000"), "amounts are not repeated");
        assertEquals("PENDING", transaction(tooMuch).get("status").asString());

        // An account with pending transactions cannot be deactivated through the API.
        jdbcTemplate.update("UPDATE accounts SET is_active = FALSE WHERE id = ?::uuid", account);
        assertType(409, "inactive-account", confirm(tooMuch));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{", "", "null", "{\"reason\": null}", "{\"reason\": \" \"}",
            "{\"reason\": 1.5e}", "{\"reason\": \"a\\u0000b\"}", "{\"reason\": \"x\", \"version\": 0}"})
    void shouldRejectInvalidReason(String body) throws Exception {
        String id = registered("EXPENSE", "1", "PENDING");
        assertProblem(400, owner.post(path(id) + "/cancel", body));
        assertProblem(400, owner.post(path(id) + "/reverse", body));
        assertProblem(400, close(id, "cancel", "a".repeat(501)));
        assertEquals("PENDING", transaction(id).get("status").asString());
    }

    // ==========================================
    // BILL PAYMENTS
    // ==========================================

    // The services only create confirmed payments, but the schema allows these.
    @Test
    void shouldExplainBillConflictsOnConfirmation() throws Exception {

        UUID bill = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO bills (id, user_id, name, total_amount, currency, due_date, created_at, version)
                VALUES (?, ?, 'Rent', 50, 'PEN', DATE '2026-12-31', NOW(), 0)
                """, bill, ownerId);
        String payment = registered("EXPENSE", "60", "PENDING");
        jdbcTemplate.update("""
                INSERT INTO bill_payments (id, user_id, bill_id, transaction_id, currency)
                VALUES (gen_random_uuid(), ?, ?, ?::uuid, 'PEN')
                """, ownerId, bill, payment);

        MockHttpServletResponse overpaid = confirm(payment);
        assertType(409, "bill-overpayment", overpaid);
        assertEquals("The amount exceeds what remains to be paid", json(overpaid).get("detail").asString());

        jdbcTemplate.update("""
                UPDATE bills SET cancelled_at = NOW(), cancellation_reason = 'Moved' WHERE id = ?
                """, bill);
        assertType(409, "cancelled-bill", confirm(payment));

        assertEquals("PENDING", transaction(payment).get("status").asString());
        assertBalance("1000.0000", account);
        // It can still be discarded.
        assertEquals(200, close(payment, "cancel", "Bill cancelled").getStatus());
    }

    // ==========================================
    // RECATEGORIZATION
    // ==========================================

    @Test
    void shouldChangeCategory() throws Exception {

        String id = registered("EXPENSE", "1", "CONFIRMED");
        JsonNode changed = json(categorize(id, food, 0));
        assertEquals(food, changed.get("categoryId").asString());
        assertEquals(1, changed.get("version").asInt());
        assertEquals(changed, transaction(id));

        // Requesting the current category is a no-op for any version.
        assertEquals(changed, json(categorize(id, food, 0)));
        assertStale(categorize(id, null, 0));

        JsonNode removed = json(categorize(id, null, 1));
        assertTrue(removed.get("categoryId").isNull());
        assertEquals(2, removed.get("version").asInt());
    }

    @Test
    void shouldRejectImpossibleCategory() throws Exception {

        String id = registered("EXPENSE", "1", "CONFIRMED");
        String salary = createCategory(owner, "Salary", "INCOME");
        String hidden = createCategory(stranger, "Secret", "EXPENSE");
        assertEquals("Category and transaction types must match",
                assertProblem(400, categorize(id, salary, 0)).get("detail").asString());
        for (String missing : List.of(hidden, UUID.randomUUID().toString())) {
            assertEquals("Category not found",
                    assertProblem(404, categorize(id, missing, 0)).get("detail").asString());
        }

        String transfer = json(register(TRANSFERS, transfer("1"), key())).get("id").asString();
        assertEquals("Transfers cannot have a category",
                assertProblem(400, categorize(transfer, food, 0)).get("detail").asString());

        assertEquals(200, close(id, "reverse", "Mistake").getStatus());
        assertType(409, "invalid-transition", categorize(id, food, 1));

        // Forgetting the field must not remove the category.
        for (String body : List.of("{\"version\": 1}", "{\"categoryId\": null}",
                "{\"categoryId\": \"x\", \"version\": 1}", "{\"categoryId\": null, \"version\": -1}")) {
            assertProblem(400, owner.put(path(id) + "/category", body));
        }
    }

    // ==========================================
    // CONCURRENCY
    // ==========================================

    @Test
    void shouldLetConfirmOrCancelWin() throws Exception {
        String id = registered("EXPENSE", "100", "PENDING");
        Queue<String> actions = new ConcurrentLinkedQueue<>(List.of("confirm", "cancel"));
        List<Integer> statuses = inParallel(2, () -> (actions.remove().equals("confirm")
                ? confirm(id) : close(id, "cancel", "x")).getStatus());
        assertEquals(List.of(200, 409), statuses.stream().sorted().toList());
        assertBalance(transaction(id).get("status").asString().equals("CONFIRMED")
                ? "900.0000" : "1000.0000", account);
    }

    @Test
    void shouldReverseOnceUnderLoad() throws Exception {
        String id = registered("EXPENSE", "100", "CONFIRMED");
        assertEquals(List.of(200, 200, 200, 200),
                inParallel(4, () -> close(id, "reverse", "Mistake").getStatus()));
        assertEquals(1, transaction(id).get("version").asInt());
        assertBalance("1000.0000", account);
    }

    // Another update lands before the response is written.
    @Test
    void shouldAnswerWithTheStateItProduced() throws Exception {

        String id = registered("EXPENSE", "1", "PENDING");
        Answer<?> answer = invocation -> {
            Object result = invocation.callRealMethod();
            jdbcTemplate.update("UPDATE transactions SET version = version + 10");
            return result;
        };
        TransactionLifecycleService lifecycle = AopTestUtils.getUltimateTargetObject(lifecycleService);
        TransactionService service = AopTestUtils.getUltimateTargetObject(transactionService);
        doAnswer(answer).when(lifecycle).confirmTransaction(any(), any());
        doAnswer(answer).when(lifecycle).reverseTransaction(any(), any(), any());
        doAnswer(answer).when(service).changeCategory(any(), any(), any(), any());
        doAnswer(answer).when(service)
                .registerExpense(any(), any(), any(), any(), any(), any(), any(), any());

        assertEquals(1, json(confirm(id)).get("version").asInt());
        assertEquals(12, json(categorize(id, food, 11)).get("version").asInt());
        assertEquals(23, json(close(id, "reverse", "x")).get("version").asInt());
        assertEquals(0, json(register(TRANSACTIONS,
                movement("EXPENSE", "1", "CONFIRMED"), key())).get("version").asInt());
    }

    @Test
    void shouldAnswerServiceUnavailableOnLockTimeout() throws Exception {

        String pending = registered("EXPENSE", "1", "PENDING");
        String confirmed = registered("EXPENSE", "1", "CONFIRMED");

        for (Callable<MockHttpServletResponse> change
                : List.<Callable<MockHttpServletResponse>>of(
                        () -> confirm(pending),
                        () -> close(pending, "cancel", "x"),
                        () -> close(confirmed, "reverse", "x"),
                        () -> categorize(confirmed, food, 0))) {
            assertBusy(whileOpen(() -> jdbcTemplate.queryForList(
                    "SELECT id FROM transactions FOR UPDATE"), change));
        }

        assertEquals("PENDING", transaction(pending).get("status").asString());
        assertEquals(200, categorize(confirmed, food, 0).getStatus());
    }

    // ==========================================
    // ACCESS
    // ==========================================

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "GET  |           |",
            "POST | /confirm  | {}",
            "POST | /cancel   | {\"reason\": \"x\"}",
            "POST | /reverse  | {\"reason\": \"x\"}",
            "PUT  | /category | {\"categoryId\": null, \"version\": 0}"
    })
    void shouldProtectTransactions(String method, String suffix, String body) throws Exception {

        String tail = suffix == null ? "" : suffix;
        String content = body == null ? "" : body;
        String hidden = json(stranger.write(HttpMethod.POST, TRANSACTIONS, with(
                movement("EXPENSE", "1", "PENDING"), "accountId", '"' + foreign + '"'), key()))
                .get("id").asString();
        String missing = UUID.randomUUID().toString();

        MockHttpServletResponse foreignResponse = send(owner, method, path(hidden) + tail, content);
        MockHttpServletResponse missingResponse = send(owner, method, path(missing) + tail, content);
        assertEquals("Transaction not found",
                assertProblem(404, foreignResponse).get("detail").asString());
        assertEquals(missingResponse.getContentAsString().replace(missing, hidden),
                foreignResponse.getContentAsString());

        assertProblem(401, send(client(), method, path(hidden) + tail, content));
        assertProblem(400, send(owner, method, path("not-a-uuid") + tail, content));
        if (!method.equals("GET")) {
            assertProblem(403, mockMvc.perform(MockMvcRequestBuilders
                    .request(HttpMethod.valueOf(method), path(hidden) + tail)
                    .cookie(stranger.session)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(content)).andReturn().getResponse());
        }

        JsonNode untouched = json(stranger.get(path(hidden)));
        assertEquals("PENDING", untouched.get("status").asString());
        assertEquals(0, untouched.get("version").asInt());
    }
}
