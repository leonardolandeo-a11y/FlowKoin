package com.flowkoin.repository;

import com.flowkoin.model.account.Account;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AccountRepository extends JpaRepository<Account, UUID> {
    @Transactional(readOnly=true)
    Optional<Account> findByIdAndUser_Id(UUID id, UUID userId);

    @Transactional(readOnly = true)
    Optional<Account> findByIdAndUser_IdAndActiveTrue(UUID id, UUID userId);

    @Transactional(readOnly = true)
    List<Account> findAllByUser_IdOrderByCreatedAtDescIdAsc(UUID userId);

    @Transactional(readOnly = true)
    List<Account> findAllByUser_IdAndActiveTrueOrderByCreatedAtDescIdAsc( UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
    SELECT a
    FROM Account a
    WHERE a.id = :accountId
      AND a.user.id = :userId
    """)
    Optional<Account> findByIdForUpdate(
            @Param("accountId") UUID accountId,
            @Param("userId") UUID userId
    );
}
