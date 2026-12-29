package com.flowkoin.web;

import com.flowkoin.model.category.CategoryType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

final class CategoryRequests {

    private CategoryRequests() {}

    @Schema(name = "CategoryCreation")
    record Creation(@NotBlank @Size(max = 100) String name, @NotNull CategoryType type) {}

    @Schema(name = "CategoryDetails")
    record Details(@NotBlank @Size(max = 100) String name, @NotNull @Min(0) Long version) {}
}
