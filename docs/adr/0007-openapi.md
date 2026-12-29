# ADR 0007: OpenAPI document

- **Status:** accepted
- **Date:** 2026-12-29

## Context

A TypeScript client will be generated from the API, so its description must be precise: which fields can be `null`,
which errors to expect, how to send amounts. A description that nobody checks becomes false with time.

## Decisions

### 1. Generated with springdoc

`springdoc-openapi-starter-webmvc-api` 3.3.1 reads the controllers and the records they use, and produces OpenAPI 3.1.
It is the variant without Swagger UI. It adds eight libraries, none of them Jackson 2.

- *Rejected:* writing the document by hand, which duplicates every endpoint.
- *Rejected:* Spring REST Docs, which does not produce OpenAPI.

### 2. Off by default, and never public

`springdoc.api-docs.enabled` is `false`, and `true` only in the `local` profile. While off, no bean of the
documentation exists and its addresses give 404. While on, the document requires a login like any other endpoint,
because `SecurityConfiguration` does not mention it. Enabling it by mistake therefore does not publish it.

### 3. Where each fact comes from

| Fact | Source |
|---|---|
| Paths, parameters, types, required fields and limits | Signatures and validation annotations |
| Operation ID, summary, schema name, nullable fields | Swagger annotations next to the code |
| Conflicts that an operation can return | `@Problems` on the controller method |
| Session, CSRF and common errors | `OpenApiConfiguration`, deduced from the signature |
| Logout | `OpenApiConfiguration`: a security filter handles it, not a controller |

`ProblemType` lists the problem types and their status. The error handler and the document share it.
*Rejected:* listing every response with annotations, which repeats the same ten errors on each endpoint.

### 4. Stable names

- Operation IDs are written out. The generated ones, such as `create_1`, depend on the order of the controllers.
- Records with the same simple name share one schema in springdoc: creating an account was described with the fields
  of a category. Request records have explicit schema names, and a test compares each schema with its record.

### 5. Schemas

- **Requests** reject unknown fields (`additionalProperties: false`), as Jackson does here.
- **Responses** list every field as required, because they are always written, some as `null`. They are not closed, so
  that adding a field stays compatible.
- **Amounts** in responses are strings with four decimals. In requests they are a string or a number, since the API
  accepts both; the description recommends strings because many clients round numbers. `MoneySchema` only takes part
  in generating the document and does not touch Jackson.
- Patterns are anchored, because Bean Validation matches the whole text and JSON Schema any part of it.

### 6. Session and CSRF

Three schemes: the `session` cookie, and the `csrfCookie` and `csrfHeader` that must match. An operation lists those
that it needs together:

| Operations | Schemes |
|---|---|
| Reads | `session` |
| Writes | `session`, `csrfCookie`, `csrfHeader` |
| Register, login and logout | `csrfCookie`, `csrfHeader` |

Logout does not need a session: ending one that has already expired also succeeds.

### 7. The tests keep it true

- The shared HTTP test client compares **every response of the existing tests** with the document: status, headers,
  media type, fields, nullability and problem type. An endpoint that changes without its description fails.
- Other tests read a rule in the document and try it: access without session or token, and each request field missing,
  null or unknown.
- The checker, `ApiDocument`, supports only the keywords used here. *Rejected:* a JSON Schema library, a dependency
  for about ten keywords, and one that would accept undocumented fields.

## Consequences

- A new endpoint needs an operation ID, a summary and its conflicts. The tests say which one is missing.
- The checker sees only what the tests exercise. A documented error that never happens goes unnoticed.
- Rules that depend on several fields or on data, such as the category type, are not in the schemas.
- The version of the document is written by hand.
- No copy is kept in the repository. It would show contract changes in each pull request, and is worth adding once a
  client is generated from it.