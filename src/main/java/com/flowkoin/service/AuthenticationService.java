package com.flowkoin.service;

import com.flowkoin.exception.DuplicateEmailException;
import com.flowkoin.exception.InvalidCredentialsException;
import com.flowkoin.exception.InvalidPasswordException;
import com.flowkoin.exception.RegistrationDisabledException;
import com.flowkoin.exception.ResourceNotFoundException;
import com.flowkoin.model.user.User;
import com.flowkoin.repository.UserRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Methods are deliberately not transactional: a password check takes a large
 * fraction of a second and must not hold a database connection.
 */
@Service
public class AuthenticationService {

    private static final int MIN_PASSWORD_LENGTH = 12;
    private static final int MAX_PASSWORD_BYTES = 72;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptLimiter attemptLimiter;
    private final RegistrationAttemptLimiter registrationLimiter;
    private final boolean registrationEnabled;
    private final String unknownUserHash;

    AuthenticationService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            LoginAttemptLimiter attemptLimiter,
            RegistrationAttemptLimiter registrationLimiter,
            SecurityProperties properties
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.attemptLimiter = attemptLimiter;
        this.registrationLimiter = registrationLimiter;
        this.registrationEnabled = properties.registrationEnabled();
        this.unknownUserHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    // ==========================================
    // REGISTRATION
    // ==========================================

    public UUID register(
            String name,
            String email,
            String password,
            String defaultCurrency,
            String ipAddress
    ) {

        if (!registrationEnabled) {
            throw new RegistrationDisabledException();
        }

        requireAcceptablePassword(password);
        registrationLimiter.start(ipAddress);

        try {
            return userRepository.saveAndFlush(
                    new User(name, email, passwordEncoder.encode(password), defaultCurrency)
            ).getId();
        } catch (DataIntegrityViolationException exception) {

            // The constraint also decides between simultaneous registrations.
            if (exception.getCause() instanceof ConstraintViolationException violation
                    && "uk_users_email".equals(violation.getConstraintName())) {
                throw new DuplicateEmailException(exception);
            }

            throw exception;
        }
    }

    // ==========================================
    // LOGIN
    // ==========================================

    // Unknown email, wrong password and inactive user are indistinguishable,
    // both in the error and in the hashing work done.
    public AuthenticatedUser login(String email, String password, String ipAddress) {

        Objects.requireNonNull(password, "Password is required");
        String normalizedEmail = User.normalizeEmail(email);

        attemptLimiter.start(normalizedEmail, ipAddress);

        Optional<User> user = userRepository.findByEmail(normalizedEmail);
        boolean matches = matches(
                password, user.map(User::getPasswordHash).orElse(unknownUserHash)
        );

        if (user.isEmpty() || !matches || !user.get().isActive()) {
            throw new InvalidCredentialsException();
        }

        attemptLimiter.succeed(normalizedEmail, ipAddress);

        // The version comes from the same row as the verified hash, so a login
        // that overlaps a password change yields an already outdated session.
        return principalOf(user.get());
    }

    // ==========================================
    // CURRENT USER
    // ==========================================

    // Call as late as possible, before opening the session: a password change or
    // deactivation committed while the password was being checked fails the login.
    public User confirmLogin(AuthenticatedUser principal) {

        User user = getUser(principal.userId());

        if (!user.isActive() || user.getCredentialVersion() != principal.credentialVersion()) {
            throw new InvalidCredentialsException();
        }

        return user;
    }

    public boolean isCurrent(AuthenticatedUser user) {
        return userRepository.existsByIdAndActiveTrueAndCredentialVersion(
                user.userId(), user.credentialVersion()
        );
    }

    public User getUser(UUID userId) {
        return userRepository.findById(Objects.requireNonNull(userId, "User is required"))
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
    }

    // Counts as a login attempt, so an open session cannot be used to guess
    // the password. The user version rejects a second simultaneous change.
    public AuthenticatedUser changePassword(
            UUID userId,
            String currentPassword,
            String newPassword,
            String ipAddress
    ) {

        Objects.requireNonNull(currentPassword, "Current password is required");
        requireAcceptablePassword(newPassword);

        User user = getUser(userId);
        attemptLimiter.start(user.getEmail(), ipAddress);

        if (!matches(currentPassword, user.getPasswordHash())) {
            throw new InvalidPasswordException("Current password is incorrect");
        }

        attemptLimiter.succeed(user.getEmail(), ipAddress);

        if (newPassword.equals(currentPassword)) {
            throw new InvalidPasswordException("New password must be different");
        }

        user.changePasswordHash(passwordEncoder.encode(newPassword));
        userRepository.saveAndFlush(user);

        return principalOf(user);
    }

    private static AuthenticatedUser principalOf(User user) {
        return new AuthenticatedUser(user.getId(), user.getCredentialVersion());
    }

    // ==========================================
    // PASSWORD POLICY
    // ==========================================

    private void requireAcceptablePassword(String password) {

        Objects.requireNonNull(password, "Password is required");

        if (password.isBlank()
                || password.codePointCount(0, password.length()) < MIN_PASSWORD_LENGTH) {
            throw new InvalidPasswordException(
                    "Password must have at least " + MIN_PASSWORD_LENGTH + " characters"
            );
        }

        if (isTooLong(password)) {
            throw new InvalidPasswordException(
                    "Password must not exceed " + MAX_PASSWORD_BYTES + " bytes"
            );
        }
    }

    // BCrypt ignores everything after 72 bytes, so a longer value could match
    // a password that is only its beginning.
    private boolean matches(String password, String hash) {
        return !isTooLong(password) && passwordEncoder.matches(password, hash);
    }

    private static boolean isTooLong(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES;
    }
}
