package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SecurityErrorResponseTest extends AuthenticationHttpTest {

    @Test
    void shouldDescribeMissingAuthentication() throws Exception {
        assertProblem(401, client().get("/api/auth/me"));
    }

    @Test
    void shouldDescribeMissingCsrfToken() throws Exception {
        String login = "{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, PASSWORD);

        assertProblem(403, mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(login))
                .andReturn().getResponse());
    }

    @Test
    void shouldSayWhenToRetryLogin() throws Exception {
        for (int i = 0; i < 5; i++) {
            client().login(email, "wrong password");
        }

        MockHttpServletResponse response = client().post("/api/auth/login",
                "{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, PASSWORD));

        assertProblem(429, response);
        assertEquals("900", response.getHeader("Retry-After"));
    }

    @Test
    void shouldSayWhenToRetryRegistration() throws Exception {
        for (int i = 0; i < 4; i++) {
            client().register(UUID.randomUUID() + "@example.com", PASSWORD);
        }

        // The fifth was the registration done before each test.
        MockHttpServletResponse response = client().post("/api/auth/register", """
                {"name": "Test", "email": "late@example.com", "password": "%s", "defaultCurrency": "PEN"}
                """.formatted(PASSWORD));

        assertProblem(429, response);
        assertEquals("3600", response.getHeader("Retry-After"));
    }

    private static void assertProblem(int status, MockHttpServletResponse response) throws Exception {
        assertEquals(status, response.getStatus());
        assertEquals("application/problem+json", response.getContentType());
        assertTrue(response.getContentAsString().contains("\"status\":" + status));
    }
}
