package com.flowkoin.web;

import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The generated OpenAPI document, able to check a real response against it.
 *
 * <p>Not a JSON Schema validator: it knows the few keywords this API uses (type,
 * enum, pattern, properties, required, items, allOf and $ref) and is stricter in
 * one way, since a field that is not documented is an error.
 */
class ApiDocument {

    private static final JsonMapper JSON = new JsonMapper();

    final JsonNode root;

    ApiDocument(byte[] json) {
        root = JSON.readTree(json);
    }

    // ==========================================
    // LOOKUP
    // ==========================================

    /** Every operation by "METHOD /path/{template}". */
    Map<String, JsonNode> operations() {
        Map<String, JsonNode> operations = new TreeMap<>();
        root.get("paths").properties().forEach(path -> path.getValue().properties().forEach(
                operation -> operations.put(
                        operation.getKey().toUpperCase() + " " + path.getKey(), operation.getValue())));
        return operations;
    }

    JsonNode schema(String name) {
        JsonNode schema = root.at("/components/schemas/" + name);
        assertFalse(schema.isMissingNode(), () -> "no schema " + name);
        return schema;
    }

    JsonNode resolve(JsonNode node) {
        while (node.has("$ref")) {
            String reference = node.get("$ref").asString();
            assertTrue(reference.startsWith("#/"), reference);
            node = root.at(reference.substring(1));
            assertFalse(node.isMissingNode(), () -> "unresolved " + reference);
        }
        return node;
    }

    static Set<String> types(JsonNode schema) {
        Set<String> types = new TreeSet<>();
        JsonNode type = schema.path("type");
        if (type.isArray()) {
            type.forEach(each -> types.add(each.asString()));
        } else if (type.isString()) {
            types.add(type.asString());
        }
        return types;
    }

    // ==========================================
    // RESPONSES
    // ==========================================

    void check(String method, String path, MockHttpServletResponse response) throws Exception {

        if (!path.startsWith("/api/")) {
            return;
        }

        String request = method + " " + path;
        // A literal path wins over a template, as in Spring MVC.
        JsonNode operation = operations().entrySet().stream()
                .filter(entry -> request.matches(entry.getKey().replaceAll("\\{[^}]+}", "[^/]+")))
                .min(Comparator.comparing(entry -> entry.getKey().contains("{")))
                .map(Map.Entry::getValue)
                .orElse(null);

        if (operation == null) {
            assertTrue(Set.of(401, 403, 404, 405).contains(response.getStatus()),
                    () -> request + " works but is not documented");
            return;
        }

        String at = request + " " + response.getStatus();
        JsonNode documented = operation.get("responses").get(Integer.toString(response.getStatus()));
        assertNotNull(documented, () -> at + " is not documented");
        documented = resolve(documented);

        documented.path("headers").properties().forEach(header ->
                assertNotNull(response.getHeader(header.getKey()), () -> at + " lacks " + header.getKey()));

        if (!documented.has("content")) {
            assertEquals("", response.getContentAsString(), at);
            return;
        }

        Map.Entry<String, JsonNode> content = documented.get("content").properties().iterator().next();
        assertTrue(MediaType.parseMediaType(content.getKey())
                .isCompatibleWith(MediaType.parseMediaType(response.getContentType())), at);
        check(content.getValue().get("schema"), JSON.readTree(response.getContentAsString()), at);
    }

    private void check(JsonNode reference, JsonNode value, String at) {

        JsonNode schema = resolve(reference);

        if (schema.has("allOf") || schema.has("properties")) {
            checkObject(schema, value, at);
            return;
        }

        String type = value.isNull() ? "null" : value.isString() ? "string" : value.isBoolean() ? "boolean"
                : value.isIntegralNumber() ? "integer" : value.isNumber() ? "number"
                : value.isArray() ? "array" : "object";
        assertTrue(types(schema).contains(type), () -> at + " is " + type + " instead of " + types(schema));

        if (schema.has("enum") && !value.isNull()) {
            assertTrue(schema.get("enum").valueStream().anyMatch(value::equals), () -> at + ": " + value);
        }
        if (schema.has("pattern") && value.isString()) {
            assertTrue(value.asString().matches(schema.get("pattern").asString()), () -> at + ": " + value);
        }
        value.valueStream().forEach(item -> check(schema.get("items"), item, at + "[]"));
    }

    private void checkObject(JsonNode schema, JsonNode value, String at) {

        assertTrue(value.isObject(), at);
        Map<String, JsonNode> fields = new TreeMap<>();
        Set<String> required = new TreeSet<>();
        collect(schema, fields, required);

        required.forEach(name -> assertTrue(value.has(name), () -> at + " lacks " + name));
        value.properties().forEach(field -> {
            assertTrue(fields.containsKey(field.getKey()), () -> at + " has undocumented " + field.getKey());
            check(fields.get(field.getKey()), field.getValue(), at + " " + field.getKey());
        });
    }

    // A later part of allOf narrows a field of an earlier one.
    private void collect(JsonNode reference, Map<String, JsonNode> fields, Set<String> required) {
        JsonNode schema = resolve(reference);
        schema.path("allOf").forEach(part -> collect(part, fields, required));
        schema.path("properties").properties().forEach(field -> fields.put(field.getKey(), field.getValue()));
        schema.path("required").forEach(name -> required.add(name.asString()));
    }
}
