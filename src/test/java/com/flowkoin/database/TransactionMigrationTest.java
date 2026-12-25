package com.flowkoin.database;

import com.flowkoin.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Migrates a separate schema that already holds V4 data. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TransactionMigrationTest {

    private static final String SCHEMA = "legacy_migration";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final UUID userId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();

    private void migrateTo(String version) {
        Flyway.configure()
                .dataSource(dataSource)
                .schemas(SCHEMA)
                .locations("classpath:db/migration")
                .target(version)
                .load()
                .migrate();
    }

    private UUID insertLegacy(String status) {

        UUID id = UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO legacy_migration.transactions (
                    id, user_id, account_id, type, amount, currency, source, status,
                    transaction_date, created_at
                )
                VALUES (?, ?, ?, 'INCOME', 1, 'PEN', 'MANUAL', ?, CURRENT_DATE, NOW())
                """, id, userId, accountId, status);

        return id;
    }

    @BeforeEach
    void setUp() {

        migrateTo("4");

        jdbcTemplate.update("""
                INSERT INTO legacy_migration.users
                    (id, name, email, password_hash, default_currency, active, created_at)
                VALUES (?, 'Test', 'legacy@example.com', 'hash', 'PEN', TRUE, NOW())
                """, userId);
        jdbcTemplate.update("""
                INSERT INTO legacy_migration.accounts
                    (id, user_id, name, type, currency, opening_balance, is_active, created_at)
                VALUES (?, ?, 'Cash', 'CASH', 'PEN', 0, TRUE, NOW())
                """, accountId, userId);
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.execute("DROP SCHEMA legacy_migration CASCADE");
    }

    @Test
    void shouldMarkLegacyRowsWithoutInventingTimestamps() {

        UUID pending = insertLegacy("PENDING");
        UUID confirmed = insertLegacy("CONFIRMED");
        UUID reversed = insertLegacy("REVERSED");

        migrateTo("latest");

        assertAudit(pending, false);
        assertAudit(confirmed, true);
        assertAudit(reversed, true);

        // A legacy confirmed row can still be reversed.
        assertEquals(1, jdbcTemplate.update("""
                UPDATE legacy_migration.transactions
                SET status = 'REVERSED', reversed_at = NOW(), reversal_reason = 'Mistake'
                WHERE id = ?
                """, confirmed));

        // New rows have no such exception.
        assertThrows(DataIntegrityViolationException.class, () -> insertLegacy("CONFIRMED"));
        assertThrows(DataIntegrityViolationException.class, () -> insertLegacy("REVERSED"));
    }

    private void assertAudit(UUID id, boolean legacy) {

        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT legacy_audit, confirmed_at, reversed_at
                FROM legacy_migration.transactions
                WHERE id = ?
                """, id);

        assertEquals(legacy, row.get("legacy_audit"));
        assertNull(row.get("confirmed_at"));
        assertNull(row.get("reversed_at"));
    }
}
