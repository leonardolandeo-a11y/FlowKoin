package com.flowkoin.web;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

import static org.junit.jupiter.api.Assertions.*;

/** Each user has one PEN bank account. */
abstract class AccountHttpTest extends FinancialHttpTest {

    static final String ACCOUNTS = "/api/accounts";

    String account;
    String foreign;

    @BeforeEach
    void createAccounts() throws Exception {
        account = create(owner, "Savings", "1000");
        foreign = create(stranger, "Foreign", "1000");
    }

    String create(Client client, String name, String openingBalance) throws Exception {
        MockHttpServletResponse response = client.post(ACCOUNTS, """
                {"name": "%s", "type": "BANK", "currency": "PEN", "openingBalance": "%s"}
                """.formatted(name, openingBalance));
        assertEquals(201, response.getStatus(), response.getContentAsString());
        return json(response).get("id").asString();
    }

    JsonNode stored(String id) throws Exception {
        return json(owner.get(ACCOUNTS + "/" + id));
    }
}
