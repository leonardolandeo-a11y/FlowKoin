package com.flowkoin.service;

import com.flowkoin.exception.InvalidRequestException;
import com.flowkoin.exception.ResourceNotFoundException;
import com.flowkoin.model.user.User;
import com.flowkoin.repository.UserRepository;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/** Checks shared by the account, category and bill services. */
final class ServiceRequests {

    static final int MAX_PAGE_SIZE = 100;

    private ServiceRequests() {}

    // Unsorted: each query defines its own total order.
    static PageRequest page(int page, int size) {

        if (page < 0) {
            throw new InvalidRequestException("Page cannot be negative");
        }

        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidRequestException(
                    "Page size must be between 1 and " + MAX_PAGE_SIZE
            );
        }

        return PageRequest.of(page, size);
    }

    // startDate is inclusive and endDate exclusive.
    static void requirePeriod(LocalDate startDate, LocalDate endDate) {

        Objects.requireNonNull(startDate, "Start date is required");
        Objects.requireNonNull(endDate, "End date is required");

        if (!startDate.isBefore(endDate)) {
            throw new InvalidRequestException("Start date must be before end date");
        }
    }

    static User activeUser(UserRepository userRepository, UUID userId) {

        Objects.requireNonNull(userId, "User is required");

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        if (!user.isActive()) {
            throw new IllegalStateException("User is inactive");
        }

        return user;
    }
}
