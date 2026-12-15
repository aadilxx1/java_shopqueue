package com.aadil.shopqueue.security;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    Optional<Customer> findByEmail(String email);

    /** Returns 0 if the email is already registered (the unique constraint decides, even under races). */
    @Modifying
    @Query(value = """
            INSERT INTO customers (id, email, password_hash, role)
            VALUES (:id, :email, :passwordHash, :role)
            ON CONFLICT (email) DO NOTHING
            """, nativeQuery = true)
    int insertUnlessEmailTaken(@Param("id") UUID id,
                               @Param("email") String email,
                               @Param("passwordHash") String passwordHash,
                               @Param("role") String role);
}
