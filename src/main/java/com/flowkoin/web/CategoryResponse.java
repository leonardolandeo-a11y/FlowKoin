package com.flowkoin.web;

import com.flowkoin.model.category.Category;
import com.flowkoin.model.category.CategoryType;

import java.util.UUID;

record CategoryResponse(UUID id, String name, CategoryType type, boolean active, Long version) {

    static CategoryResponse from(Category category) {
        return new CategoryResponse(
                category.getId(), category.getName(), category.getType(),
                category.isActive(), category.getVersion()
        );
    }
}
