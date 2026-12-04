package com.flowkoin.repository;

import com.flowkoin.model.account.Account;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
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

}
