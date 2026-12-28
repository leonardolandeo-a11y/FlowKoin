package com.flowkoin.config;

import com.flowkoin.service.AuthenticatedUser;
import com.flowkoin.service.AuthenticationService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Drops a session that is too old or no longer matches its user. The request
 * continues as anonymous, so a stale cookie does not block a new login.
 * Not a bean: it must only run inside the security filter chain.
 */
class SessionValidationFilter extends OncePerRequestFilter {

    private final AuthenticationService authenticationService;
    private final Clock clock;

    private final Duration maxLifetime;

    SessionValidationFilter(
            AuthenticationService authenticationService,
            Clock clock,
            Duration maxLifetime
    ) {
        this.maxLifetime = maxLifetime;
        this.authenticationService = authenticationService;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain
    ) throws ServletException, IOException {

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication != null
                && authentication.getPrincipal() instanceof AuthenticatedUser user) {

            HttpSession session = request.getSession(false);

            if (session != null
                    && (isTooOld(session) || !authenticationService.isCurrent(user))) {
                session.invalidate();
                SecurityContextHolder.clearContext();
            }
        }

        chain.doFilter(request, response);
    }

    private boolean isTooOld(HttpSession session) {
        Instant end = Instant.ofEpochMilli(session.getCreationTime()).plus(maxLifetime);
        return !clock.instant().isBefore(end);
    }
}
