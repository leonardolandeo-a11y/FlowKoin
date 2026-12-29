package com.flowkoin.web;

import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.service.TransactionLifecycleService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AccountHistoryApiTest extends AccountHttpTest {

    @Autowired
    private TransactionLifecycleService lifecycleService;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    // ==========================================
    // BALANCES
    // ==========================================

    @Test
    void shouldReturnCurrentAndHistoricalBalance() throws Exception {

        LocalDate today = LocalDate.now(ZONE);
        UUID expense = expense("100.25", today.minusDays(1));
        expense("50", today);

        JsonNode current = json(owner.get(balance("")));
        assertEquals(jsonMapper.readTree("""
                {"accountId": "%s", "date": "%s", "amount": "849.7500", "currency": "PEN"}
                """.formatted(account, today)), current);

        assertEquals("899.7500", amountAt(today.minusDays(1)));
        assertEquals("1000.0000", amountAt(today.minusDays(2)));

        lifecycleService.reverseTransaction(ownerId, expense, "Wrong record");
        assertEquals("1000.0000", amountAt(today.minusDays(1)));
    }

    // The application zone decides which day is today.
    @Test
    void shouldRejectFutureBalance() throws Exception {
        LocalDate today = LocalDate.now(ZONE);
        assertEquals("1000.0000", amountAt(today));
        assertEquals("Balance date cannot be in the future",
                assertProblem(400, owner.get(balance("?date=" + today.plusDays(2))))
                        .get("detail").asString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"yesterday", "2026-02-30", "1899-12-31", "-999999999-01-01", "28/12/2026"})
    void shouldRejectInvalidDate(String date) throws Exception {
        assertProblem(400, owner.get(balance("?date=" + date)));
        assertProblem(400, owner.get(history("startDate=" + date + "&endDate=2027-01-01")));
    }

    // ==========================================
    // HISTORY
    // ==========================================

    @Test
    void shouldReturnBothSidesOfTransfer() throws Exception {

        String target = create(owner, "Target", "0");
        LocalDate date = LocalDate.of(2026, 12, 5);
        UUID transfer = transactionService.registerTransfer(ownerId, UUID.fromString(account),
                UUID.fromString(target), new BigDecimal("5"), date, "Move");

        JsonNode page = json(owner.get(history("startDate=2026-12-05&endDate=2026-12-06")));
        String createdAt = page.get("items").get(0).get("createdAt").asString();

        assertEquals(jsonMapper.readTree("""
                {"items": [{"id": "%s", "type": "TRANSFER", "status": "CONFIRMED",
                  "amount": "5.0000", "currency": "PEN", "transactionDate": "2026-12-05",
                  "description": "Move", "accountId": "%s", "destinationAccountId": "%s",
                  "categoryId": null, "createdAt": "%s", "version": 0}],
                 "page": 0, "size": 20, "totalElements": 1, "totalPages": 1}
                """.formatted(transfer, account, target, createdAt)), page);

        assertEquals(page, json(owner.get(ACCOUNTS + "/" + target
                + "/transactions?startDate=2026-12-05&endDate=2026-12-06")));
        // The end date is exclusive.
        assertEquals(0, json(owner.get(history("startDate=2026-12-04&endDate=2026-12-05")))
                .get("totalElements").asInt());
    }

    @Test
    void shouldPageHistory() throws Exception {

        for (int i = 0; i < 5; i++) {
            expense("1", LocalDate.of(2026, 12, 5));
        }

        Set<String> seen = new HashSet<>();
        for (int page = 0; page < 3; page++) {
            JsonNode body = json(owner.get(history(
                    "startDate=2026-12-01&endDate=2027-01-01&size=2&page=" + page)));
            assertEquals(5, body.get("totalElements").asInt());
            assertEquals(3, body.get("totalPages").asInt());
            body.get("items").forEach(item -> seen.add(item.get("id").asString()));
        }
        assertEquals(5, seen.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "startDate=2026-01-01", "endDate=2026-01-01",
            "startDate=2026-01-02&endDate=2026-01-02",
            "startDate=2026-01-01&endDate=2027-01-01&page=-1",
            "startDate=2026-01-01&endDate=2027-01-01&page=2147483647",
            "startDate=2026-01-01&endDate=2027-01-01&page=x",
            "startDate=2026-01-01&endDate=2027-01-01&size=0",
            "startDate=2026-01-01&endDate=2027-01-01&size=101",
            "startDate=2026-01-01&endDate=2101-01-01"
    })
    void shouldRejectInvalidHistoryRequest(String query) throws Exception {
        assertProblem(400, owner.get(history(query)));
    }

    // ==========================================
    // QUERIES
    // ==========================================

    // Every request costs one statement to check the user behind the session.
    // The rest must not grow with the number of rows.
    @Test
    void shouldNotRunExtraQueries() throws Exception {

        String target = create(owner, "Target", "0");
        for (int i = 0; i < 3; i++) {
            transactionService.registerTransfer(ownerId, UUID.fromString(account),
                    UUID.fromString(target), BigDecimal.ONE, LocalDate.of(2026, 12, 5), null);
        }

        assertEquals(2, statements(() -> owner.get(ACCOUNTS)));
        assertEquals(2, statements(() -> owner.get(ACCOUNTS + "/" + account)));
        assertEquals(2, statements(() -> owner.get(balance(""))));
        // Ownership and page; the total is known because the page is not full.
        assertEquals(3, statements(() -> owner.get(
                history("startDate=2026-12-01&endDate=2027-01-01"))));
        // Select and update, with no read after the update.
        assertEquals(3, statements(() -> owner.put(ACCOUNTS + "/" + account,
                "{\"name\": \"New\", \"institution\": null, \"version\": 0}")));
    }

    private interface Request {
        MockHttpServletResponse send() throws Exception;
    }

    private long statements(Request request) throws Exception {
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        assertEquals(200, request.send().getStatus());
        return statistics.getPrepareStatementCount();
    }

    // ==========================================
    // HELPERS
    // ==========================================

    private UUID expense(String amount, LocalDate date) {
        return transactionService.registerExpense(ownerId, UUID.fromString(account), null,
                new BigDecimal(amount), date, null, TransactionStatus.CONFIRMED, null);
    }

    private String amountAt(LocalDate date) throws Exception {
        return json(owner.get(balance("?date=" + date))).get("amount").asString();
    }

    private String balance(String query) {
        return ACCOUNTS + "/" + account + "/balance" + query;
    }

    private String history(String query) {
        return ACCOUNTS + "/" + account + "/transactions?" + query;
    }
}
