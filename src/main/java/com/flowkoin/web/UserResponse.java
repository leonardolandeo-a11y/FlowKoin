package com.flowkoin.web;

import com.flowkoin.model.user.User;

import java.util.UUID;

record UserResponse(UUID id, String name, String email, String defaultCurrency) {

    static UserResponse from(User user) {
        return new UserResponse(
                user.getId(), user.getName(), user.getEmail(), user.getDefaultCurrency()
        );
    }
}
