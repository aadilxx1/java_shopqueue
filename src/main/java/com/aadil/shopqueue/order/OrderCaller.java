package com.aadil.shopqueue.order;

import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Who is calling the orders API, read from their login token. order/ only knows the
 * token's claims ({@code sub}, {@code email}, roles), not the security/ package.
 */
public record OrderCaller(UUID customerId, String email, boolean admin) {

    static OrderCaller from(Jwt token, Authentication authentication) {
        boolean admin = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals);
        return new OrderCaller(UUID.fromString(token.getSubject()), token.getClaimAsString("email"), admin);
    }

    boolean canSee(ShopOrder order) {
        return admin || customerId.equals(order.getCustomerId());
    }
}
