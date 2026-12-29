package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.*;

/** Payments: registration, idempotency, queries and races. */
class BillPaymentApiTest extends BillHttpTest {

    // ==========================================
    // REGISTRATION
    // ==========================================

    @Test
    void shouldRegisterPayment() throws Exception {

        MockHttpServletResponse response = pay("30", PAID_ON);

        assertEquals(201, response.getStatus(), response.getContentAsString());
        JsonNode created = json(response);
        String id = created.get("id").asString();
        JsonNode transaction = created.get("transaction");
        assertEquals(Set.of("id", "billId", "transaction"), Set.copyOf(created.propertyNames()));
        assertEquals(bill, created.get("billId").asString());
        assertEquals("EXPENSE", transaction.get("type").asString());
        assertEquals("CONFIRMED", transaction.get("status").asString());
        assertEquals("30.0000", transaction.get("amount").asString());
        assertEquals(PAID_ON, transaction.get("transactionDate").asString());
        assertEquals(account, transaction.get("accountId").asString());

        // Two resources with two identifiers.
        String transactionId = transaction.get("id").asString();
        assertNotEquals(id, transactionId);
        assertEquals(payments(bill) + "/" + id, response.getHeader("Location"));
        assertEquals(created, json(owner.get(response.getHeader("Location"))));
        assertEquals(transaction, transaction(transactionId));
        assertProblem(404, owner.get(payments(bill) + "/" + transactionId));
        assertProblem(404, owner.get(path(id)));

        assertBalance("970.0000", account);
    }

    @Test
    void shouldPayInPartsUpToTheTotal() throws Exception {
        paid("30", PAID_ON);
        assertAmounts("70.0000", "70.0000");

        MockHttpServletResponse tooMuch = pay("70.0001", PAID_ON);
        assertType(409, "bill-overpayment", tooMuch);
        assertFalse(tooMuch.getContentAsString().contains("70"), "amounts are not repeated");

        paid("70", PAID_ON);
        assertAmounts("0.0000", "0.0000");
        assertType(409, "bill-overpayment", pay("0.0001", PAID_ON));
        assertBalance("900.0000", account);
    }

    @Test
    void shouldLeaveNothingAfterRejectedPayment() throws Exception {

        String dollars = json(owner.post(ACCOUNTS, """
                {"name": "Dollars", "type": "BANK", "currency": "USD", "openingBalance": "1000"}
                """)).get("id").asString();
        MockHttpServletResponse currency =
                register(payments(bill), payment(dollars, "1", PAID_ON), key());
        assertEquals("Account and bill currencies must match",
                assertProblem(400, currency).get("detail").asString());

        assertType(409, "insufficient-funds",
                register(payments(bill), payment(savings, "1", PAID_ON), key()));
        assertEquals(200, owner.post(ACCOUNTS + "/" + savings + "/deactivate", "{\"version\": 0}").getStatus());
        assertType(409, "inactive-account",
                register(payments(bill), payment(savings, "1", PAID_ON), key()));

        for (String[] invalid : new String[][]{{"amount", "\"0\""}, {"amount", "\"1.00001\""},
                {"amount", "null"}, {"paymentDate", "20000"}, {"paymentDate", "\"2101-01-01\""},
                {"accountId", "null"}, {"billId", "\"" + bill + "\""}, {"currency", "\"PEN\""}}) {
            assertProblem(400, register(payments(bill),
                    with(payment(account, "1", PAID_ON), invalid[0], invalid[1]), key()));
        }

        assertEquals(0, count("transactions"));
        assertEquals(0, count("bill_payments"));
        assertAmounts("100.0000", "100.0000");
    }

    // ==========================================
    // IDEMPOTENCY
    // ==========================================

    @Test
    void shouldRequireOneValidKey() throws Exception {
        String body = payment(account, "1", PAID_ON);
        String key = key();
        assertProblem(400, register(payments(bill), body));
        assertProblem(400, register(payments(bill), body, "short"));
        assertProblem(400, register(payments(bill), body, '"' + key + '"'));
        assertProblem(400, register(payments(bill), body, key, key));
        assertEquals(0, count("transactions"));
    }

    // Not a stored copy of the first response, and no later rule can fail it.
    @Test
    void shouldReplayWithCurrentState() throws Exception {

        String key = key();
        JsonNode created = json(register(payments(bill), payment(account, "100", PAID_ON), key));

        // The bill is fully paid, so a new payment would be rejected.
        MockHttpServletResponse replay = register(payments(bill), payment(account, "100.00", PAID_ON), key);
        assertEquals(200, replay.getStatus());
        assertNull(replay.getHeader("Location"));
        assertEquals(created, json(replay));

        assertEquals(200, reverse(created).getStatus());
        assertEquals(200, cancel("Mistake", 0).getStatus());
        JsonNode reversed = json(register(payments(bill), payment(account, "100", PAID_ON), key));
        assertEquals(created.get("id"), reversed.get("id"));
        assertEquals("REVERSED", reversed.at("/transaction/status").asString());
        assertEquals("Bounced", reversed.at("/transaction/reversalReason").asString());
        assertEquals(1, count("bill_payments"));
    }

    @Test
    void shouldRejectKeyOfDifferentRequest() throws Exception {

        String key = key();
        String body = payment(account, "10", PAID_ON);
        assertEquals(201, register(payments(bill), body, key).getStatus());

        String second = createBill(owner, "Second", "100", null);
        assertType(422, "idempotency-conflict", register(payments(second), body, key));
        for (String other : List.of(payment(account, "11", PAID_ON), payment(savings, "10", PAID_ON),
                payment(account, "10", "2026-12-06"))) {
            assertType(422, "idempotency-conflict", register(payments(bill), other, key));
        }
        // Every kind of registration shares the keys.
        assertType(422, "idempotency-conflict",
                register(TRANSACTIONS, movement("EXPENSE", "10", "CONFIRMED"), key));
        assertType(422, "idempotency-conflict", register(TRANSFERS, transfer("10"), key));
        String expense = key();
        assertEquals(201, register(TRANSACTIONS, movement("EXPENSE", "10", "CONFIRMED"), expense).getStatus());
        assertType(422, "idempotency-conflict", register(payments(bill), body, expense));

        // But not the users.
        String theirs = createBill(stranger, "Theirs", "100", null);
        assertEquals(201, stranger.write(HttpMethod.POST, payments(theirs),
                payment(foreign, "10", PAID_ON), key).getStatus());
    }

    @Test
    void shouldNotUseUpKeyOfFailedRequest() throws Exception {
        String key = key();
        assertType(409, "bill-overpayment",
                register(payments(bill), payment(account, "150", PAID_ON), key));
        assertEquals(200, changeTotal("150", 0).getStatus());
        assertEquals(201, register(payments(bill), payment(account, "150", PAID_ON), key).getStatus());
    }

    // ==========================================
    // QUERIES
    // ==========================================

    @Test
    void shouldPageHistory() throws Exception {

        Set<String> expected = new HashSet<>();
        for (int i = 0; i < 5; i++) {
            expected.add(paid("1", PAID_ON).get("id").asString());
        }
        // Equal dates and times leave the payment as the only difference.
        jdbcTemplate.update("UPDATE transactions SET created_at = NOW(), confirmed_at = NOW()");

        List<String> seen = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            JsonNode body = json(owner.get(payments(bill) + "?size=2&page=" + page));
            assertEquals(5, body.get("totalElements").asInt());
            body.get("items").forEach(item -> seen.add(item.get("id").asString()));
        }
        assertEquals(expected, Set.copyOf(seen));
        assertEquals(seen.stream().sorted().toList(), seen);

        // Reversed payments remain, and later dates come first.
        String last = paid("1", "2026-12-06").get("id").asString();
        JsonNode first = json(owner.get(payments(bill))).get("items").get(0);
        assertEquals(last, first.get("id").asString());
        assertEquals(200, reverse(first).getStatus());
        assertEquals(6, json(owner.get(payments(bill))).get("totalElements").asInt());
    }

    // As many as for one payment: the transaction comes with it.
    @Test
    void shouldNotRunExtraQueries() throws Exception {

        String key = key();
        String body = payment(account, "1", PAID_ON);
        String id = json(register(payments(bill), body, key)).get("id").asString();
        // Categories are associations of the transaction, so they could cost a query each.
        for (int i = 0; i < 3; i++) {
            String transaction = paid("1", PAID_ON).at("/transaction/id").asString();
            assertEquals(200, categorize(transaction, food, 0).getStatus());
        }

        assertEquals(3, statements(() -> owner.get(payments(bill))));
        assertEquals(2, statements(() -> owner.get(payments(bill) + "/" + id)));
        // The transaction with that key and its payment.
        assertEquals(3, statements(() -> register(payments(bill), body, key)));
    }

    // ==========================================
    // ACCESS
    // ==========================================

    @Test
    void shouldFindPaymentOnlyInItsOwnBill() throws Exception {

        String mine = paid("1", PAID_ON).get("id").asString();
        String second = createBill(owner, "Second", "100", null);
        String theirs = createBill(stranger, "Theirs", "100", null);
        String hidden = json(stranger.write(HttpMethod.POST, payments(theirs),
                payment(foreign, "1", PAID_ON), key())).get("id").asString();

        assertEquals(200, owner.get(payments(bill) + "/" + mine).getStatus());
        for (String path : List.of(
                payments(second) + "/" + mine,
                payments(theirs) + "/" + mine,
                payments(theirs) + "/" + hidden,
                payments(bill) + "/" + hidden,
                payments(bill) + "/" + UUID.randomUUID())) {
            assertEquals("Payment not found", assertProblem(404, owner.get(path)).get("detail").asString());
        }
        assertProblem(401, client().get(payments(bill) + "/" + mine));
        assertEquals(0, json(owner.get(payments(second))).get("totalElements").asInt());
    }

    @Test
    void shouldTreatForeignResourcesAsMissing() throws Exception {
        String theirs = createBill(stranger, "Theirs", "100", null);
        for (String id : List.of(theirs, UUID.randomUUID().toString())) {
            assertEquals("Bill not found", assertProblem(404,
                    register(payments(id), payment(account, "1", PAID_ON), key())).get("detail").asString());
        }
        for (String id : List.of(foreign, UUID.randomUUID().toString())) {
            assertEquals("Account not found", assertProblem(404,
                    register(payments(bill), payment(id, "1", PAID_ON), key())).get("detail").asString());
        }
        assertProblem(401, client().write(HttpMethod.POST, payments(bill),
                payment(account, "1", PAID_ON), key()));
        assertEquals(0, count("transactions"));
    }

    // ==========================================
    // RACES
    // ==========================================

    @Test
    void shouldRegisterOnceUnderLoad() throws Exception {

        String key = key();
        Queue<String> ids = new ConcurrentLinkedQueue<>();
        List<Integer> statuses = inParallel(6, () -> {
            MockHttpServletResponse response =
                    register(payments(bill), payment(account, "60", PAID_ON), key);
            ids.add(json(response).get("id").asString());
            return response.getStatus();
        });

        assertEquals(List.of(200, 200, 200, 200, 200, 201), statuses.stream().sorted().toList());
        assertEquals(1, Set.copyOf(ids).size());
        assertPayments(1, "940.0000", "40.0000");
    }

    // From two accounts, so only the bill can make them wait for each other.
    @Test
    void shouldNotOverpayUnderLoad() throws Exception {
        assertEquals(201, register(TRANSFERS, transfer("500"), key()).getStatus());
        assertEquals(List.of(201, 201, 409, 409), together(
                () -> pay("50", PAID_ON), () -> pay("50", PAID_ON),
                () -> register(payments(bill), payment(savings, "50", PAID_ON), key()),
                () -> register(payments(bill), payment(savings, "50", PAID_ON), key())));
        assertAmounts("0.0000", "0.0000");
        assertEquals(2, count("bill_payments"));
        assertEquals(3, count("transactions"));
    }

    @RepeatedTest(3)
    void shouldPayOrCancel() throws Exception {
        List<Integer> statuses = together(() -> pay("60", PAID_ON), () -> cancel("Mistake", 0));
        if (statuses.equals(List.of(201, 409))) {
            assertPayments(1, "940.0000", "40.0000");
        } else {
            assertEquals(List.of(200, 409), statuses);
            assertPayments(0, "1000.0000", "0.0000");
        }
    }

    @RepeatedTest(3)
    void shouldPayOrLowerTotal() throws Exception {
        List<Integer> statuses = together(() -> pay("60", PAID_ON), () -> changeTotal("50", 0));
        if (statuses.equals(List.of(201, 409))) {
            assertPayments(1, "940.0000", "40.0000");
        } else {
            assertEquals(List.of(200, 409), statuses);
            assertPayments(0, "1000.0000", "50.0000");
        }
    }

    // The second payment fits only if the first one is already reversed.
    @RepeatedTest(3)
    void shouldStayConsistentWhileReversing() throws Exception {
        JsonNode first = paid("100", PAID_ON);
        List<Integer> statuses = together(() -> reverse(first), () -> pay("100", PAID_ON));
        if (statuses.equals(List.of(200, 201))) {
            assertPayments(2, "900.0000", "0.0000");
        } else {
            assertEquals(List.of(200, 409), statuses);
            assertPayments(1, "1000.0000", "100.0000");
        }
    }

    private void assertPayments(int payments, String balance, String amount) throws Exception {
        assertEquals(payments, count("bill_payments"));
        assertEquals(payments, count("transactions"));
        assertBalance(balance, account);
        assertAmounts(amount, amount);
    }
}
