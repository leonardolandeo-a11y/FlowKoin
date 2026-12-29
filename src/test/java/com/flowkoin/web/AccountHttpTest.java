package com.flowkoin.web;

import com.flowkoin.service.AccountService;
import com.flowkoin.service.TransactionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.ZoneId;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Two users, each with one PEN bank account. The zone is far from UTC and from
 * the default one, so a date taken from the wrong clock is noticed.
 */
@TestPropertySource(properties = {
        "flowkoin.time-zone=Pacific/Kiritimati",
        "flowkoin.financial.lock-timeout=300ms",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "logging.level.org.hibernate.session.metrics=OFF"
})
abstract class AccountHttpTest extends AuthenticationHttpTest {

    static final ZoneId ZONE = ZoneId.of("Pacific/Kiritimati");
    static final String ACCOUNTS = "/api/accounts";

    @MockitoSpyBean
    AccountService accountService;

    @Autowired
    TransactionService transactionService;

    @Autowired
    JsonMapper jsonMapper;

    Client owner;
    Client stranger;
    UUID ownerId;
    String account;
    String foreign;

    @BeforeEach
    void createAccounts() throws Exception {
        owner = loggedIn();
        ownerId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = ?", UUID.class, email);
        account = create(owner, "Savings", "1000");

        String other = UUID.randomUUID() + "@example.com";
        assertEquals(201, client().register(other, PASSWORD));
        stranger = client();
        assertEquals(200, stranger.login(other, PASSWORD));
        foreign = create(stranger, "Foreign", "1000");
    }

    @AfterEach
    void deleteAccounts() {
        for (String table : new String[]{"transactions", "accounts"}) {
            jdbcTemplate.update("DELETE FROM " + table);
        }
    }

    String create(Client client, String name, String openingBalance) throws Exception {
        MockHttpServletResponse response = client.post(ACCOUNTS, """
                {"name": "%s", "type": "BANK", "currency": "PEN", "openingBalance": "%s"}
                """.formatted(name, openingBalance));
        assertEquals(201, response.getStatus(), response.getContentAsString());
        return json(response).get("id").asString();
    }

    JsonNode json(MockHttpServletResponse response) throws Exception {
        return jsonMapper.readTree(response.getContentAsString());
    }

    JsonNode stored(String id) throws Exception {
        return json(owner.get(ACCOUNTS + "/" + id));
    }

    JsonNode assertProblem(int status, MockHttpServletResponse response) throws Exception {
        assertEquals(status, response.getStatus(), response.getContentAsString());
        assertEquals("application/problem+json", response.getContentType());
        JsonNode problem = json(response);
        assertEquals(status, problem.get("status").asInt());
        return problem;
    }
}
