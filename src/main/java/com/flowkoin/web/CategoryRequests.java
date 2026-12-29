package com.flowkoin.web;

import com.flowkoin.model.category.CategoryType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

final class CategoryRequests {

    private CategoryRequests() {}

    record Creation(@NotBlank @Size(max = 100) String name, @NotNull CategoryType type) {}

    record Details(@NotBlank @Size(max = 100) String name, @NotNull @Min(0) Long version) {}
}
