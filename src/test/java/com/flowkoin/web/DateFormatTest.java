package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** A date is always the text yyyy-MM-dd, in bodies and in parameters. */
class DateFormatTest extends TransactionHttpTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "20000", "20261205", "1.5", "true", "{}", "[]", "[2026, 12, 5]", "[\"2026-12-05\"]"
    })
    void shouldRejectBodyDateThatIsNotText(String value) throws Exception {
        assertBodyRejected(value);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", " ", "today", "20000", "20261205", "2026-12-5", "2026-1-05", "26-12-05",
            "2026/12/05", "05-12-2026", "2026-13-01", "2026-02-29", "2026-02-30", "2026-12-00",
            "2026-12-05T10:00:00", "2026-12-05T10:00:00Z", "2026-12-05Z", " 2026-12-05", "2026-12-05 ",
            "+2026-12-05", "+12026-12-05", "-2026-12-05", "2026-W49-6", "2026-339", "٢٠٢٦-١٢-٠٥"
    })
    void shouldRejectMalformedDate(String value) throws Exception {

        assertBodyRejected('"' + value + '"');

        String date = UriUtils.encode(value, StandardCharsets.UTF_8);
        for (String path : List.of(
                ACCOUNTS + "/" + account + "/balance?date=" + date,
                ACCOUNTS + "/" + account + "/transactions?endDate=2027-01-01&startDate=" + date,
                TRANSACTIONS + "?endDate=2027-01-01&startDate=" + date,
                TRANSACTIONS + "?startDate=2026-01-01&endDate=" + date)) {
            MockHttpServletResponse response = owner.get(URI.create(path));
            assertProblem(400, response);
        }
    }

    @Test
    void shouldAcceptIsoDate() throws Exception {
        // A leap day exists only in some years.
        JsonNode created = json(register(TRANSACTIONS,
                with(movement("INCOME", "1", "CONFIRMED"), "transactionDate", "\"2024-02-29\""), key()));
        assertEquals("2024-02-29", created.get("transactionDate").asString());

        String range = "?startDate=2024-02-29&endDate=2024-03-01";
        assertEquals(1, json(owner.get(TRANSACTIONS + range)).get("totalElements").asInt());
        assertEquals(1, json(owner.get(ACCOUNTS + "/" + account + "/transactions" + range))
                .get("totalElements").asInt());
        assertEquals("2024-02-29", json(owner.get(
                ACCOUNTS + "/" + account + "/balance?date=2024-02-29")).get("date").asString());
    }

    private void assertBodyRejected(String value) throws Exception {
        for (MockHttpServletResponse response : List.of(
                register(TRANSACTIONS,
                        with(movement("INCOME", "1", "CONFIRMED"), "transactionDate", value), key()),
                register(TRANSFERS, with(transfer("1"), "transactionDate", value), key()))) {
            JsonNode error = assertProblem(400, response).get("errors").get(0);
            assertEquals("transactionDate", error.get("field").asString());
        }
        assertEquals(0, count("transactions"));
    }
}
