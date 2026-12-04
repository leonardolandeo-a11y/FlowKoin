package com.flowkoin.repository;

import com.flowkoin.model.category.Category;
import com.flowkoin.model.category.CategoryType;
import org.springframework.data.jpa.repository.JpaRepository;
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

    @Transactional(readOnly = true)
    List<Category> findAllByUser_IdOrderByNameAscTypeAsc(UUID userId);

    @Transactional(readOnly = true)
    List<Category> findAllByUser_IdAndTypeAndActiveTrueOrderByNameAsc(UUID userId, CategoryType type);

    @Transactional(readOnly = true)
    boolean existsByUser_IdAndNameAndType(UUID userId, String name, CategoryType type);

}
