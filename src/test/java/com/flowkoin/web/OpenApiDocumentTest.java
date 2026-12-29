package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** What the document says. That it is true is checked by every other HTTP test. */
class OpenApiDocumentTest extends AuthenticationHttpTest {

    @Autowired
    private RequestMappingHandlerMapping requestMappingHandlerMapping;

    // ==========================================
    // OPERATIONS
    // ==========================================

    // Clients generate their function names from these: changing one breaks them.
    @Test
    void shouldKeepOperationIds() {
        Map<String, String> ids = new TreeMap<>();
        document.operations().forEach((key, operation) ->
                ids.put(key, operation.get("operationId").asString()));

        assertEquals(new TreeMap<>(Map.ofEntries(
                Map.entry("POST /api/auth/register", "registerUser"),
                Map.entry("POST /api/auth/login", "login"),
                Map.entry("POST /api/auth/logout", "logout"),
                Map.entry("GET /api/auth/me", "getCurrentUser"),
                Map.entry("POST /api/auth/password", "changePassword"),
                Map.entry("POST /api/accounts", "createAccount"),
                Map.entry("GET /api/accounts", "listAccounts"),
                Map.entry("GET /api/accounts/{accountId}", "getAccount"),
                Map.entry("PUT /api/accounts/{accountId}", "updateAccount"),
                Map.entry("POST /api/accounts/{accountId}/deactivate", "deactivateAccount"),
                Map.entry("POST /api/accounts/{accountId}/reactivate", "reactivateAccount"),
                Map.entry("GET /api/accounts/{accountId}/balance", "getAccountBalance"),
                Map.entry("GET /api/accounts/{accountId}/transactions", "listAccountTransactions"),
                Map.entry("POST /api/categories", "createCategory"),
                Map.entry("GET /api/categories", "listCategories"),
                Map.entry("GET /api/categories/{categoryId}", "getCategory"),
                Map.entry("PUT /api/categories/{categoryId}", "renameCategory"),
                Map.entry("POST /api/categories/{categoryId}/deactivate", "deactivateCategory"),
                Map.entry("POST /api/categories/{categoryId}/reactivate", "reactivateCategory"),
                Map.entry("POST /api/transactions", "registerTransaction"),
                Map.entry("POST /api/transactions/transfers", "transferMoney"),
                Map.entry("GET /api/transactions", "listTransactions"),
                Map.entry("GET /api/transactions/{transactionId}", "getTransaction"),
                Map.entry("POST /api/transactions/{transactionId}/confirm", "confirmTransaction"),
                Map.entry("POST /api/transactions/{transactionId}/cancel", "cancelTransaction"),
                Map.entry("POST /api/transactions/{transactionId}/reverse", "reverseTransaction"),
                Map.entry("PUT /api/transactions/{transactionId}/category", "changeTransactionCategory"),
                Map.entry("POST /api/bills", "createBill"),
                Map.entry("GET /api/bills", "listBills"),
                Map.entry("GET /api/bills/overdue", "listOverdueBills"),
                Map.entry("GET /api/bills/{billId}", "getBill"),
                Map.entry("PUT /api/bills/{billId}", "updateBill"),
                Map.entry("PUT /api/bills/{billId}/total-amount", "changeBillTotalAmount"),
                Map.entry("POST /api/bills/{billId}/cancel", "cancelBill"),
                Map.entry("GET /api/bills/{billId}/amounts", "getBillAmounts"),
                Map.entry("POST /api/bills/{billId}/payments", "payBill"),
                Map.entry("GET /api/bills/{billId}/payments", "listBillPayments"),
                Map.entry("GET /api/bills/{billId}/payments/{paymentId}", "getBillPayment"),
                Map.entry("GET /api/analytics/dashboard", "getDashboard"),
                Map.entry("GET /api/analytics/balances", "getBalancesByCurrency"),
                Map.entry("GET /api/analytics/cash-flow", "getCashFlow"),
                Map.entry("GET /api/analytics/categories", "getCategoryBreakdown"),
                Map.entry("GET /api/analytics/trends", "getCashFlowTrend"),
                Map.entry("GET /api/analytics/bills", "getBillSummary")
        )), ids);
        assertEquals(ids.size(), Set.copyOf(ids.values()).size());
    }

    // The previous list is fixed; this finds an endpoint that somebody adds.
    @Test
    void shouldDocumentEveryEndpoint() {
        Set<String> expected = new TreeSet<>(endpoints().keySet());
        expected.add("POST /api/auth/logout");
        assertEquals(expected, document.operations().keySet());
        document.operations().forEach((key, operation) -> {
            assertTrue(operation.hasNonNull("summary"), key);
            assertEquals(1, operation.get("tags").size(), key);
        });
    }

    // ==========================================
    // SCHEMAS
    // ==========================================

    @Test
    void shouldResolveEveryReference() {
        List<JsonNode> references = document.root.findValues("$ref");
        assertFalse(references.isEmpty());
        references.forEach(reference -> assertFalse(
                document.root.at(reference.asString().substring(1)).isMissingNode(), reference.asString()));
    }

    // Two records with one name would silently share the schema of one of them.
    @Test
    void shouldGiveEachBodyItsOwnSchema() {

        Map<String, Class<?>> owners = new HashMap<>();
        endpoints().forEach((key, method) -> {
            JsonNode operation = document.operations().get(key);
            for (MethodParameter parameter : method.getMethodParameters()) {
                if (parameter.hasParameterAnnotation(RequestBody.class)) {
                    assertOwnSchema(owners, parameter.getParameterType(),
                            operation.at("/requestBody/content/application~1json/schema"));
                    assertTrue(operation.at("/requestBody/required").asBoolean(), key);
                }
            }
            if (method.getReturnType().getParameterType().isRecord()) {
                JsonNode success = operation.at("/responses/200").isMissingNode()
                        ? operation.at("/responses/201") : operation.at("/responses/200");
                JsonNode schema = success.at("/content/application~1json/schema");
                if (method.getReturnType().getParameterType().getTypeParameters().length == 0) {
                    assertOwnSchema(owners, method.getReturnType().getParameterType(), schema);
                }
            }
        });
        assertTrue(owners.size() > 12, owners::toString);
    }

    private void assertOwnSchema(Map<String, Class<?>> owners, Class<?> type, JsonNode schema) {
        String reference = schema.path("$ref").asString();
        Class<?> other = owners.putIfAbsent(reference, type);
        assertTrue(other == null || other == type, () -> reference + " is " + other + " and " + type);
        assertEquals(
                Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName)
                        .collect(Collectors.toCollection(TreeSet::new)),
                new TreeSet<>(document.resolve(schema).get("properties").propertyNames()), type::toString);
    }

    // Closed on purpose: an entity or an internal type would appear here.
    @Test
    void shouldExposeOnlyKnownSchemas() {
        assertEquals(new TreeSet<>(Set.of(
                "UserRegistration", "LoginRequest", "PasswordChange", "RegisteredUser", "UserResponse",
                "AccountCreation", "AccountDetails", "AccountResponse", "BalanceResponse",
                "CategoryCreation", "CategoryDetails", "CategoryResponse", "ActivationRequest",
                "TransactionRegistration", "TransferRegistration", "TransactionClosing",
                "TransactionCategorization", "TransactionResponse",
                "ListResponseAccountResponse", "ListResponseCategoryResponse",
                "PageResponseTransactionResponse", "Problem", "ValidationProblem", "InvalidField",
                "BillCreation", "BillDetails", "BillTotalAmount", "BillCancellation", "BillResponse",
                "BillAmountsResponse", "BillPaymentRegistration", "BillPaymentResponse",
                "PageResponseBillResponse", "PageResponseBillPaymentResponse",
                "DashboardResponse", "CurrencySummary", "BalancesResponse", "CurrencyBalance",
                "CashFlowResponse", "CurrencyCashFlow", "CategoryBreakdownResponse", "CategoryAmount",
                "TrendResponse", "CurrencyTrend", "TrendPoint", "BillSummaryResponse", "CurrencyBills"
        )), new TreeSet<>(document.root.at("/components/schemas").propertyNames()));

        String text = document.root.toString();
        for (String secret : List.of("fingerprint", "legacyAudit", "passwordHash", "bcrypt",
                "userId", "sessionVersion", "com.flowkoin")) {
            assertFalse(text.toLowerCase().contains(secret.toLowerCase()), secret);
        }
    }

    @Test
    void shouldOnlyReceivePasswords() {
        document.root.at("/components/schemas").properties().forEach(schema ->
                schema.getValue().path("properties").properties().forEach(field -> {
                    if (field.getKey().toLowerCase().contains("password")) {
                        assertTrue(field.getValue().path("writeOnly").asBoolean(), schema.getKey());
                        assertTrue(Set.of("UserRegistration", "LoginRequest", "PasswordChange")
                                .contains(schema.getKey()), schema.getKey());
                    }
                }));
    }

    @Test
    void shouldDescribeMoney() {

        for (String response : List.of("AccountResponse/properties/openingBalance",
                "BalanceResponse/properties/amount", "TransactionResponse/properties/amount",
                "BillResponse/properties/totalAmount", "BillAmountsResponse/properties/outstandingAmount",
                "BillAmountsResponse/properties/payableAmount",
                "CurrencySummary/properties/netCashFlow", "CurrencyBalance/properties/totalBalance",
                "CategoryAmount/properties/amount", "TrendPoint/properties/income",
                "CurrencyBills/properties/overdueAmount")) {
            JsonNode amount = document.schema(response);
            assertEquals(Set.of("string"), ApiDocument.types(amount), response);
            assertTrue("-0.5000".matches(amount.get("pattern").asString()));
        }

        // Numbers are accepted, but decimal strings come first and are recommended.
        for (String request : List.of("AccountCreation/properties/openingBalance",
                "TransactionRegistration/properties/amount", "TransferRegistration/properties/amount",
                "BillCreation/properties/totalAmount", "BillTotalAmount/properties/totalAmount",
                "BillPaymentRegistration/properties/amount")) {
            JsonNode amount = document.schema(request);
            assertEquals(List.of("string", "number"), amount.get("oneOf").valueStream()
                    .map(option -> option.get("type").asString()).toList(), request);
            assertTrue(amount.get("description").asString().contains("Prefer a decimal string"));
            // Only an opening balance may be zero.
            assertEquals(request.contains("openingBalance") ? "minimum" : "exclusiveMinimum",
                    amount.at("/oneOf/1").propertyNames().stream()
                            .filter(name -> name.contains("inimum")).findFirst().orElse(null), request);
            String pattern = amount.at("/oneOf/0/pattern").asString();
            for (String valid : List.of("0", "10.5", "999999999999999.9999")) {
                assertTrue(valid.matches(pattern), valid);
            }
            for (String invalid : List.of("", "1.23456", "1000000000000000", "-1", "1,5")) {
                assertFalse(invalid.matches(pattern), invalid);
            }
        }
    }

    @Test
    void shouldDescribeDates() {
        JsonNode transaction = document.schema("TransactionResponse").get("properties");
        assertEquals("date", transaction.at("/transactionDate/format").asString());
        assertEquals("date-time", transaction.at("/createdAt/format").asString());
        assertEquals("date", document.schema("TransactionRegistration/properties/transactionDate")
                .get("format").asString());
        for (String key : List.of("GET /api/transactions", "GET /api/accounts/{accountId}/transactions")) {
            for (String name : List.of("startDate", "endDate")) {
                assertEquals("date", parameter(key, name).at("/schema/format").asString());
                assertTrue(parameter(key, name).get("required").asBoolean());
            }
        }
    }

    // Always present, even as null. Clients then only check for null.
    @Test
    void shouldRequireEveryResponseField() {
        for (String name : List.of("AccountResponse", "BalanceResponse", "CategoryResponse",
                "TransactionResponse", "UserResponse", "RegisteredUser",
                "PageResponseTransactionResponse", "ListResponseAccountResponse", "BillResponse",
                "BillAmountsResponse", "BillPaymentResponse", "PageResponseBillPaymentResponse")) {
            JsonNode schema = document.schema(name);
            assertEquals(new TreeSet<>(schema.get("properties").propertyNames()),
                    schema.get("required").valueStream().map(JsonNode::asString)
                            .collect(Collectors.toCollection(TreeSet::new)), name);
        }
        assertEquals(Set.of("description", "destinationAccountId", "categoryId", "confirmedAt",
                "cancelledAt", "cancellationReason", "reversedAt", "reversalReason"),
                nullable("TransactionResponse"));
        assertEquals(Set.of("institution"), nullable("AccountResponse"));
        assertEquals(Set.of(), nullable("CategoryResponse"));
        assertEquals(Set.of("description", "dueDate", "cancelledAt", "cancellationReason"),
                nullable("BillResponse"));
    }

    private Set<String> nullable(String name) {
        return document.schema(name).get("properties").properties().stream()
                .filter(field -> ApiDocument.types(field.getValue()).contains("null"))
                .map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    // ==========================================
    // PARAMETERS AND RESPONSES
    // ==========================================

    @Test
    void shouldDescribePagination() {
        for (String key : List.of("GET /api/transactions", "GET /api/accounts/{accountId}/transactions")) {
            JsonNode page = parameter(key, "page").get("schema");
            assertEquals(List.of(0, 0, 10_000), List.of(page.get("default").asInt(),
                    page.get("minimum").asInt(), page.get("maximum").asInt()));
            JsonNode size = parameter(key, "size").get("schema");
            assertEquals(List.of(20, 1, 100), List.of(size.get("default").asInt(),
                    size.get("minimum").asInt(), size.get("maximum").asInt()));
        }
    }

    @Test
    void shouldDescribeIdempotency() {

        document.operations().forEach((key, operation) -> {
            boolean registration = Set.of("POST /api/transactions", "POST /api/transactions/transfers",
                    "POST /api/bills/{billId}/payments").contains(key);
            assertEquals(registration, operation.at("/responses").has("422"), key);
            assertEquals(registration, operation.path("parameters").valueStream()
                    .anyMatch(parameter -> parameter.get("name").asString().equals("Idempotency-Key")), key);
        });

        for (String key : List.of("POST /api/transactions", "POST /api/transactions/transfers",
                "POST /api/bills/{billId}/payments")) {
            JsonNode header = parameter(key, "Idempotency-Key");
            assertEquals("header", header.get("in").asString());
            assertTrue(header.get("required").asBoolean());
            // JSON Schema patterns match anywhere unless they are anchored.
            assertEquals("^(?:[A-Za-z0-9_-]{16,100})$", header.at("/schema/pattern").asString());

            JsonNode responses = document.operations().get(key).get("responses");
            assertTrue(responses.at("/201/headers").has("Location"));
            assertTrue(responses.at("/200/description").asString().contains("current state"));
            assertFalse(responses.get("200").has("headers"));
            assertEquals(List.of("urn:flowkoin:problem:idempotency-conflict"), problemTypes(key, 422));
        }
    }

    @Test
    void shouldDescribeProblems() {

        assertEquals(List.of("urn:flowkoin:problem:pending-transactions", "urn:flowkoin:problem:stale-version"),
                problemTypes("POST /api/accounts/{accountId}/deactivate", 409));

        assertEquals(List.of("urn:flowkoin:problem:cancelled-bill", "urn:flowkoin:problem:confirmed-payments",
                "urn:flowkoin:problem:stale-version"), problemTypes("POST /api/bills/{billId}/cancel", 409));
        assertEquals(List.of("urn:flowkoin:problem:cancelled-bill", "urn:flowkoin:problem:stale-version",
                "urn:flowkoin:problem:total-below-paid"),
                problemTypes("PUT /api/bills/{billId}/total-amount", 409));

        document.operations().forEach((key, operation) -> operation.get("responses").properties().stream()
                .filter(response -> response.getKey().compareTo("400") >= 0)
                .forEach(response -> {
                    JsonNode documented = document.resolve(response.getValue());
                    assertEquals(Set.of("application/problem+json"),
                            Set.copyOf(documented.get("content").propertyNames()), key);
                    assertEquals(Set.of("429", "503").contains(response.getKey()),
                            documented.path("headers").has("Retry-After"), key);
                }));

        assertEquals("#/components/schemas/InvalidField",
                document.root.at("/components/schemas/ValidationProblem").findValue("errors")
                        .at("/items/$ref").asString());
    }

    // Clients could take it for an order to the bank.
    @Test
    void shouldWarnThatPaymentsAreOnlyRecords() {
        String description = document.operations().get("POST /api/bills/{billId}/payments")
                .get("description").asString();
        assertTrue(description.contains("does not move money at any bank"), description);
        assertTrue(document.operations().get("POST /api/bills").get("summary").asString()
                .contains("Repeating it creates another one"));
    }

    private List<String> problemTypes(String key, int status) {
        return document.operations().get(key).at("/responses/" + status).findValue("enum")
                .valueStream().map(JsonNode::asString).sorted().toList();
    }

    private JsonNode parameter(String key, String name) {
        return document.operations().get(key).get("parameters").valueStream()
                .filter(parameter -> parameter.get("name").asString().equals(name))
                .findFirst().orElseThrow();
    }

    private Map<String, HandlerMethod> endpoints() {
        Map<String, HandlerMethod> endpoints = new TreeMap<>();
        requestMappingHandlerMapping.getHandlerMethods().forEach((mapping, method) -> {
            if (method.getBeanType().getPackageName().startsWith("com.flowkoin")) {
                mapping.getMethodsCondition().getMethods().forEach(verb ->
                        mapping.getPatternValues().forEach(path -> endpoints.put(verb + " " + path, method)));
            }
        });
        return endpoints;
    }
}
