package com.flowkoin.repository;

import com.flowkoin.model.category.Category;
import com.flowkoin.model.category.CategoryType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CategoryRepository extends JpaRepository<Category, UUID> {

    @Transactional(readOnly = true)
    Optional<Category> findByIdAndUser_Id(UUID id, UUID userId);

    @Transactional(readOnly = true)
    Optional<Category> findByIdAndUser_IdAndActiveTrue(UUID id, UUID userId);

    // LOWER(name) and type are unique for a user, so the order never varies.
    @Transactional(readOnly = true)
    @Query("""
            SELECT c FROM Category c
            WHERE c.user.id = :userId
            AND (:type IS NULL OR c.type = :type)
            AND (:includeInactive = TRUE OR c.active = TRUE)
            ORDER BY LOWER(c.name), c.type
            """)
    List<Category> findAllForUser(
            @Param("userId") UUID userId,
            @Param("type") CategoryType type,
            @Param("includeInactive") boolean includeInactive
    );

    @Transactional(readOnly = true)
    boolean existsByUser_IdAndNameAndType(UUID userId, String name, CategoryType type);

}
