package com.flowkoin.web;

import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.method.HandlerMethod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Adds to the generated document what the signatures of the controllers do not
 * say. Decisions are in docs/adr/0007-openapi.md; the HTTP tests compare every
 * response with the result.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty("springdoc.api-docs.enabled")
class OpenApiConfiguration {

    private static final String PROBLEM = "Problem";
    private static final String VALIDATION_PROBLEM = "ValidationProblem";
    private static final String INVALID_FIELD = "InvalidField";

    // Descriptions of the errors that several operations share.
    private static final Map<HttpStatus, String> ERRORS = new TreeMap<>(Map.of(
            HttpStatus.BAD_REQUEST, "The request is invalid. `errors` names the fields, when known",
            HttpStatus.UNAUTHORIZED, "No valid session, or wrong credentials",
            HttpStatus.FORBIDDEN, "Missing or wrong CSRF token, or the operation is disabled",
            HttpStatus.NOT_FOUND, "It does not exist, or belongs to another user",
            HttpStatus.CONFLICT, "Conflict with the current state",
            HttpStatus.CONTENT_TOO_LARGE, "The request body is too large",
            HttpStatus.UNSUPPORTED_MEDIA_TYPE, "The request body is not JSON",
            HttpStatus.TOO_MANY_REQUESTS, "Too many attempts",
            HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error",
            HttpStatus.SERVICE_UNAVAILABLE, "Busy. Nothing was changed, so it can be repeated"
    ));

    private static final String DESCRIPTION = """
            Personal finances: accounts, categories, transactions, bills and analytics.

            **Session.** Log in to receive the session cookie; browsers send it by themselves.

            **CSRF.** Every write, including registration and login, needs the value of the `XSRF-TOKEN` \
            cookie in the `X-XSRF-TOKEN` header. Any response sets that cookie when it is missing, such as \
            the 401 of `GET /api/auth/me`. Read it again after logging in or out, which replace it.

            **Requests.** Unknown fields are rejected. Dates are `yyyy-MM-dd`, between the years 1900 and 2100.

            **Errors.** RFC 9457 problem details. `type` is present only when the status is not enough.""";

    @Bean
    ModelConverter moneySchema() {
        return new MoneySchema();
    }

    @Bean
    OpenAPI openApi(@Value("${server.servlet.session.cookie.name}") String sessionCookie) {

        Components components = new Components()
                .addSecuritySchemes("session", key(SecurityScheme.In.COOKIE, sessionCookie))
                .addSecuritySchemes("csrfCookie", key(SecurityScheme.In.COOKIE, "XSRF-TOKEN"))
                .addSecuritySchemes("csrfHeader", key(SecurityScheme.In.HEADER, "X-XSRF-TOKEN"))
                .addSchemas(PROBLEM, new ObjectSchema()
                        .addProperty("type", new StringSchema().description("Absent means `about:blank`"))
                        .addProperty("title", new StringSchema())
                        .addProperty("status", new IntegerSchema())
                        .addProperty("detail", new StringSchema())
                        .addProperty("instance", new StringSchema())
                        .required(List.of("title", "status", "detail")))
                .addSchemas(INVALID_FIELD, new ObjectSchema()
                        .description("Never repeats the rejected value")
                        .addProperty("field", new StringSchema())
                        .addProperty("message", new StringSchema())
                        .required(List.of("field", "message")))
                .addSchemas(VALIDATION_PROBLEM, narrowedProblem(
                        "errors", new ArraySchema().items(reference(INVALID_FIELD))));

        ERRORS.forEach((status, description) -> components.addResponses(status.name(), error(
                status, description,
                reference(status == HttpStatus.BAD_REQUEST ? VALIDATION_PROBLEM : PROBLEM))));

        return new OpenAPI()
                .info(new Info().title("FlowKoin API").version("1").description(DESCRIPTION))
                .servers(List.of(new Server().url("/")))
                .components(components);
    }

    private static SecurityScheme key(SecurityScheme.In in, String name) {
        return new SecurityScheme().type(SecurityScheme.Type.APIKEY).in(in).name(name);
    }

    // ==========================================
    // OPERATIONS
    // ==========================================

    @Bean
    OperationCustomizer describeOperation() {
        return (operation, method) -> {

            boolean session = Arrays.stream(method.getMethodParameters())
                    .anyMatch(parameter -> parameter.hasParameterAnnotation(AuthenticationPrincipal.class));
            boolean write = !method.hasMethodAnnotation(GetMapping.class);

            describeSuccess(operation, method);
            describeAccess(operation, session, write);
            describeErrors(operation, method, session, write);
            return operation;
        };
    }

    // Only the endpoints that create a resource return a ResponseEntity.
    private static void describeSuccess(Operation operation, HandlerMethod method) {

        if (method.getReturnType().getParameterType() != ResponseEntity.class) {
            return;
        }

        ApiResponses responses = operation.getResponses();
        ApiResponse ok = responses.remove("200");
        responses.addApiResponse("201", new ApiResponse().description("Created").content(ok.getContent())
                .addHeaderObject("Location", new Header().required(true)
                        .description("Path of the new resource").schema(new StringSchema())));

        parameters(operation).stream()
                .filter(parameter -> parameter.getName().equals(IdempotencyKey.HEADER))
                .forEach(key -> {
                    key.setDescription("Identifies this registration, for one user and across every kind of "
                            + "transaction; a UUID is recommended. Send it once. Repeat it, with the same "
                            + "request, when the response was lost. A failed request does not use it up.");
                    responses.addApiResponse("200", ok.description("Replay: an earlier request with this key "
                            + "created it. Shows its current state, not a copy of the first response"));
                    describeProblems(operation, HttpStatus.UNPROCESSABLE_CONTENT,
                            "The key was used for a different request. Repeating it never succeeds",
                            List.of(ProblemType.IDEMPOTENCY_CONFLICT));
                });
    }

    private static void describeAccess(Operation operation, boolean session, boolean write) {

        // The schemes of one requirement are needed together.
        SecurityRequirement requirement = new SecurityRequirement();
        if (session) {
            requirement.addList("session");
        }
        if (write) {
            requirement.addList("csrfCookie").addList("csrfHeader");
        }
        operation.setSecurity(List.of(requirement));
    }

    private static void describeErrors(
            Operation operation, HandlerMethod method, boolean session, boolean write
    ) {
        Set<HttpStatus> errors = EnumSet.of(HttpStatus.INTERNAL_SERVER_ERROR);

        if (session) {
            errors.add(HttpStatus.UNAUTHORIZED);
        }
        if (write) {
            errors.addAll(Set.of(HttpStatus.FORBIDDEN, HttpStatus.CONTENT_TOO_LARGE,
                    HttpStatus.SERVICE_UNAVAILABLE));
        }
        if (operation.getRequestBody() != null) {
            errors.addAll(Set.of(HttpStatus.BAD_REQUEST, HttpStatus.UNSUPPORTED_MEDIA_TYPE));
        }
        for (Parameter parameter : parameters(operation)) {
            errors.add(HttpStatus.BAD_REQUEST);
            if (parameter.getIn().equals("path")) {
                errors.add(HttpStatus.NOT_FOUND);
            }
        }

        Problems problems = method.getMethodAnnotation(Problems.class);
        if (problems != null) {
            errors.addAll(Arrays.asList(problems.untyped()));
            if (problems.value().length > 0) {
                describeProblems(operation, HttpStatus.CONFLICT, ERRORS.get(HttpStatus.CONFLICT),
                        Arrays.asList(problems.value()));
            }
        }
        addErrors(operation, errors);
    }

    private static void addErrors(Operation operation, Set<HttpStatus> errors) {
        errors.forEach(status -> operation.getResponses().addApiResponse(
                Integer.toString(status.value()),
                new ApiResponse().$ref("#/components/responses/" + status.name())));
    }

    private static void describeProblems(
            Operation operation, HttpStatus status, String description, List<ProblemType> types
    ) {
        StringSchema type = new StringSchema();
        types.forEach(each -> type.addEnumItem(each.uri.toString()));

        Schema<?> schema = narrowedProblem("type", type);
        schema.getAllOf().getLast().required(List.of("type"));
        operation.getResponses().addApiResponse(
                Integer.toString(status.value()), error(status, description, schema));
    }

    private static List<Parameter> parameters(Operation operation) {
        return operation.getParameters() == null ? List.of() : operation.getParameters();
    }

    // ==========================================
    // DOCUMENT
    // ==========================================

    @Bean
    OpenApiCustomizer describeDocument() {
        return document -> {
            document.path("/api/auth/logout", new PathItem().post(logout()));

            Set<Schema<?>> requests = new HashSet<>();
            Set<Schema<?>> responses = new HashSet<>();
            document.getPaths().values().stream()
                    .flatMap(path -> path.readOperations().stream())
                    .forEach(operation -> {
                        parameters(operation).forEach(parameter -> anchor(parameter.getSchema()));
                        if (operation.getRequestBody() != null) {
                            collect(document, operation.getRequestBody().getContent(), requests);
                        }
                        operation.getResponses().forEach((status, response) -> {
                            if (status.startsWith("2")) {
                                collect(document, response.getContent(), responses);
                            }
                        });
                    });

            // Jackson rejects unknown fields in requests, and always writes every
            // field of a response, even as null.
            requests.forEach(schema -> {
                schema.setAdditionalProperties(false);
                schema.getProperties().values().forEach(OpenApiConfiguration::anchor);
            });
            responses.forEach(schema ->
                    schema.setRequired(new ArrayList<>(schema.getProperties().keySet())));
        };
    }

    // A security filter handles it, so there is no controller to read. It takes
    // no body, and also succeeds without a session.
    private static Operation logout() {
        Operation operation = new Operation()
                .operationId("logout").addTagsItem("Authentication")
                .summary("End the session, if there is one")
                .responses(new ApiResponses().addApiResponse(
                        "204", new ApiResponse().description("No session remains")));
        describeAccess(operation, false, true);
        addErrors(operation, EnumSet.of(HttpStatus.FORBIDDEN, HttpStatus.CONTENT_TOO_LARGE,
                HttpStatus.INTERNAL_SERVER_ERROR));
        return operation;
    }

    private static void collect(OpenAPI document, Content content, Set<Schema<?>> found) {
        if (content != null) {
            content.values().forEach(media -> collect(document, media.getSchema(), found));
        }
    }

    // The object behind a reference, and those that it contains.
    private static void collect(OpenAPI document, Schema<?> schema, Set<Schema<?>> found) {

        if (schema == null) {
            return;
        }
        collect(document, schema.getItems(), found);

        if (schema.get$ref() != null) {
            Schema<?> target = document.getComponents().getSchemas()
                    .get(schema.get$ref().substring(schema.get$ref().lastIndexOf('/') + 1));
            if (found.add(target)) {
                target.getProperties().values().forEach(field -> collect(document, field, found));
            }
        }
    }

    // Bean Validation matches the whole text; JSON Schema, any part of it.
    private static void anchor(Schema<?> schema) {
        if (schema.getPattern() != null && !schema.getPattern().startsWith("^")) {
            schema.setPattern("^(?:" + schema.getPattern() + ")$");
        }
    }

    // ==========================================
    // PROBLEMS
    // ==========================================

    private static ApiResponse error(HttpStatus status, String description, Schema<?> schema) {

        ApiResponse response = new ApiResponse().description(description).content(new Content()
                .addMediaType("application/problem+json", new MediaType().schema(schema)));

        if (status == HttpStatus.TOO_MANY_REQUESTS || status == HttpStatus.SERVICE_UNAVAILABLE) {
            response.addHeaderObject("Retry-After", new Header().required(true)
                    .description("Seconds to wait").schema(new IntegerSchema()));
        }
        return response;
    }

    private static Schema<?> narrowedProblem(String field, Schema<?> schema) {
        return new Schema<>().allOf(List.of(
                reference(PROBLEM), new ObjectSchema().addProperty(field, schema)));
    }

    private static Schema<?> reference(String name) {
        return new Schema<>().$ref("#/components/schemas/" + name);
    }
}
