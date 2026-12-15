package com.aadil.shopqueue.security;

import java.time.Instant;
import java.util.List;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/**
 * Issues login tokens. Claims: {@code sub} = customer id, {@code email}, and {@code roles}
 * (read back by {@link SecurityConfiguration} as Spring authorities, e.g. ROLE_CUSTOMER).
 */
@Service
public class TokenService {

    static final String EMAIL_CLAIM = "email";
    static final String ROLES_CLAIM = "roles";

    private final JwtEncoder encoder;
    private final SecurityProperties.Jwt settings;

    public TokenService(JwtEncoder encoder, SecurityProperties properties) {
        this.encoder = encoder;
        this.settings = properties.jwt();
    }

    public TokenResponse issue(Customer customer) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(settings.issuer())
                .subject(customer.getId().toString())
                .issuedAt(now)
                .expiresAt(now.plus(settings.ttl()))
                .claim(EMAIL_CLAIM, customer.getEmail())
                .claim(ROLES_CLAIM, List.of(customer.getRole().name()))
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new TokenResponse(token, "Bearer", settings.ttl().toSeconds());
    }
}
