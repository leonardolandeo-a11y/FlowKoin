package com.flowkoin.repository;

import com.flowkoin.TestcontainersConfiguration;
import com.flowkoin.model.user.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class UserRepositoryTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;


    // ==========================================
    // TEST DATA
    // ==========================================

    private User createUser(String email) {

        return new User(
                "Test User",
                email,
                "test-password-hash",
                "PEN"
        );
    }


    // ==========================================
    // USER PERSISTENCE
    // ==========================================

    @Test
    void shouldSaveUser() {

        User user = createUser("user@example.com");

        User savedUser = userRepository.saveAndFlush(user);

        assertNotNull(savedUser.getId());

        entityManager.clear();

        User persistedUser = userRepository
                .findById(savedUser.getId())
                .orElseThrow();

        assertEquals("Test User", persistedUser.getName());
        assertEquals("user@example.com", persistedUser.getEmail());
        assertEquals("PEN", persistedUser.getDefaultCurrency());
        assertTrue(persistedUser.isActive());
        assertNotNull(persistedUser.getCreatedAt());
    }


    // ==========================================
    // FIND BY EMAIL
    // ==========================================

    @Test
    void shouldFindUserByEmail() {

        User user = userRepository.saveAndFlush(
                createUser("user@example.com")
        );

        entityManager.clear();

        Optional<User> result =
                userRepository.findByEmail("user@example.com");

        assertTrue(result.isPresent());
        assertEquals(user.getId(), result.get().getId());
    }

    @Test
    void shouldReturnEmptyWhenEmailDoesNotExist() {

        Optional<User> result =
                userRepository.findByEmail("unknown@example.com");

        assertTrue(result.isEmpty());
    }


    // ==========================================
    // EMAIL EXISTENCE
    // ==========================================

    @Test
    void shouldReturnTrueWhenEmailExists() {

        userRepository.saveAndFlush(
                createUser("user@example.com")
        );

        entityManager.clear();

        assertTrue(
                userRepository.existsByEmail("user@example.com")
        );
    }

    @Test
    void shouldReturnFalseWhenEmailDoesNotExist() {

        assertFalse(
                userRepository.existsByEmail("unknown@example.com")
        );
    }


    // ==========================================
    // EMAIL NORMALIZATION
    // ==========================================

    @Test
    void shouldStoreNormalizedEmail() {

        User user = userRepository.saveAndFlush(
                createUser("  USER@EXAMPLE.COM  ")
        );

        entityManager.clear();

        User persistedUser = userRepository
                .findById(user.getId())
                .orElseThrow();

        assertEquals(
                "user@example.com",
                persistedUser.getEmail()
        );

        assertTrue(
                userRepository.existsByEmail("user@example.com")
        );
    }


    // ==========================================
    // DATABASE INTEGRITY
    // ==========================================

    @Test
    void shouldRejectDuplicateEmails() {

        userRepository.saveAndFlush(
                createUser("user@example.com")
        );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> userRepository.saveAndFlush(
                        createUser("USER@EXAMPLE.COM")
                )
        );
    }
}