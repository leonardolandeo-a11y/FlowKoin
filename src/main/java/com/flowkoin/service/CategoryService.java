package com.flowkoin.service;

import com.flowkoin.exception.DuplicateCategoryException;
import com.flowkoin.exception.ResourceNotFoundException;
import com.flowkoin.model.category.Category;
import com.flowkoin.model.category.CategoryType;
import com.flowkoin.model.user.User;
import com.flowkoin.repository.CategoryRepository;
import com.flowkoin.repository.UserRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Changes return the category as the operation left it; see AccountService. */
@Service
public class CategoryService {

    private static final Set<String> NAME_CONSTRAINTS = Set.of(
            "uk_category_user_name_type",
            "uk_category_user_lower_name_type"
    );

    private final CategoryRepository categoryRepository;
    private final UserRepository userRepository;
    private final FinancialLockManager lockManager;

    CategoryService(
            CategoryRepository categoryRepository,
            UserRepository userRepository,
            FinancialLockManager lockManager
    ) {
        this.categoryRepository = categoryRepository;
        this.userRepository = userRepository;
        this.lockManager = lockManager;
    }

    // ==========================================
    // CATEGORY CREATION
    // ==========================================

    @Transactional
    public Category createCategory(UUID userId, String name, CategoryType type) {

        // Also covers the wait for another transaction that is taking the name.
        lockManager.limitLockWait();

        User user = ServiceRequests.activeUser(userRepository, userId);

        Category category = new Category(user, name, type);
        saveUniqueName(() -> categoryRepository.saveAndFlush(category));

        return category;
    }

    // ==========================================
    // CATEGORY QUERIES
    // ==========================================

    public Category getCategory(UUID userId, UUID categoryId) {

        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(categoryId, "Category is required");

        return categoryRepository.findByIdAndUser_Id(categoryId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Category not found"));
    }

    public List<Category> listCategories(UUID userId) {
        Objects.requireNonNull(userId, "User is required");
        return categoryRepository.findAllByUser_IdOrderByNameAscTypeAsc(userId);
    }

    public List<Category> listActiveCategories(UUID userId, CategoryType type) {
        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(type, "Category type is required");
        return categoryRepository.findAllByUser_IdAndTypeAndActiveTrueOrderByNameAsc(userId, type);
    }

    // ==========================================
    // CATEGORY CHANGES
    // ==========================================

    // Past transactions show the new name, because they refer to the category.
    @Transactional
    public Category renameCategory(
            UUID userId,
            UUID categoryId,
            String name,
            Long expectedVersion
    ) {

        Category category = findCategory(userId, categoryId, expectedVersion);
        requireVersion(category, expectedVersion);
        category.rename(name);
        saveUniqueName(categoryRepository::flush);

        return category;
    }

    // Needs no lock, unlike an account: no rule depends on which transactions
    // use the category. One registered concurrently is equivalent to one
    // registered just before the deactivation.
    //
    // Requesting the current state is a no-op for any expectedVersion.
    @Transactional
    public Category deactivateCategory(UUID userId, UUID categoryId, Long expectedVersion) {

        Category category = findCategory(userId, categoryId, expectedVersion);

        if (category.isActive()) {
            requireVersion(category, expectedVersion);
            category.deactivate();
            categoryRepository.flush();
        }

        return category;
    }

    @Transactional
    public Category reactivateCategory(UUID userId, UUID categoryId, Long expectedVersion) {

        Category category = findCategory(userId, categoryId, expectedVersion);

        if (!category.isActive()) {
            requireVersion(category, expectedVersion);
            category.reactivate();
            categoryRepository.flush();
        }

        return category;
    }

    private Category findCategory(UUID userId, UUID categoryId, Long expectedVersion) {
        Objects.requireNonNull(expectedVersion, "Category version is required");
        lockManager.limitLockWait();
        return getCategory(userId, categoryId);
    }

    private void requireVersion(Category category, Long expectedVersion) {
        if (!Objects.equals(category.getVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(Category.class, category.getId());
        }
    }

    // The constraint decides, not a previous query: two concurrent requests
    // could both find the name free. The exception rolls the transaction back.
    private void saveUniqueName(Runnable write) {
        try {
            write.run();
        } catch (DataIntegrityViolationException exception) {

            if (exception.getCause() instanceof ConstraintViolationException violation
                    && NAME_CONSTRAINTS.contains(violation.getConstraintName())) {
                throw new DuplicateCategoryException(exception);
            }

            throw exception;
        }
    }
}
