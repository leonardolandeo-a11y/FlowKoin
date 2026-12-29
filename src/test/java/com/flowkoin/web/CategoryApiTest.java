package com.flowkoin.web;

import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.service.CategoryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.Answer;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

class CategoryApiTest extends FinancialHttpTest {

    private static final String CATEGORIES = "/api/categories";

    private String category;
    private String foreign;

    @BeforeEach
    void createCategories() throws Exception {
        category = create(owner, "Food", "EXPENSE");
        foreign = create(stranger, "Secret", "EXPENSE");
    }

    // ==========================================
    // CREATION AND QUERIES
    // ==========================================

    @Test
    void shouldCreateCategory() throws Exception {

        MockHttpServletResponse response = post(owner, " Salary ", "INCOME");

        assertEquals(201, response.getStatus());
        JsonNode created = json(response);
        String id = created.get("id").asString();
        assertEquals(path(id), response.getHeader("Location"));
        // Exactly these fields: no user, no entity internals.
        assertEquals(jsonMapper.readTree("""
                {"id": "%s", "name": "Salary", "type": "INCOME", "active": true, "version": 0}
                """.formatted(id)), created);
        assertEquals(created, stored(id));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "                                  | Active, Bonus, Food",
            "?includeInactive=false            | Active, Bonus, Food",
            "?includeInactive=true             | Active, Bonus, Food, Old, Prize",
            "?type=EXPENSE                     | Active, Food",
            "?type=EXPENSE&includeInactive=false | Active, Food",
            "?type=EXPENSE&includeInactive=true  | Active, Food, Old",
            "?type=INCOME                      | Bonus",
            "?type=INCOME&includeInactive=false  | Bonus",
            "?type=INCOME&includeInactive=true   | Bonus, Prize"
    })
    void shouldFilterCategories(String query, String names) throws Exception {

        create(owner, "Active", "EXPENSE");
        create(owner, "Bonus", "INCOME");
        act(create(owner, "Old", "EXPENSE"), "deactivate", 0);
        act(create(owner, "Prize", "INCOME"), "deactivate", 0);

        assertEquals(Arrays.asList(names.split(", ")), names(query == null ? "" : query));
    }

    // By name ignoring case, then by type: a pair that the unique index makes total.
    @Test
    void shouldListInTheSameOrderAlways() throws Exception {

        create(owner, "zoo", "EXPENSE");
        create(owner, "Zebra", "EXPENSE");
        create(owner, "apple", "EXPENSE");
        create(owner, "food", "INCOME");

        JsonNode items = json(owner.get(CATEGORIES)).get("items");
        assertEquals(
                List.of("apple EXPENSE", "Food EXPENSE", "food INCOME", "Zebra EXPENSE", "zoo EXPENSE"),
                items.valueStream().map(item -> item.get("name").asString()
                        + " " + item.get("type").asString()).toList());

        // Rewriting a row moves it in the table, not in the list.
        assertEquals(200, act(category, "deactivate", 0).getStatus());
        assertEquals(200, act(category, "reactivate", 1).getStatus());
        assertEquals(List.of("apple", "Food", "food", "Zebra", "zoo"), names(""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"?type=OTHER", "?type=1", "?type=expense", "?includeInactive=maybe"})
    void shouldRejectInvalidFilter(String query) throws Exception {
        assertProblem(400, owner.get(CATEGORIES + query));
    }

    // ==========================================
    // VALIDATION
    // ==========================================

    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "{", "", "null", "[]",
            "{\"name\": \"\", \"type\": \"EXPENSE\"}",
            "{\"name\": \"  \", \"type\": \"EXPENSE\"}",
            "{\"name\": null, \"type\": \"EXPENSE\"}",
            "{\"name\": \"a\\u0000b\", \"type\": \"EXPENSE\"}",
            "{\"name\": \"New\"}",
            "{\"name\": \"New\", \"type\": null}",
            "{\"name\": \"New\", \"type\": \"TRANSFER\"}",
            "{\"name\": \"New\", \"type\": 1}",
            "{\"name\": \"New\", \"type\": \"EXPENSE\", \"active\": false}",
            "{\"name\": \"New\", \"type\": \"EXPENSE\", \"userId\": \"x\"}"
    })
    void shouldRejectInvalidCreation(String body) throws Exception {
        assertProblem(400, owner.post(CATEGORIES, body));
        assertEquals(2, count("categories"));
    }

    @Test
    void shouldLimitNameLength() throws Exception {
        assertEquals(201, post(owner, "a".repeat(100), "EXPENSE").getStatus());
        assertProblem(400, post(owner, "a".repeat(101), "EXPENSE"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "{", "",
            "{\"name\": \"New\"}",
            "{\"name\": \"New\", \"version\": null}",
            "{\"name\": \"New\", \"version\": -1}",
            "{\"name\": \"New\", \"version\": 0.5}",
            "{\"name\": \"\", \"version\": 0}",
            "{\"name\": \"New\", \"version\": 0, \"type\": \"INCOME\"}"
    })
    void shouldRejectInvalidRename(String body) throws Exception {
        assertProblem(400, owner.put(path(category), body));
        assertEquals("Food", stored(category).get("name").asString());
    }

    // ==========================================
    // CHANGES
    // ==========================================

    @Test
    void shouldRenameCategory() throws Exception {

        // Changing only the case does not conflict with itself.
        JsonNode renamed = json(rename(category, "FOOD", 0));
        assertEquals("FOOD", renamed.get("name").asString());
        assertEquals(1, renamed.get("version").asInt());
        assertEquals(renamed, stored(category));

        assertStale(rename(category, "Meals", 0));
        assertStale(act(category, "deactivate", 0));
        assertEquals(renamed, stored(category));
    }

    @Test
    void shouldRepeatActivationChangesSafely() throws Exception {

        JsonNode inactive = json(act(category, "deactivate", 0));
        assertFalse(inactive.get("active").asBoolean());
        assertEquals(1, inactive.get("version").asInt());
        assertEquals(inactive, json(act(category, "deactivate", 0)));

        JsonNode active = json(act(category, "reactivate", 1));
        assertTrue(active.get("active").asBoolean());
        assertEquals(2, active.get("version").asInt());
        assertEquals(active, json(act(category, "reactivate", 1)));

        // A delayed duplicate must not undo the reactivation.
        assertStale(act(category, "deactivate", 0));
    }

    @Test
    void shouldKeepTransactionsOfChangedCategory() throws Exception {

        String account = json(owner.post("/api/accounts", """
                {"name": "Cash", "type": "CASH", "currency": "PEN", "openingBalance": "100"}
                """)).get("id").asString();
        LocalDate date = LocalDate.of(2026, 12, 5);
        transactionService.registerExpense(ownerId, UUID.fromString(account),
                UUID.fromString(category), BigDecimal.TEN, date, null,
                TransactionStatus.CONFIRMED, null);

        String history = "/api/accounts/" + account
                + "/transactions?startDate=2026-12-01&endDate=2027-01-01";
        JsonNode before = json(owner.get(history));
        assertEquals(category, before.get("items").get(0).get("categoryId").asString());

        assertEquals(200, rename(category, "Meals", 0).getStatus());
        assertEquals(200, act(category, "deactivate", 1).getStatus());

        assertEquals(before, json(owner.get(history)));
        // The identifier in the history still leads to the category.
        assertEquals("Meals", stored(category).get("name").asString());
        assertProblem(405, owner.write(HttpMethod.DELETE, path(category), ""));
    }

    // ==========================================
    // DUPLICATE NAMES
    // ==========================================

    @Test
    void shouldRejectDuplicateName() throws Exception {

        String travel = create(owner, "Travel", "EXPENSE");

        assertDuplicate(post(owner, "fOOD", "EXPENSE"));
        assertDuplicate(rename(travel, "food", 0));
        assertEquals("Travel", stored(travel).get("name").asString());

        // An inactive category keeps its name.
        assertEquals(200, act(category, "deactivate", 0).getStatus());
        assertDuplicate(post(owner, "Food", "EXPENSE"));

        assertEquals(201, post(owner, "Food", "INCOME").getStatus());
    }

    // Otherwise a 409 would reveal which names other people use.
    @Test
    void shouldNotRevealNamesOfOtherUsers() throws Exception {
        assertEquals(201, post(owner, "Secret", "EXPENSE").getStatus());
        assertEquals(200, rename(category, "SECRET 2", 0).getStatus());
        assertEquals(201, post(stranger, "secret 2", "EXPENSE").getStatus());

        // Both now have "Secret", and the conflict is only about the caller's own.
        assertDuplicate(post(owner, "secret", "EXPENSE"));
    }

    // ==========================================
    // CONCURRENCY
    // ==========================================

    @Test
    void shouldCreateNameOnceUnderLoad() throws Exception {
        List<Integer> statuses = inParallel(6, () ->
                post(owner, "Travel", "EXPENSE").getStatus());
        assertEquals(List.of(201, 409, 409, 409, 409, 409), statuses.stream().sorted().toList());
        assertEquals(3, count("categories"));
    }

    @Test
    void shouldAcceptOneOfTwoSimultaneousRenames() throws Exception {
        List<Integer> statuses = inParallel(2,
                () -> rename(category, "Meals", 0).getStatus());
        assertEquals(List.of(200, 409), statuses.stream().sorted().toList());
        assertEquals(1, stored(category).get("version").asInt());
    }

    // Another update lands before the response is written.
    @Test
    void shouldAnswerWithTheStateItProduced() throws Exception {

        Answer<?> answer = invocation -> {
            Object result = invocation.callRealMethod();
            jdbcTemplate.update("UPDATE categories SET name = 'Overwritten', version = version + 1"
                    + " WHERE user_id = ?", ownerId);
            return result;
        };
        CategoryService service = AopTestUtils.getUltimateTargetObject(categoryService);
        doAnswer(answer).when(service).createCategory(any(), any(), any());
        doAnswer(answer).when(service).renameCategory(any(), any(), any(), any());
        doAnswer(answer).when(service).deactivateCategory(any(), any(), any());
        doAnswer(answer).when(service).reactivateCategory(any(), any(), any());

        JsonNode renamed = json(rename(category, "Mine", 0));
        assertEquals("Mine", renamed.get("name").asString());
        assertEquals(1, renamed.get("version").asInt());

        JsonNode inactive = json(act(category, "deactivate", 2));
        assertFalse(inactive.get("active").asBoolean());
        assertEquals(3, inactive.get("version").asInt());

        JsonNode active = json(act(category, "reactivate", 4));
        assertTrue(active.get("active").asBoolean());
        assertEquals(5, active.get("version").asInt());
        assertEquals(6, stored(category).get("version").asInt());

        jdbcTemplate.update("DELETE FROM categories WHERE user_id = ?", ownerId);
        JsonNode created = json(post(owner, "Fresh", "EXPENSE"));
        assertEquals("Fresh", created.get("name").asString());
        assertEquals(0, created.get("version").asInt());
    }

    @Test
    void shouldAnswerServiceUnavailableOnLockTimeout() throws Exception {

        String inactive = create(owner, "Old", "EXPENSE");
        assertEquals(200, act(inactive, "deactivate", 0).getStatus());

        for (Callable<MockHttpServletResponse> change
                : List.<Callable<MockHttpServletResponse>>of(
                        () -> post(owner, "TAKEN", "EXPENSE"),
                        () -> rename(category, "Taken", 0),
                        () -> act(category, "deactivate", 0),
                        () -> act(inactive, "reactivate", 1))) {

            assertBusy(whileOpen(() -> {
                jdbcTemplate.update("""
                        INSERT INTO categories (id, user_id, name, type, is_active, version)
                        VALUES (gen_random_uuid(), ?, 'taken', 'EXPENSE', TRUE, 0)
                        """, ownerId);
                jdbcTemplate.queryForList("SELECT id FROM categories FOR UPDATE");
                // Undone at the end, so that each change starts from the same data.
                jdbcTemplate.update("DELETE FROM categories WHERE name = 'taken'");
            }, change));
        }

        assertEquals(List.of("Food", "Old"), names("?includeInactive=true"));
        assertEquals(200, rename(category, "Taken", 0).getStatus());
    }

    /**
     * PostgreSQL updates the row first and checks the unique name afterwards. Two
     * renames that exchange names deadlock if both are between those steps.
     */
    @Test
    void shouldRollBackBothRenamesAfterDeadlock() throws Exception {

        String travel = create(owner, "Travel", "EXPENSE");
        List<JsonNode> before = List.of(stored(category), stored(travel));

        Queue<String> failures = new ConcurrentLinkedQueue<>();
        doAnswer(invocation -> {
            try {
                return invocation.callRealMethod();
            } catch (RuntimeException exception) {
                failures.add(((SQLException) NestedExceptionUtils.getRootCause(exception)).getSQLState());
                throw exception;
            }
        }).when(AopTestUtils.<CategoryService>getUltimateTargetObject(categoryService))
                .renameCategory(any(), any(), any(), any());

        List<MockHttpServletResponse> responses;
        holdRenamesBeforeNameCheck();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> rename(category, "TRAVEL", 0));
            var second = executor.submit(() -> rename(travel, "FOOD", 0));
            responses = Stream.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))
                    .sorted(Comparator.comparing(MockHttpServletResponse::getStatus)).toList();
        } finally {
            stopHoldingRenames();
        }

        // PostgreSQL aborts one; the other then finds that its name is still taken.
        assertEquals(Set.of("40P01", "23505"), Set.copyOf(failures));
        assertDuplicate(responses.get(0));
        assertBusy(responses.get(1));
        assertEquals(before, List.of(stored(category), stored(travel)));

        // Nothing stays locked, and a free name breaks the cycle.
        assertEquals(200, rename(category, "Swap", 0).getStatus());
        assertEquals(200, rename(travel, "Food", 0).getStatus());
        assertEquals(200, rename(category, "Travel", 1).getStatus());
    }

    // An index is maintained after the row is written, in order of creation. This
    // one waits for both renames, so it must come before the unique index.
    private void holdRenamesBeforeNameCheck() {
        jdbcTemplate.execute("""
                CREATE FUNCTION meet_other_rename(name TEXT) RETURNS TEXT LANGUAGE plpgsql IMMUTABLE AS $$
                BEGIN
                    IF name IN ('FOOD', 'TRAVEL') THEN
                        PERFORM set_config('deadlock_timeout', '50ms', TRUE);
                        PERFORM pg_advisory_xact_lock_shared(4711);
                        FOR i IN 1..5000 LOOP
                            EXIT WHEN (SELECT COUNT(*) FROM pg_locks
                                       WHERE locktype = 'advisory' AND objid = 4711) = 2;
                            PERFORM pg_sleep(0.001);
                        END LOOP;
                    END IF;
                    RETURN name;
                END $$
                """);
        jdbcTemplate.execute("CREATE INDEX meeting_point ON categories (meet_other_rename(name))");
        recreateNameIndex();
    }

    private void stopHoldingRenames() {
        jdbcTemplate.execute("DROP INDEX IF EXISTS meeting_point");
        jdbcTemplate.execute("DROP FUNCTION IF EXISTS meet_other_rename");
    }

    private void recreateNameIndex() {
        String definition = jdbcTemplate.queryForObject(
                "SELECT pg_get_indexdef('uk_category_user_lower_name_type'::regclass)", String.class);
        transactionTemplate.executeWithoutResult(status -> {
            jdbcTemplate.execute("DROP INDEX uk_category_user_lower_name_type");
            jdbcTemplate.execute(definition);
        });
    }

    @Test
    void shouldNotRunExtraQueries() throws Exception {

        create(owner, "Travel", "EXPENSE");
        create(owner, "Salary", "INCOME");

        // One of them checks the user behind the session.
        assertEquals(2, statements(() -> owner.get(CATEGORIES)));
        assertEquals(2, statements(() -> owner.get(path(category))));
        // Select and update, with no read after the update.
        assertEquals(3, statements(() -> rename(category, "Meals", 0)));
        assertEquals(3, statements(() -> act(category, "deactivate", 1)));
    }

    // ==========================================
    // ACCESS
    // ==========================================

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "GET  |             |",
            "PUT  |             | {\"name\": \"x\", \"version\": 0}",
            "POST | /deactivate | {\"version\": 0}",
            "POST | /reactivate | {\"version\": 0}"
    })
    void shouldHideForeignCategoriesAndRequireLogin(String method, String suffix, String body)
            throws Exception {

        String tail = suffix == null ? "" : suffix;
        String missing = UUID.randomUUID().toString();

        MockHttpServletResponse foreignResponse = send(owner, method, path(foreign) + tail, body);
        MockHttpServletResponse missingResponse = send(owner, method, path(missing) + tail, body);

        assertEquals("Category not found",
                assertProblem(404, foreignResponse).get("detail").asString());
        assertEquals(missingResponse.getContentAsString().replace(missing, foreign),
                foreignResponse.getContentAsString());
        assertProblem(401, send(client(), method, path(category) + tail, body));

        JsonNode untouched = json(stranger.get(path(foreign)));
        assertEquals("Secret", untouched.get("name").asString());
        assertEquals(0, untouched.get("version").asInt());
    }

    @Test
    void shouldRequireLoginForCollection() throws Exception {
        assertProblem(401, client().get(CATEGORIES));
        assertProblem(401, client().post(CATEGORIES, "{}"));
        assertEquals(List.of("Food"), names("?includeInactive=true"));
    }

    @ParameterizedTest
    @CsvSource({"POST,", "PUT,/{id}", "POST,/{id}/deactivate", "POST,/{id}/reactivate"})
    void shouldRequireCsrfToken(String method, String suffix) throws Exception {
        String path = CATEGORIES + (suffix == null ? "" : suffix.replace("{id}", category));
        assertProblem(403, mockMvc.perform(
                MockMvcRequestBuilders.request(HttpMethod.valueOf(method), path)
                        .cookie(owner.session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")).andReturn().getResponse());
    }

    // ==========================================
    // HELPERS
    // ==========================================

    private static String path(String id) {
        return CATEGORIES + "/" + id;
    }

    private MockHttpServletResponse post(Client client, String name, String type) throws Exception {
        return client.post(CATEGORIES, "{\"name\": \"%s\", \"type\": \"%s\"}".formatted(name, type));
    }

    private String create(Client client, String name, String type) throws Exception {
        MockHttpServletResponse response = post(client, name, type);
        assertEquals(201, response.getStatus(), response.getContentAsString());
        return json(response).get("id").asString();
    }

    private MockHttpServletResponse rename(String id, String name, int version) throws Exception {
        return owner.put(path(id), "{\"name\": \"%s\", \"version\": %d}".formatted(name, version));
    }

    private MockHttpServletResponse act(String id, String action, int version) throws Exception {
        return owner.post(path(id) + "/" + action, "{\"version\": %d}".formatted(version));
    }

    private JsonNode stored(String id) throws Exception {
        return json(owner.get(path(id)));
    }

    private List<String> names(String query) throws Exception {
        return json(owner.get(CATEGORIES + query)).get("items").valueStream()
                .map(item -> item.get("name").asString()).toList();
    }

    // The whole body: not the conflicting name, its identifier or its owner.
    private void assertDuplicate(MockHttpServletResponse response) throws Exception {
        assertEquals(jsonMapper.readTree("""
                {"type": "urn:flowkoin:problem:duplicate-category", "title": "Conflict", "status": 409,
                 "detail": "You already have a category with this name and type; it may be inactive"}
                """), assertProblem(409, response));
    }
}
