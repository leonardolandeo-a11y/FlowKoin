package com.flowkoin.database;

import com.flowkoin.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Migrates a separate schema that already holds V7 data. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class CategoryMigrationTest {

    private static final String SCHEMA = "category_migration";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final UUID userId = UUID.randomUUID();

    private void migrateTo(String version) {
        Flyway.configure()
                .dataSource(dataSource)
                .schemas(SCHEMA)
                .locations("classpath:db/migration")
                .target(version)
                .load()
                .migrate();
    }

    private void insertCategory(String name) {
        jdbcTemplate.update("""
                INSERT INTO category_migration.categories (id, user_id, name, type, is_active)
                VALUES (?, ?, ?, 'EXPENSE', TRUE)
                """, UUID.randomUUID(), userId, name);
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.execute("DROP SCHEMA category_migration CASCADE");
    }

    @Test
    void shouldStopOnNearDuplicatesAndSucceedOnceRenamed() {

        migrateTo("7");
        jdbcTemplate.update("""
                INSERT INTO category_migration.users
                    (id, name, email, password_hash, default_currency, active, created_at)
                VALUES (?, 'Test', 'legacy@example.com', 'hash', 'PEN', TRUE, NOW())
                """, userId);
        insertCategory("Food");
        insertCategory("food");

        assertThrows(FlywayException.class, () -> migrateTo("8"));
        assertEquals(List.of("Food", "food"), jdbcTemplate.queryForList("""
                SELECT name FROM category_migration.categories ORDER BY name COLLATE "C"
                """, String.class));

        jdbcTemplate.update("""
                UPDATE category_migration.categories SET name = 'Meals' WHERE name = 'food'
                """);
        migrateTo("8");

        assertThrows(DuplicateKeyException.class, () -> insertCategory("FOOD"));
    }
}
