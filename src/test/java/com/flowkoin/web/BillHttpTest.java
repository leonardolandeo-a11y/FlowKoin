package com.flowkoin.web;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.*;

/** Adds a PEN bill of 100 without payments for the owner. */
abstract class BillHttpTest extends TransactionHttpTest {

    static final String BILLS = "/api/bills";
    static final String PAID_ON = "2026-12-05";

    String bill;

    @BeforeEach
    void createBill() throws Exception {
        bill = createBill(owner, "Rent", "100", null);
    }

    // The calendar of the server, up to a day ahead of the one of this machine.
    static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    String createBill(Client client, String name, String total, LocalDate dueDate) throws Exception {
        MockHttpServletResponse response = client.post(BILLS, """
                {"name": "%s", "totalAmount": "%s", "currency": "PEN", "dueDate": %s}
                """.formatted(name, total, dueDate == null ? null : "\"" + dueDate + '"'));
        assertEquals(201, response.getStatus(), response.getContentAsString());
        return json(response).get("id").asString();
    }

    static String bill(String id) {
        return BILLS + "/" + id;
    }

    static String payments(String id) {
        return bill(id) + "/payments";
    }

    static String payment(String accountId, String amount, Object date) {
        return """
                {"accountId": "%s", "amount": "%s", "paymentDate": "%s"}
                """.formatted(accountId, amount, date);
    }

    MockHttpServletResponse pay(String amount, Object date) throws Exception {
        return register(payments(bill), payment(account, amount, date), key());
    }

    JsonNode paid(String amount, Object date) throws Exception {
        MockHttpServletResponse response = pay(amount, date);
        assertEquals(201, response.getStatus(), response.getContentAsString());
        return json(response);
    }

    MockHttpServletResponse reverse(JsonNode payment) throws Exception {
        return close(payment.at("/transaction/id").asString(), "reverse", "Bounced");
    }

    MockHttpServletResponse cancel(String reason, int version) throws Exception {
        return owner.post(bill(bill) + "/cancel", """
                {"reason": "%s", "version": %d}
                """.formatted(reason, version));
    }

    MockHttpServletResponse changeTotal(String total, int version) throws Exception {
        return owner.put(bill(bill) + "/total-amount", """
                {"totalAmount": "%s", "version": %d}
                """.formatted(total, version));
    }

    MockHttpServletResponse update(String name, int version) throws Exception {
        return owner.put(bill(bill), """
                {"name": "%s", "description": null, "dueDate": null, "version": %d}
                """.formatted(name, version));
    }

    void assertAmounts(String outstanding, String payable) throws Exception {
        JsonNode amounts = json(owner.get(bill(bill) + "/amounts"));
        assertEquals(outstanding, amounts.get("outstandingAmount").asString(), "outstanding");
        assertEquals(payable, amounts.get("payableAmount").asString(), "payable");
    }

    /** Sends all of them at once. The statuses come in no particular order. */
    List<Integer> together(Request... requests) throws Exception {
        Queue<Request> pending = new ConcurrentLinkedQueue<>(List.of(requests));
        return inParallel(requests.length, () -> pending.remove().send().getStatus())
                .stream().sorted().toList();
    }
}
