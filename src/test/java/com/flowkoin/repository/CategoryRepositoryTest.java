
package com.flowkoin.repository;

import com.flowkoin.TestcontainersConfiguration;
import com.flowkoin.model.category.Category;
import com.flowkoin.model.category.CategoryType;
import com.flowkoin.model.user.User;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class CategoryRepositoryTest {

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    private User userA;
    private User userB;

    private Category foodExpense;
    private Category foodIncome;
    private Category transport;
    private Category inactiveCategory;
    private Category foreignCategory;


    // ==========================================
    // TEST SETUP
    // ==========================================

    @BeforeEach
    void setUp() {

        userA = createUser("usera@example.com");
        userB = createUser("userb@example.com");

        foodExpense = createCategory(
                userA,
                "Food",
                CategoryType.EXPENSE
        );

        foodIncome = createCategory(
                userA,
                "Food",
                CategoryType.INCOME
        );

        transport = createCategory(
                userA,
                "Transport",
                CategoryType.EXPENSE
        );

        inactiveCategory = createCategory(
                userA,
                "Archived",
                CategoryType.EXPENSE
        );

        foreignCategory = createCategory(
                userB,
                "Food",
                CategoryType.EXPENSE
        );

        entityManager.createNativeQuery("""
                UPDATE categories
                SET is_active = FALSE
                WHERE id = :id
                """)
                .setParameter("id", inactiveCategory.getId())
                .executeUpdate();

        entityManager.clear();
    }


    // ==========================================
    // TEST DATA HELPERS
    // ==========================================

    private User createUser(String email) {

        return userRepository.saveAndFlush(
                new User(
                        "Test User",
                        email,
                        "test-password-hash",
                        "PEN"
                )
        );
    }

    private Category createCategory(
            User user,
            String name,
            CategoryType type
    ) {

        return categoryRepository.saveAndFlush(
                new Category(user, name, type)
        );
    }


    // ==========================================
    // CATEGORY PERSISTENCE
    // ==========================================

    @Test
    void shouldSaveCategory() {

        Category category = categoryRepository
                .findById(foodExpense.getId())
                .orElseThrow();

        assertNotNull(category.getId());

        assertEquals(
                userA.getId(),
                category.getUser().getId()
        );

        assertEquals("Food", category.getName());

        assertEquals(
                CategoryType.EXPENSE,
                category.getType()
        );

        assertTrue(category.isActive());
    }


    // ==========================================
    // CATEGORY OWNERSHIP
    // ==========================================

    @Test
    void shouldFindCategoryBelongingToUser() {

        Category category = categoryRepository
                .findByIdAndUser_Id(
                        foodExpense.getId(),
                        userA.getId()
                )
                .orElseThrow();

        assertEquals(
                foodExpense.getId(),
                category.getId()
        );
    }

    @Test
    void shouldNotFindCategoryBelongingToAnotherUser() {

        assertTrue(
                categoryRepository.findByIdAndUser_Id(
                        foreignCategory.getId(),
                        userA.getId()
                ).isEmpty()
        );

        assertTrue(
                categoryRepository
                        .findByIdAndUser_IdAndActiveTrue(
                                foreignCategory.getId(),
                                userA.getId()
                        ).isEmpty()
        );
    }

    @Test
    void shouldReturnEmptyWhenCategoryDoesNotExist() {

        assertTrue(
                categoryRepository.findByIdAndUser_Id(
                        UUID.randomUUID(),
                        userA.getId()
                ).isEmpty()
        );
    }


    // ==========================================
    // ACTIVE CATEGORY
    // ==========================================

    @Test
    void shouldFindActiveCategory() {

        Category category = categoryRepository
                .findByIdAndUser_IdAndActiveTrue(
                        foodExpense.getId(),
                        userA.getId()
                )
                .orElseThrow();

        assertTrue(category.isActive());
    }

    @Test
    void shouldExcludeInactiveCategoryFromActiveLookup() {

        assertTrue(
                categoryRepository
                        .findByIdAndUser_IdAndActiveTrue(
                                inactiveCategory.getId(),
                                userA.getId()
                        ).isEmpty()
        );

        Category category = categoryRepository
                .findByIdAndUser_Id(
                        inactiveCategory.getId(),
                        userA.getId()
                )
                .orElseThrow();

        assertFalse(category.isActive());
    }


    // ==========================================
    // CATEGORY LISTING
    // ==========================================

    @Test
    void shouldFindAllCategoriesBelongingToUser() {

        List<Category> categories = categoryRepository
                .findAllByUser_IdOrderByNameAscTypeAsc(
                        userA.getId()
                );

        assertEquals(
                List.of(
                        inactiveCategory.getId(),
                        foodExpense.getId(),
                        foodIncome.getId(),
                        transport.getId()
                ),
                categories.stream()
                        .map(Category::getId)
                        .toList()
        );
    }

    @Test
    void shouldFindActiveCategoriesByType() {

        List<Category> expenses = categoryRepository
                .findAllByUser_IdAndTypeAndActiveTrueOrderByNameAsc(
                        userA.getId(),
                        CategoryType.EXPENSE
                );

        List<Category> incomes = categoryRepository
                .findAllByUser_IdAndTypeAndActiveTrueOrderByNameAsc(
                        userA.getId(),
                        CategoryType.INCOME
                );

        assertEquals(
                List.of(
                        foodExpense.getId(),
                        transport.getId()
                ),
                expenses.stream()
                        .map(Category::getId)
                        .toList()
        );

        assertEquals(
                List.of(foodIncome.getId()),
                incomes.stream()
                        .map(Category::getId)
                        .toList()
        );
    }

    @Test
    void shouldReturnEmptyListWhenUserHasNoCategories() {

        User user = createUser("newuser@example.com");

        assertTrue(
                categoryRepository
                        .findAllByUser_IdOrderByNameAscTypeAsc(
                                user.getId()
                        ).isEmpty()
        );

        assertTrue(
                categoryRepository
                        .findAllByUser_IdAndTypeAndActiveTrueOrderByNameAsc(
                                user.getId(),
                                CategoryType.EXPENSE
                        ).isEmpty()
        );
    }


    // ==========================================
    // CATEGORY UNIQUENESS
    // ==========================================

    @Test
    void shouldCheckCategoryExistenceByOwnerNameAndType() {

        assertTrue(
                categoryRepository.existsByUser_IdAndNameAndType(
                        userA.getId(),
                        "Food",
                        CategoryType.EXPENSE
                )
        );

        assertTrue(
                categoryRepository.existsByUser_IdAndNameAndType(
                        userA.getId(),
                        "Food",
                        CategoryType.INCOME
                )
        );

        assertFalse(
                categoryRepository.existsByUser_IdAndNameAndType(
                        userB.getId(),
                        "Transport",
                        CategoryType.EXPENSE
                )
        );

        assertFalse(
                categoryRepository.existsByUser_IdAndNameAndType(
                        userA.getId(),
                        "Transport",
                        CategoryType.INCOME
                )
        );
    }

    @Test
    void shouldDetectExistingInactiveCategory() {

        assertTrue(
                categoryRepository.existsByUser_IdAndNameAndType(
                        userA.getId(),
                        "Archived",
                        CategoryType.EXPENSE
                )
        );
    }

    @Test
    void shouldRejectDuplicateCategory() {

        User owner = entityManager.getReference(
                User.class,
                userA.getId()
        );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> createCategory(
                        owner,
                        "Food",
                        CategoryType.EXPENSE
                )
        );
    }

    @Test
    void shouldRejectDuplicateInactiveCategory() {

        User owner = entityManager.getReference(
                User.class,
                userA.getId()
        );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> createCategory(
                        owner,
                        "Archived",
                        CategoryType.EXPENSE
                )
        );
    }
}
