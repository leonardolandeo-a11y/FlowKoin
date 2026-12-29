package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Reads a rule in the document and checks that the server applies it. */
class OpenApiContractTest extends TransactionHttpTest {

    // ==========================================
    // ACCESS
    // ==========================================

    @Test
    void shouldServeDocumentOnlyWithLogin() throws Exception {
        for (String path : Set.of("/v3/api-docs", "/v3/api-docs.yaml")) {
            assertEquals(401, client().get(path).getStatus());
            assertEquals(200, owner.get(path).getStatus());
        }
        assertEquals(404, owner.get("/swagger-ui.html").getStatus());
    }

    @Test
    void shouldDescribeSessionAndCsrf() throws Exception {

        JsonNode schemes = document.root.at("/components/securitySchemes");
        assertScheme(schemes.get("session"), "cookie", SESSION);
        assertScheme(schemes.get("csrfCookie"), "cookie", CSRF);
        assertScheme(schemes.get("csrfHeader"), "header", "X-XSRF-TOKEN");

        for (Map.Entry<String, JsonNode> entry : document.operations().entrySet()) {
            String key = entry.getKey();
            // One requirement: all of its schemes are needed together.
            assertEquals(1, entry.getValue().get("security").size(), key);
            Set<String> required = Set.copyOf(entry.getValue().get("security").get(0).propertyNames());
            boolean session = required.contains("session");
            boolean csrf = required.contains("csrfHeader");
            assertEquals(csrf, required.contains("csrfCookie"), key);

            assertEquals(session, status(key, false, true) == 401, key + " needs a session");
            assertEquals(csrf, status(key, true, false) == 403, key + " needs a CSRF token");
        }
    }

    @Test
    void shouldNotNeedSessionToRegisterLoginOrLogout() {
        Set<String> open = document.operations().entrySet().stream()
                .filter(entry -> !entry.getValue().get("security").get(0).has("session"))
                .map(Map.Entry::getKey).collect(Collectors.toCollection(TreeSet::new));
        assertEquals(Set.of("POST /api/auth/register", "POST /api/auth/login", "POST /api/auth/logout"), open);
    }

    private static void assertScheme(JsonNode scheme, String in, String name) {
        assertEquals("apiKey", scheme.get("type").asString());
        assertEquals(in, scheme.get("in").asString());
        assertEquals(name, scheme.get("name").asString());
    }

    // Each call gets its own session, because one of the operations ends it.
    private int status(String key, boolean session, boolean csrf) throws Exception {
        Client client = client();
        if (session) {
            client.login(email, PASSWORD);
        }
        client.get("/api/auth/me");
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders
                .request(HttpMethod.valueOf(key.split(" ")[0]), path(key.split(" ")[1], ""))
                .contentType(MediaType.APPLICATION_JSON).content("{}");
        if (session) {
            request.cookie(client.session);
        }
        if (csrf) {
            request.cookie(client.csrf).header("X-XSRF-TOKEN", client.csrf.getValue());
        }
        return mockMvc.perform(request).andReturn().getResponse().getStatus();
    }

    // ==========================================
    // REQUEST BODIES
    // ==========================================

    // Of a missing account, category or transaction, so nothing changes.
    private static final Map<String, String> BODIES = Map.ofEntries(
            Map.entry("registerUser", """
                    {"name": "Ana", "email": "%s@example.com", "password": "long enough password",
                     "defaultCurrency": "PEN"}"""),
            Map.entry("login", """
                    {"email": "nobody@example.com", "password": "long enough password"}"""),
            Map.entry("changePassword", """
                    {"currentPassword": "not my password", "newPassword": "long enough password"}"""),
            Map.entry("createAccount", """
                    {"name": "%s", "type": "BANK", "institution": "B", "currency": "PEN", "openingBalance": "1"}"""),
            Map.entry("updateAccount", """
                    {"name": "A", "institution": "B", "version": 0}"""),
            Map.entry("deactivateAccount", "{\"version\": 0}"),
            Map.entry("reactivateAccount", "{\"version\": 0}"),
            Map.entry("createCategory", "{\"name\": \"%s\", \"type\": \"EXPENSE\"}"),
            Map.entry("renameCategory", "{\"name\": \"A\", \"version\": 0}"),
            Map.entry("deactivateCategory", "{\"version\": 0}"),
            Map.entry("reactivateCategory", "{\"version\": 0}"),
            Map.entry("registerTransaction", """
                    {"type": "EXPENSE", "accountId": "%1$s", "categoryId": "%1$s", "amount": "1",
                     "transactionDate": "2026-12-05", "description": "D", "status": "CONFIRMED"}"""),
            Map.entry("transferMoney", """
                    {"accountId": "%1$s", "destinationAccountId": "00000000-0000-0000-0000-000000000001",
                     "amount": "1", "transactionDate": "2026-12-05", "description": "D"}"""),
            Map.entry("cancelTransaction", "{\"reason\": \"R\"}"),
            Map.entry("reverseTransaction", "{\"reason\": \"R\"}"),
            Map.entry("createBill", """
                    {"name": "B", "description": "D", "totalAmount": "1", "currency": "PEN",
                     "dueDate": "2026-12-05"}"""),
            Map.entry("updateBill", """
                    {"name": "B", "description": "D", "dueDate": "2026-12-05", "version": 0}"""),
            Map.entry("changeBillTotalAmount", "{\"totalAmount\": \"1\", \"version\": 0}"),
            Map.entry("cancelBill", "{\"reason\": \"R\", \"version\": 0}"),
            Map.entry("payBill", """
                    {"accountId": "%s", "amount": "1", "paymentDate": "2026-12-05"}"""),
            Map.entry("changeTransactionCategory", "{\"categoryId\": \"%s\", \"version\": 0}")
    );

    @Test
    void shouldApplyDocumentedFieldRules() throws Exception {

        Set<String> tried = new TreeSet<>();
        for (Map.Entry<String, JsonNode> entry : document.operations().entrySet()) {
            JsonNode body = entry.getValue().at("/requestBody/content/application~1json/schema");
            if (body.isMissingNode()) {
                continue;
            }
            JsonNode schema = document.resolve(body);
            String id = entry.getValue().get("operationId").asString();
            tried.add(id);

            assertFalse(schema.get("additionalProperties").asBoolean(true), id + " is closed");
            assertInvalid(false, entry.getKey(), id, sent -> { });
            assertInvalid(true, entry.getKey(), id, sent -> sent.put("userId", "x"));

            Set<String> required = schema.get("required").valueStream()
                    .map(JsonNode::asString).collect(Collectors.toSet());
            for (Map.Entry<String, JsonNode> field : schema.get("properties").properties()) {
                String name = field.getKey();
                assertInvalid(required.contains(name), entry.getKey(), id + " without " + name,
                        sent -> sent.remove(name));
                assertInvalid(!ApiDocument.types(field.getValue()).contains("null"), entry.getKey(),
                        id + " with null " + name, sent -> sent.putNull(name));
            }
        }
        assertEquals(new TreeSet<>(BODIES.keySet()), tried);
    }

    private void assertInvalid(
            boolean expected, String key, String what, Consumer<ObjectNode> change
    ) throws Exception {

        String unique = UUID.randomUUID().toString();
        ObjectNode body = (ObjectNode) jsonMapper.readTree(BODIES.get(what.split(" ")[0]).formatted(unique));
        change.accept(body);

        // A new address each time, away from the attempt limits.
        Client client = client();
        client.session = owner.session;
        MockHttpServletResponse response = client.write(HttpMethod.valueOf(key.split(" ")[0]),
                path(key.split(" ")[1], unique), jsonMapper.writeValueAsString(body), key());

        // Only a problem with the fields themselves, not with what they refer to.
        boolean invalid = response.getStatus() == 400 && json(response).has("errors");
        assertEquals(expected, invalid, () -> what + ": " + response.getStatus());
    }

    private static String path(String template, String id) {
        return template.replaceAll("\\{[^}]+}", id.isEmpty() ? UUID.randomUUID().toString() : id);
    }

    // ==========================================
    // RUNTIME
    // ==========================================

    // The schemas are only documentation. This context has them turned on.
    @Test
    void shouldNotChangeSerialization() throws Exception {

        assertEquals("1.50", jsonMapper.writeValueAsString(new BigDecimal("1.50")));

        for (String amount : Set.of("\"10.5\"", "10.5")) {
            MockHttpServletResponse response = register(TRANSACTIONS,
                    with(movement("INCOME", "1", "CONFIRMED"), "amount", amount), key());
            assertEquals(201, response.getStatus());
            assertTrue(response.getContentAsString().contains("\"amount\":\"10.5000\""));
        }
    }
}
