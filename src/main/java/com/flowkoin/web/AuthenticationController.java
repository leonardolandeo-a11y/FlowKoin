package com.flowkoin.web;

import com.flowkoin.model.user.User;
import com.flowkoin.service.AuthenticatedUser;
import com.flowkoin.service.AuthenticationService;
import com.flowkoin.web.AuthenticationRequests.Login;
import com.flowkoin.web.AuthenticationRequests.PasswordChange;
import com.flowkoin.web.AuthenticationRequests.Registration;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Logout is handled by the security filter chain. */
@RestController
@RequestMapping("/api/auth")
class AuthenticationController {

    private final AuthenticationService authenticationService;
    private final SessionManager sessionManager;

    AuthenticationController(
            AuthenticationService authenticationService,
            SessionManager sessionManager
    ) {
        this.authenticationService = authenticationService;
        this.sessionManager = sessionManager;
    }

    record RegisteredUser(UUID id) {}

    // Does not log in: the client calls login next.
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    RegisteredUser register(
            @Valid @RequestBody Registration body,
            HttpServletRequest request
    ) {
        return new RegisteredUser(authenticationService.register(
                body.name(), body.email(), body.password(), body.defaultCurrency(),
                request.getRemoteAddr()
        ));
    }

    @PostMapping("/login")
    UserResponse login(
            @Valid @RequestBody Login body,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        AuthenticatedUser user = authenticationService.login(
                body.email(), body.password(), request.getRemoteAddr()
        );
        User account = authenticationService.confirmLogin(user);
        sessionManager.start(user, request, response);

        return UserResponse.from(account);
    }

    @GetMapping("/me")
    UserResponse me(@AuthenticationPrincipal AuthenticatedUser user) {
        return UserResponse.from(authenticationService.getUser(user.userId()));
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody PasswordChange body,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        AuthenticatedUser updated = authenticationService.changePassword(
                user.userId(), body.currentPassword(), body.newPassword(), request.getRemoteAddr()
        );
        sessionManager.restart(updated, request, response);
    }
}
