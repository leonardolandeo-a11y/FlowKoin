package com.flowkoin.web;

import com.flowkoin.exception.HashingCapacityExceededException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

class HashingCapacityTest extends AuthenticationHttpTest {

    @MockitoSpyBean
    private PasswordEncoder passwordEncoder;

    @Test
    void shouldAnswerServiceUnavailableWhenHashingIsFull() throws Exception {

        doThrow(new HashingCapacityExceededException(Duration.ofSeconds(1)))
                .when(passwordEncoder).matches(any(), any());

        MockHttpServletResponse response = client().post("/api/auth/login",
                "{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, PASSWORD));

        assertEquals(503, response.getStatus());
        assertEquals("1", response.getHeader("Retry-After"));
        assertEquals("application/problem+json", response.getContentType());
        assertNull(response.getCookie(SESSION));
    }
}
