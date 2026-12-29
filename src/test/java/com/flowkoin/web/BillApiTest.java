package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.stubbing.Answer;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.AopTestUtils;
import com.flowkoin.service.BillService;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/** Bills, their amounts and their changes. */
class BillApiTest extends BillHttpTest {

    // ==========================================
    // CREATION AND QUERIES
    // ==========================================

    @Test
    void shouldCreateBill() throws Exception {

        MockHttpServletResponse response = owner.post(BILLS, """
                {"name": " Water ", "description": "December", "totalAmount": "80.5", "currency": "USD",
                 "dueDate": "2026-12-31"}
                """);

        assertEquals(201, response.getStatus(), response.getContentAsString());
        JsonNode created = json(response);
        String id = created.get("id").asString();
        assertEquals(bill(id), response.getHeader("Location"));
        assertEquals(jsonMapper.readTree("""
                {"id": "%s", "name": "Water", "description": "December", "totalAmount": "80.5000",
                 "currency": "USD", "dueDate": "2026-12-31", "createdAt": "%s", "cancelledAt": null,
                 "cancellationReason": null, "version": 0}
                """.formatted(id, created.get("createdAt").asString())), created);
        // The same once read back, including the time.
        assertEquals(created, json(owner.get(bill(id))));
    }

    // There is no key: a client must list the bills before trying again.
    @Test
    void shouldCreateAnotherBillWhenRepeated() throws Exception {
        assertNotEquals(bill, createBill(owner, "Rent", "100", null));
        assertEquals(2, count("bills"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "name | null", "name | \" \"", "description | \"a\\u0000b\"", "currency | \"ZZZ\"",
            "totalAmount | \"0\"", "totalAmount | \"-1\"", "totalAmount | \"0.00001\"", "totalAmount | null",
            "dueDate | \"2026-02-30\"", "dueDate | 20000", "dueDate | \"1899-12-31\"", "userId | \"x\"",
            "cancelledAt | null", "outstandingAmount | \"1\""
    })
    void shouldRejectInvalidBill(String field, String value) throws Exception {
        assertProblem(400, owner.post(BILLS, with(
                "{\"name\": \"A\", \"totalAmount\": \"1\", \"currency\": \"PEN\"}", field, value)));
        assertEquals(1, count("bills"));
    }

    @Test
    void shouldListOwnBills() throws Exception {

        Set<String> expected = new HashSet<>(Set.of(bill));
        for (int i = 0; i < 4; i++) {
            expected.add(createBill(owner, "Bill " + i, "1", null));
        }
        // Equal times leave the identifier as the only difference.
        jdbcTemplate.update("UPDATE bills SET created_at = NOW()");
        createBill(stranger, "Secret", "1", null);
        assertEquals(200, cancel("Mistake", 0).getStatus());

        List<String> seen = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            JsonNode body = json(owner.get(BILLS + "?size=2&page=" + page));
            assertEquals(5, body.get("totalElements").asInt());
            body.get("items").forEach(item -> seen.add(item.get("id").asString()));
        }
        assertEquals(expected, Set.copyOf(seen));
        assertEquals(seen.stream().sorted().toList(), seen);

        for (String path : List.of(BILLS, BILLS + "/overdue", payments(bill))) {
            for (String query : List.of("?page=-1", "?page=10001", "?size=0", "?size=101", "?size=x")) {
                assertProblem(400, owner.get(path + query));
            }
        }
    }

    @Test
    void shouldCountTheSameSnapshotAsThePage() throws Exception {

        createBill(owner, "Second", "1", null);
        BeforeCount.run(() -> createBill(owner, "Third", "1", null));
        assertEquals(2, json(owner.get(BILLS + "?size=1")).get("totalElements").asInt());

        jdbcTemplate.update("UPDATE bills SET due_date = DATE '2026-01-01'");
        BeforeCount.run(() -> createBill(owner, "Fourth", "1", today().minusDays(1)));
        assertEquals(3, json(owner.get(BILLS + "/overdue?size=1")).get("totalElements").asInt());

        paid("1", PAID_ON);
        paid("1", PAID_ON);
        BeforeCount.run(() -> paid("1", PAID_ON));
        assertEquals(2, json(owner.get(payments(bill) + "?size=1")).get("totalElements").asInt());
    }

    @Test
    void shouldListOverdueBills() throws Exception {

        String older = createBill(owner, "Older", "10", today().minusDays(2));
        String yesterday = createBill(owner, "Yesterday", "10", today().minusDays(1));
        createBill(owner, "Today", "10", today());
        createBill(stranger, "Secret", "10", today().minusDays(1));
        assertEquals(List.of(older, yesterday), overdue());

        // A payment dated tomorrow leaves nothing to pay, but it is still owed.
        bill = older;
        JsonNode future = paid("10", today().plusDays(1));
        assertAmounts("10.0000", "0.0000");
        assertEquals(List.of(older, yesterday), overdue());

        assertEquals(200, reverse(future).getStatus());
        paid("10", today());
        assertEquals(List.of(yesterday), overdue());

        bill = yesterday;
        assertEquals(200, cancel("Mistake", 0).getStatus());
        assertEquals(List.of(), overdue());
    }

    private List<String> overdue() throws Exception {
        return json(owner.get(BILLS + "/overdue")).get("items").valueStream()
                .map(item -> item.get("id").asString()).toList();
    }

    // ==========================================
    // AMOUNTS
    // ==========================================

    @Test
    void shouldSeparateOutstandingFromPayable() throws Exception {

        assertEquals(jsonMapper.readTree("""
                {"billId": "%s", "date": "%s", "currency": "PEN", "totalAmount": "100.0000",
                 "outstandingAmount": "100.0000", "payableAmount": "100.0000"}
                """.formatted(bill, today())), json(owner.get(bill(bill) + "/amounts")));

        // Today is the one of the configured calendar.
        JsonNode present = paid("30", today());
        assertAmounts("70.0000", "70.0000");
        JsonNode future = paid("60", today().plusDays(1));
        assertAmounts("70.0000", "10.0000");
        assertType(409, "bill-overpayment", pay("10.0001", PAID_ON));

        assertEquals(200, reverse(future).getStatus());
        assertAmounts("70.0000", "70.0000");
        assertEquals(200, reverse(present).getStatus());
        assertAmounts("100.0000", "100.0000");

        assertEquals(200, changeTotal("40", 0).getStatus());
        assertAmounts("40.0000", "40.0000");
        assertEquals(200, cancel("Mistake", 1).getStatus());
        assertAmounts("0.0000", "0.0000");
    }

    // A payment commits between the queries.
    @Test
    void shouldReadBothAmountsFromOneSnapshot() throws Exception {
        BeforeCount.run("SUM(t.amount)", () -> paid("30", PAID_ON));
        assertAmounts("100.0000", "100.0000");
        assertAmounts("70.0000", "70.0000");
    }

    // ==========================================
    // CHANGES
    // ==========================================

    @Test
    void shouldUpdateDetails() throws Exception {

        JsonNode updated = json(owner.put(bill(bill), """
                {"name": " House ", "description": "New", "dueDate": "2027-01-31", "version": 0}
                """));
        assertEquals("House", updated.get("name").asString());
        assertEquals("2027-01-31", updated.get("dueDate").asString());
        assertEquals(1, updated.get("version").asInt());
        assertEquals(updated, json(owner.get(bill(bill))));

        assertStale(update("Late", 0));
        JsonNode cleared = json(update("House", 1));
        assertTrue(cleared.get("description").isNull());
        assertTrue(cleared.get("dueDate").isNull());

        assertEquals(200, cancel("Mistake", 2).getStatus());
        assertType(409, "cancelled-bill", update("Late", 3));
    }

    @Test
    void shouldChangeTotal() throws Exception {

        JsonNode payment = paid("60", today().plusDays(1));

        MockHttpServletResponse low = changeTotal("59.9999", 0);
        assertType(409, "total-below-paid", low);
        assertFalse(low.getContentAsString().contains("60"), "amounts are not repeated");

        JsonNode changed = json(changeTotal("60", 0));
        assertEquals("60.0000", changed.get("totalAmount").asString());
        assertEquals(1, changed.get("version").asInt());
        assertEquals(changed, json(owner.get(bill(bill))));
        // The current total is a no-op for any version; another one is not.
        assertEquals(changed, json(changeTotal("60.00", 0)));
        assertStale(changeTotal("70", 0));

        assertEquals(200, reverse(payment).getStatus());
        assertEquals(200, changeTotal("1", 1).getStatus());
        assertEquals(200, cancel("Mistake", 2).getStatus());
        assertType(409, "cancelled-bill", changeTotal("2", 3));
    }

    @Test
    void shouldCancel() throws Exception {

        JsonNode payment = paid("60", PAID_ON);
        assertType(409, "confirmed-payments", cancel("Mistake", 0));
        assertEquals(200, reverse(payment).getStatus());
        assertStale(cancel("Mistake", 5));

        JsonNode cancelled = json(cancel(" Mistake ", 0));
        assertEquals("Mistake", cancelled.get("cancellationReason").asString());
        assertFalse(cancelled.get("cancelledAt").isNull());
        assertEquals(cancelled, json(owner.get(bill(bill))));
        // Repeating it changes nothing, not even the time.
        assertEquals(cancelled, json(cancel("Mistake", 0)));

        MockHttpServletResponse other = cancel("Another reason", 1);
        assertType(409, "cancelled-bill", other);
        assertEquals("Bill was already cancelled with a different reason",
                json(other).get("detail").asString());
        assertType(409, "cancelled-bill", pay("1", PAID_ON));
    }

    // Another update lands before the response is written.
    @Test
    void shouldAnswerWithTheStateItProduced() throws Exception {

        Answer<?> answer = invocation -> {
            Object result = invocation.callRealMethod();
            jdbcTemplate.update("UPDATE bills SET version = version + 10");
            return result;
        };
        BillService service = AopTestUtils.getUltimateTargetObject(billService);
        doAnswer(answer).when(service).createBill(any(), any(), any(), any(), any(), any());
        doAnswer(answer).when(service).updateDetails(any(), any(), any(), any(), any(), any());
        doAnswer(answer).when(service).changeTotalAmount(any(), any(), any(), any());
        doAnswer(answer).when(service).cancelBill(any(), any(), any(), any());

        assertEquals(1, json(update("House", 0)).get("version").asInt());
        assertEquals(12, json(changeTotal("50", 11)).get("version").asInt());
        assertEquals(23, json(cancel("Mistake", 22)).get("version").asInt());
        assertEquals(0, json(owner.post(BILLS, """
                {"name": "A", "totalAmount": "1", "currency": "PEN"}
                """)).get("version").asInt());
    }

    @Test
    void shouldAnswerServiceUnavailableOnLockTimeout() throws Exception {
        for (Callable<MockHttpServletResponse> change : List.<Callable<MockHttpServletResponse>>of(
                () -> update("House", 0), () -> changeTotal("50", 0), () -> cancel("Mistake", 0),
                () -> pay("10", PAID_ON))) {
            assertBusy(whileOpen(() -> jdbcTemplate.queryForList("SELECT id FROM bills FOR UPDATE"), change));
        }
        // Creating one only waits for its user.
        assertBusy(whileOpen(() -> jdbcTemplate.queryForList("SELECT id FROM users FOR UPDATE"),
                () -> owner.post(BILLS, "{\"name\": \"A\", \"totalAmount\": \"1\", \"currency\": \"PEN\"}")));
        assertEquals(0, json(owner.get(bill(bill))).get("version").asInt());
        assertEquals(0, count("bill_payments"));
    }

    @Test
    void shouldAcceptOneOfTwoSimultaneousEdits() throws Exception {
        assertEquals(List.of(200, 409), together(() -> update("First", 0), () -> changeTotal("50", 0)));
        assertEquals(1, json(owner.get(bill(bill))).get("version").asInt());
    }

    // ==========================================
    // ACCESS
    // ==========================================

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "GET  |               |",
            "GET  | /amounts      |",
            "GET  | /payments     |",
            "PUT  |               | {\"name\": \"A\", \"description\": null, \"dueDate\": null, \"version\": 0}",
            "PUT  | /total-amount | {\"totalAmount\": \"1\", \"version\": 0}",
            "POST | /cancel       | {\"reason\": \"x\", \"version\": 0}"
    })
    void shouldProtectBills(String method, String suffix, String body) throws Exception {

        String tail = suffix == null ? "" : suffix;
        String content = body == null ? "" : body;
        String hidden = createBill(stranger, "Secret", "100", null);
        String missing = UUID.randomUUID().toString();

        MockHttpServletResponse foreignResponse = send(owner, method, bill(hidden) + tail, content);
        MockHttpServletResponse missingResponse = send(owner, method, bill(missing) + tail, content);
        assertEquals("Bill not found", assertProblem(404, foreignResponse).get("detail").asString());
        assertEquals(missingResponse.getContentAsString().replace(missing, hidden),
                foreignResponse.getContentAsString());

        assertProblem(401, send(client(), method, bill(hidden) + tail, content));
        assertProblem(400, send(owner, method, bill("not-a-uuid") + tail, content));
        assertEquals(0, json(stranger.get(bill(hidden))).get("version").asInt());
    }

    // Each request also checks the user behind the session, with one statement.
    @Test
    void shouldNotRunExtraQueries() throws Exception {
        createBill(owner, "Second", "1", null);
        assertEquals(2, statements(() -> owner.get(bill(bill))));
        assertEquals(2, statements(() -> owner.get(BILLS)));
        assertEquals(4, statements(() -> owner.get(bill(bill) + "/amounts")));
        // The bill and its update.
        assertEquals(3, statements(() -> update("House", 0)));
    }
}
