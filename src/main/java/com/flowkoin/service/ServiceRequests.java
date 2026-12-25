package com.flowkoin.service;

import com.flowkoin.model.user.User;
import com.flowkoin.repository.UserRepository;
import org.springframework.data.domain.PageRequest;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;

/** Checks shared by the account, category and bill services. */
final class ServiceRequests {

    static final int MAX_PAGE_SIZE = 100;

    private ServiceRequests() {}

    // Unsorted: each query defines its own total order.
    static PageRequest page(int page, int size) {

        if (page < 0) {
            throw new IllegalArgumentException("Page cannot be negative");
        }

        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException(
                    "Page size must be between 1 and " + MAX_PAGE_SIZE
            );
        }

        return PageRequest.of(page, size);
    }

    static User activeUser(UserRepository userRepository, UUID userId) {

        Objects.requireNonNull(userId, "User is required");

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new NoSuchElementException("User not found"));

        if (!user.isActive()) {
            throw new IllegalStateException("User is inactive");
        }

        return user;
    }
}
