package com.flowkoin.service;

import org.springframework.security.core.AuthenticatedPrincipal;

import java.io.Serializable;
import java.util.UUID;

/** Identity kept in the session. Its name is the key used to find a user's sessions. */
public record AuthenticatedUser(UUID userId) implements AuthenticatedPrincipal, Serializable {

    @Override
    public String getName() {
        return userId.toString();
    }
}
