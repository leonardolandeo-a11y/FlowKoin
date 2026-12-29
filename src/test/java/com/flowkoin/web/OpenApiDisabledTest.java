package com.flowkoin.web;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.*;

/** The configuration as it ships: nothing here turns the document on or off. */
@TestPropertySource(inheritProperties = false, properties = "flowkoin.security.registration-enabled=true")
class OpenApiDisabledTest extends AuthenticationHttpTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config", "/v3/api-docs/default",
            "/swagger-ui.html", "/swagger-ui/index.html"
    })
    void shouldNotServeDocument(String path) throws Exception {

        assertNull(documentation.getIfAvailable());
        assertEquals(401, client().get(path).getStatus());

        Client client = client();
        client.register(email, PASSWORD);
        client.login(email, PASSWORD);
        assertEquals(404, client.get(path).getStatus());
    }
}
