package com.flowkoin.web;

import com.flowkoin.service.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
class SessionManager {

    private final SecurityContextRepository securityContextRepository;
    private final CookieCsrfTokenRepository csrfTokenRepository;
    private final FindByIndexNameSessionRepository<?> sessionRepository;

    SessionManager(
            SecurityContextRepository securityContextRepository,
            CookieCsrfTokenRepository csrfTokenRepository,
            FindByIndexNameSessionRepository<?> sessionRepository
    ) {
        this.securityContextRepository = securityContextRepository;
        this.csrfTokenRepository = csrfTokenRepository;
        this.sessionRepository = sessionRepository;
    }

    // Always a new session: an ID known before the login must not become
    // an authenticated one.
    void start(AuthenticatedUser user, HttpServletRequest request, HttpServletResponse response) {

        HttpSession previous = request.getSession(false);

        if (previous != null) {
            previous.invalidate();
        }

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, List.of())
        );
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);

        csrfTokenRepository.saveToken(
                csrfTokenRepository.generateToken(request), request, response
        );
    }

    // Closes every session of the user, then opens a new one for this client.
    void restart(AuthenticatedUser user, HttpServletRequest request, HttpServletResponse response) {
        sessionRepository.findByPrincipalName(user.getName())
                .keySet()
                .forEach(sessionRepository::deleteById);
        start(user, request, response);
    }
}
