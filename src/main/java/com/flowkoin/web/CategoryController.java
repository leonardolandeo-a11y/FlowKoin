package com.flowkoin.web;

import com.flowkoin.model.category.CategoryType;
import com.flowkoin.service.AuthenticatedUser;
import com.flowkoin.service.CategoryService;
import com.flowkoin.web.CategoryRequests.Creation;
import com.flowkoin.web.CategoryRequests.Details;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

/** The contract is described in docs/adr/0005-category-api.md. */
@Tag(name = "Categories")
@RestController
@RequestMapping("/api/categories")
class CategoryController {

    private final CategoryService categoryService;

    CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    // Repeating it gives 409, not the category created before.
    @Operation(operationId = "createCategory", summary = "Create a category")
    @Problems(ProblemType.DUPLICATE_CATEGORY)
    @PostMapping
    ResponseEntity<CategoryResponse> create(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody Creation body
    ) {
        CategoryResponse created = CategoryResponse.from(
                categoryService.createCategory(user.userId(), body.name(), body.type()));

        return ResponseEntity.created(URI.create("/api/categories/" + created.id())).body(created);
    }

    @Operation(operationId = "listCategories", summary = "List the categories of the user")
    @GetMapping
    ListResponse<CategoryResponse> list(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) CategoryType type,
            @RequestParam(defaultValue = "false") boolean includeInactive
    ) {
        return ListResponse.of(
                categoryService.listCategories(user.userId(), type, includeInactive),
                CategoryResponse::from
        );
    }

    @Operation(operationId = "getCategory", summary = "Get a category")
    @GetMapping("/{categoryId}")
    CategoryResponse get(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID categoryId
    ) {
        return CategoryResponse.from(categoryService.getCategory(user.userId(), categoryId));
    }

    @Operation(operationId = "renameCategory", summary = "Rename a category")
    @Problems({ProblemType.STALE_VERSION, ProblemType.DUPLICATE_CATEGORY})
    @PutMapping("/{categoryId}")
    CategoryResponse rename(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID categoryId,
            @Valid @RequestBody Details body
    ) {
        return CategoryResponse.from(categoryService.renameCategory(
                user.userId(), categoryId, body.name(), body.version()));
    }

    @Operation(operationId = "deactivateCategory", summary = "Deactivate a category")
    @Problems(ProblemType.STALE_VERSION)
    @PostMapping("/{categoryId}/deactivate")
    CategoryResponse deactivate(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID categoryId,
            @Valid @RequestBody ActivationRequest body
    ) {
        return CategoryResponse.from(
                categoryService.deactivateCategory(user.userId(), categoryId, body.version()));
    }

    @Operation(operationId = "reactivateCategory", summary = "Reactivate a category")
    @Problems(ProblemType.STALE_VERSION)
    @PostMapping("/{categoryId}/reactivate")
    CategoryResponse reactivate(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID categoryId,
            @Valid @RequestBody ActivationRequest body
    ) {
        return CategoryResponse.from(
                categoryService.reactivateCategory(user.userId(), categoryId, body.version()));
    }
}
