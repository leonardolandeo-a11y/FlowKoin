package com.flowkoin.repository;

import com.flowkoin.model.user.User;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User,UUID> {

    @Transactional(readOnly = true)
    Optional<User> findByEmail(String email);

    boolean existsByIdAndActiveTrueAndCredentialVersion(UUID id, long credentialVersion);

    @Transactional(readOnly =true)
    boolean existsByEmail(String email);
}
