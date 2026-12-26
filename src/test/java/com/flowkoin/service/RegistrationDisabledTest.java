package com.flowkoin.service;

import com.flowkoin.exception.RegistrationDisabledException;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertThrows;

class RegistrationDisabledTest {

    @Test
    void shouldRejectRegistrationBeforeTouchingTheDatabase() {

        AuthenticationService service = new AuthenticationService(
                null, new BCryptPasswordEncoder(4), null, false);

        assertThrows(RegistrationDisabledException.class,
                () -> service.register("Test", "a@example.com", "correct horse battery", "PEN"));
    }
}
