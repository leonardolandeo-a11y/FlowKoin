package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The owner starts with 1000 PEN in one account, 0 in another and a bill of 100. */
class AnalyticsApiTest extends BillHttpTest {

    private static final String ANALYTICS = "/api/analytics";
    private static final String DECEMBER = "startDate=2026-12-01&endDate=2027-01-01";
    private static final List<String> ENDPOINTS = List.of(
            "/dashboard", "/balances", "/bills", "/cash-flow?" + DECEMBER, "/categories?" + DECEMBER,
            "/trends?interval=DAY&" + DECEMBER, "/trends?interval=MONTH&" + DECEMBER);

    // ==========================================
    // RESPONSES
    // ==========================================

    @Test
    void shouldReturnBalances() throws Exception {
        registered("INCOME", "50.5", "CONFIRMED");
        deactivate(savings);

        assertItems("/balances", """
                {"date": "%s", "items": [{"currency": "PEN", "totalBalance": "1050.5000",
                  "activeBalance": "1050.5000", "inactiveBalance": "0.0000"}]}
                """.formatted(today()));
        assertItems("/balances?date=2026-12-04", """
                {"date": "2026-12-04", "items": [{"currency": "PEN", "totalBalance": "1000.0000",
                  "activeBalance": "1000.0000", "inactiveBalance": "0.0000"}]}
                """);
    }

    @Test
    void shouldReturnCashFlow() throws Exception {
        registered("INCOME", "300", "CONFIRMED");
        paid("40.25", PAID_ON);

        assertItems("/cash-flow?startDate=2026-12-01&endDate=2026-12-10", """
                {"startDate": "2026-12-01", "endDate": "2026-12-10", "asOfDate": "%s",
                 "items": [{"currency": "PEN", "income": "300.0000", "expenses": "40.2500",
                   "netCashFlow": "259.7500"}]}
                """.formatted(today()));
    }

    @Test
    void shouldReturnCategories() throws Exception {
        categorize(registered("EXPENSE", "10", "CONFIRMED"), food, 0);
        categorize(registered("EXPENSE", "5", "CONFIRMED"), food, 0);
        paid("40", PAID_ON);

        assertItems("/categories?startDate=2026-12-01&endDate=2026-12-10", """
                {"startDate": "2026-12-01", "endDate": "2026-12-10", "asOfDate": "%s", "items": [
                  {"currency": "PEN", "type": "EXPENSE", "categoryId": null, "categoryName": null,
                   "amount": "40.0000", "transactionCount": 1},
                  {"currency": "PEN", "type": "EXPENSE", "categoryId": "%s", "categoryName": "Food",
                   "amount": "15.0000", "transactionCount": 2}]}
                """.formatted(today(), food));
    }

    @Test
    void shouldReturnTrends() throws Exception {
        registered("INCOME", "300", "CONFIRMED");
        registered("EXPENSE", "100", "CONFIRMED");

        assertItems("/trends?interval=MONTH&startDate=2026-11-20&endDate=2026-12-10", """
                {"startDate": "2026-11-20", "endDate": "2026-12-10", "asOfDate": "%s", "interval": "MONTH",
                 "items": [{"currency": "PEN", "points": [
                   {"startDate": "2026-11-20", "endDate": "2026-12-01",
                    "income": "0.0000", "expenses": "0.0000", "netCashFlow": "0.0000"},
                   {"startDate": "2026-12-01", "endDate": "2026-12-10",
                    "income": "300.0000", "expenses": "100.0000", "netCashFlow": "200.0000"}]}]}
                """.formatted(today()));
    }

    @Test
    void shouldReturnBills() throws Exception {
        paid("30", PAID_ON);
        paid("20", today().plusDays(5));
        createBill(owner, "Late", "50", today().minusDays(1));

        assertItems("/bills", """
                {"date": "%s", "items": [{"currency": "PEN", "outstandingAmount": "120.0000",
                  "payableAmount": "100.0000", "overdueAmount": "50.0000",
                  "outstandingCount": 2, "overdueCount": 1}]}
                """.formatted(today()));
    }

    // USD has only a bill and EUR only an account.
    @Test
    void shouldReturnEveryCurrencyInDashboard() throws Exception {
        assertEquals(201, owner.post(BILLS, """
                {"name": "Hosting", "totalAmount": "9.99", "currency": "USD", "dueDate": null}
                """).getStatus());
        assertEquals(201, owner.post(ACCOUNTS, """
                {"name": "Trip", "type": "CASH", "currency": "EUR", "openingBalance": "20"}
                """).getStatus());
        assertEquals(201, register(TRANSACTIONS, with(movement("INCOME", "7", "CONFIRMED"),
                "transactionDate", "\"" + today() + '"'), key()).getStatus());
        deactivate(savings);

        String row = """
                {"currency": "%s", "totalBalance": "%s", "activeBalance": "%s", "inactiveBalance": "0.0000",
                 "income": "%s", "expenses": "0.0000", "netCashFlow": "%s",
                 "outstandingAmount": "%s", "payableAmount": "%s", "overdueAmount": "0.0000",
                 "outstandingCount": %d, "overdueCount": 0}""";
        assertItems("/dashboard", """
                {"date": "%s", "monthStart": "%s", "items": [%s, %s, %s]}
                """.formatted(today(), today().withDayOfMonth(1),
                row.formatted("EUR", "20.0000", "20.0000", "0.0000", "0.0000", "0.0000", "0.0000", 0),
                row.formatted("PEN", "1007.0000", "1007.0000", "7.0000", "7.0000", "100.0000", "100.0000", 1),
                row.formatted("USD", "0.0000", "0.0000", "0.0000", "0.0000", "9.9900", "9.9900", 1)));
    }

    // Longer than any single amount can be.
    @Test
    void shouldReturnLongTotals() throws Exception {
        create(owner, "Large", "999999999999999.9999");
        create(owner, "Larger", "999999999999999.9999");

        for (String endpoint : List.of("/balances", "/dashboard")) {
            assertEquals("2000000000000999.9998",
                    analytics(owner, endpoint).at("/items/0/totalBalance").asString());
        }
    }

    @Test
    void shouldReturnNothingForNewUser() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        assertEquals(201, client().register(email, PASSWORD));
        Client fresh = client();
        assertEquals(200, fresh.login(email, PASSWORD));

        for (String endpoint : ENDPOINTS) {
            assertTrue(analytics(fresh, endpoint).get("items").isEmpty(), endpoint);
        }
    }

    // ==========================================
    // CONSISTENCY WITH THE OTHER ENDPOINTS
    // ==========================================

    @Test
    void shouldMatchBillEndpoints() throws Exception {
        createBill(owner, "Late", "50", today().minusDays(1));
        createBill(owner, "Later", "70.0001", today().minusDays(2));
        createBill(owner, "Due today", "5", today());
        // Covered only in the future: still overdue, though nothing is left to pay.
        String covered = createBill(owner, "Covered", "11", today().minusDays(3));
        assertEquals(201, register(payments(covered),
                payment(account, "11", today().plusDays(1)), key()).getStatus());
        String settled = createBill(owner, "Settled", "8", today().minusDays(3));
        assertEquals(201, register(payments(settled), payment(account, "8", PAID_ON), key()).getStatus());
        reverse(paid("60", PAID_ON));
        paid("25", PAID_ON);
        String cancelled = createBill(owner, "Cancelled", "900", today().minusDays(3));
        assertEquals(200, owner.post(bill(cancelled) + "/cancel",
                "{\"reason\": \"Mistake\", \"version\": 0}").getStatus());

        BigDecimal outstanding = BigDecimal.ZERO;
        BigDecimal payable = BigDecimal.ZERO;
        int owed = 0;
        for (JsonNode item : json(owner.get(BILLS)).get("items")) {
            JsonNode amounts = json(owner.get(bill(item.get("id").asString()) + "/amounts"));
            outstanding = outstanding.add(money(amounts, "outstandingAmount"));
            payable = payable.add(money(amounts, "payableAmount"));
            owed += money(amounts, "outstandingAmount").signum();
        }
        JsonNode late = json(owner.get(BILLS + "/overdue"));
        BigDecimal overdue = BigDecimal.ZERO;
        for (JsonNode item : late.get("items")) {
            overdue = overdue.add(money(
                    json(owner.get(bill(item.get("id").asString()) + "/amounts")), "outstandingAmount"));
        }

        JsonNode summary = analytics(owner, "/bills").get("items").get(0);
        assertEquals(outstanding, money(summary, "outstandingAmount"));
        assertEquals(payable, money(summary, "payableAmount"));
        assertEquals(overdue, money(summary, "overdueAmount"));
        assertEquals(owed, summary.get("outstandingCount").asInt());
        assertEquals(3, late.get("totalElements").asInt());
        assertEquals(3, summary.get("overdueCount").asInt());
    }

    @Test
    void shouldMatchDashboardWithItsParts() throws Exception {
        paid("30", today());
        assertEquals(201, register(TRANSACTIONS, with(movement("INCOME", "7", "CONFIRMED"),
                "transactionDate", "\"" + today() + '"'), key()).getStatus());

        JsonNode dashboard = analytics(owner, "/dashboard").get("items").get(0);
        for (String part : List.of("/balances", "/bills", "/cash-flow?startDate="
                + today().withDayOfMonth(1) + "&endDate=" + today().plusDays(1))) {
            JsonNode row = analytics(owner, part).get("items").get(0);
            row.propertyNames().forEach(field -> assertEquals(row.get(field), dashboard.get(field), field));
        }
    }

    // ==========================================
    // CONCURRENCY
    // ==========================================

    // Paid between the queries of balances and of bills. Without one snapshot the
    // money would be in the account while the bill is already paid.
    @Test
    void shouldReadDashboardInOneSnapshot() throws Exception {
        JsonNode before = analytics(owner, "/dashboard");

        BeforeCount.run("bill_payments", () -> paid("60", today()));
        assertEquals(before, analytics(owner, "/dashboard"));

        JsonNode after = analytics(owner, "/dashboard").get("items").get(0);
        assertEquals("940.0000", after.get("totalBalance").asString());
        assertEquals("60.0000", after.get("expenses").asString());
        assertEquals("40.0000", after.get("outstandingAmount").asString());
    }

    // Rows that an open transaction has changed are read as they were.
    @Test
    void shouldNotWaitForOpenChanges() throws Exception {
        paid("5", today());

        for (String endpoint : ENDPOINTS) {
            JsonNode before = analytics(owner, endpoint);
            assertEquals(before, whileOpen(() -> {
                jdbcTemplate.update("UPDATE accounts SET opening_balance = 7");
                jdbcTemplate.update("UPDATE bills SET total_amount = 700");
                jdbcTemplate.update("UPDATE transactions SET amount = 6");
            }, () -> analytics(owner, endpoint)), endpoint);
        }
    }

    // ==========================================
    // ACCESS
    // ==========================================

    @Test
    void shouldKeepUsersApart() throws Exception {
        List<JsonNode> before = new ArrayList<>();
        for (String endpoint : ENDPOINTS) {
            before.add(analytics(stranger, endpoint));
        }
        assertEquals("1000.0000", before.get(1).at("/items/0/totalBalance").asString());

        categorize(registered("EXPENSE", "10", "CONFIRMED"), food, 0);
        registered("INCOME", "3", "CONFIRMED");
        paid("5", today());

        for (int i = 0; i < before.size(); i++) {
            assertEquals(before.get(i), analytics(stranger, ENDPOINTS.get(i)), ENDPOINTS.get(i));
        }
    }

    @Test
    void shouldRequireSession() throws Exception {
        for (String endpoint : ENDPOINTS) {
            assertProblem(401, client().get(ANALYTICS + endpoint));
        }
    }

    // ==========================================
    // REQUESTS
    // ==========================================

    @ParameterizedTest
    @ValueSource(strings = {
            "/cash-flow", "/cash-flow?startDate=2026-01-01", "/cash-flow?endDate=2026-01-01",
            "/cash-flow?startDate=2026-01-02&endDate=2026-01-02",
            "/cash-flow?startDate=2026-01-03&endDate=2026-01-02",
            "/cash-flow?startDate=1899-12-31&endDate=2026-01-02",
            "/cash-flow?startDate=2026-02-30&endDate=2026-03-02",
            "/categories?startDate=2026-01-02&endDate=2026-01-02",
            "/categories?startDate=2026-01-01&endDate=2101-01-01",
            "/trends?startDate=2026-01-01&endDate=2026-01-02",
            "/trends?interval=WEEK&startDate=2026-01-01&endDate=2026-01-02",
            "/trends?interval=DAY&startDate=2026-01-02&endDate=2026-01-02",
            "/trends?interval=DAY&startDate=2025-01-01&endDate=2026-01-03",
            "/trends?interval=MONTH&startDate=2016-01-31&endDate=2026-01-02",
            "/balances?date=yesterday", "/balances?date=2100-12-31"
    })
    void shouldRejectInvalidRequest(String request) throws Exception {
        assertProblem(400, owner.get(ANALYTICS + request));
    }

    // One statement checks the user behind the session.
    @Test
    void shouldNotRunExtraQueries() throws Exception {
        for (int i = 0; i < 3; i++) {
            categorize(registered("EXPENSE", "10", "CONFIRMED"), food, 0);
            createBill(owner, "Bill " + i, "10", today().minusDays(1));
            create(owner, "Account " + i, "10");
            paid("5", today());
        }

        for (String endpoint : ENDPOINTS) {
            assertEquals(endpoint.equals("/dashboard") ? 4 : 2,
                    statements(() -> owner.get(ANALYTICS + endpoint)), endpoint);
        }
    }

    // ==========================================
    // HELPERS
    // ==========================================

    private JsonNode analytics(Client client, String endpoint) throws Exception {
        MockHttpServletResponse response = client.get(ANALYTICS + endpoint);
        assertEquals(200, response.getStatus(), response.getContentAsString());
        return json(response);
    }

    private void assertItems(String endpoint, String expected) throws Exception {
        assertEquals(jsonMapper.readTree(expected), analytics(owner, endpoint));
    }

    private void deactivate(String id) throws Exception {
        assertEquals(200, owner.post(ACCOUNTS + "/" + id + "/deactivate", "{\"version\": 0}").getStatus());
    }

    private static BigDecimal money(JsonNode node, String field) {
        return new BigDecimal(node.get(field).asString());
    }
}
