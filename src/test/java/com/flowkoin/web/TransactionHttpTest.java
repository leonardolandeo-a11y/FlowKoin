package com.flowkoin.web;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.util.RawValue;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Adds a second account without money and an expense category for the owner. */
abstract class TransactionHttpTest extends AccountHttpTest {

    static final String TRANSACTIONS = "/api/transactions";
    static final String TRANSFERS = TRANSACTIONS + "/transfers";

    String savings;
    String food;

    @BeforeEach
    void createResources() throws Exception {
        savings = create(owner, "Second", "0");
        food = createCategory(owner, "Food", "EXPENSE");
    }

    String createCategory(Client client, String name, String type) throws Exception {
        return json(client.post("/api/categories", """
                {"name": "%s", "type": "%s"}
                """.formatted(name, type))).get("id").asString();
    }

    // ==========================================
    // REQUESTS
    // ==========================================

    static String key() {
        return UUID.randomUUID().toString();
    }

    String movement(String type, String amount, String status) {
        return """
                {"type": "%s", "accountId": "%s", "amount": "%s",
                 "transactionDate": "2026-12-05", "status": "%s"}
                """.formatted(type, account, amount, status);
    }

    String transfer(String amount) {
        return """
                {"accountId": "%s", "destinationAccountId": "%s", "amount": "%s",
                 "transactionDate": "2026-12-05"}
                """.formatted(account, savings, amount);
    }

    /** The body with one field replaced or added. */
    String with(String body, String field, String value) {
        ObjectNode node = (ObjectNode) jsonMapper.readTree(body);
        node.putRawValue(field, new RawValue(value));
        return jsonMapper.writeValueAsString(node);
    }

    MockHttpServletResponse register(String path, String body, String... keys) throws Exception {
        return owner.write(HttpMethod.POST, path, body, keys);
    }

    String registered(String type, String amount, String status) throws Exception {
        MockHttpServletResponse response =
                register(TRANSACTIONS, movement(type, amount, status), key());
        assertEquals(201, response.getStatus(), response.getContentAsString());
        return json(response).get("id").asString();
    }

    static String path(String id) {
        return TRANSACTIONS + "/" + id;
    }

    MockHttpServletResponse close(String id, String action, String reason) throws Exception {
        return owner.post(path(id) + "/" + action, "{\"reason\": \"%s\"}".formatted(reason));
    }

    MockHttpServletResponse confirm(String id) throws Exception {
        return owner.post(path(id) + "/confirm", "");
    }

    MockHttpServletResponse categorize(String id, String categoryId, int version) throws Exception {
        return owner.put(path(id) + "/category", """
                {"categoryId": %s, "version": %d}
                """.formatted(categoryId == null ? null : '"' + categoryId + '"', version));
    }

    // ==========================================
    // STATE
    // ==========================================

    JsonNode transaction(String id) throws Exception {
        return json(owner.get(path(id)));
    }

    void assertBalance(String expected, String id) throws Exception {
        assertEquals(expected,
                json(owner.get(ACCOUNTS + "/" + id + "/balance")).get("amount").asString());
    }

    void assertType(int status, String type, MockHttpServletResponse response) throws Exception {
        JsonNode problem = assertProblem(status, response);
        assertEquals("urn:flowkoin:problem:" + type, problem.get("type").asString());
        assertFalse(problem.has("errors"));
    }
}
