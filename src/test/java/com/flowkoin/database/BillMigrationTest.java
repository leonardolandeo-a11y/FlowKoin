package com.flowkoin.database;

import com.flowkoin.TestcontainersConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Migrates a separate schema that already holds V8 data. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class BillMigrationTest {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private void migrateTo(String version) {
        Flyway.configure()
                .dataSource(dataSource)
                .schemas("bill_migration")
                .locations("classpath:db/migration")
                .target(version)
                .load()
                .migrate();
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.execute("DROP SCHEMA bill_migration CASCADE");
    }

    @Test
    void shouldKeepExistingBillsActive() {

        UUID userId = UUID.randomUUID();

        migrateTo("8");
        jdbcTemplate.update("""
                INSERT INTO bill_migration.users
                    (id, name, email, password_hash, default_currency, active, created_at)
                VALUES (?, 'Test', 'legacy@example.com', 'hash', 'PEN', TRUE, NOW())
                """, userId);
        jdbcTemplate.update("""
                INSERT INTO bill_migration.bills
                    (id, user_id, name, total_amount, currency, created_at)
                VALUES (?, ?, 'Rent', 500, 'PEN', NOW())
                """, UUID.randomUUID(), userId);

        migrateTo("9");

        assertEquals(1, jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM bill_migration.bills
                WHERE total_amount = 500 AND cancelled_at IS NULL AND cancellation_reason IS NULL
                """, Integer.class));
    }
}
