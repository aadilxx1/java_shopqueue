package com.aadil.shopqueue.security;

import java.time.Instant;
import java.util.UUID;

public record CustomerResponse(UUID id, String email, Role role, Instant createdAt) {

    static CustomerResponse from(Customer customer) {
        return new CustomerResponse(customer.getId(), customer.getEmail(), customer.getRole(), customer.getCreatedAt());
    }
}
