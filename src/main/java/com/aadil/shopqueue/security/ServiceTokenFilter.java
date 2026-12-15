package com.aadil.shopqueue.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates calls from trusted services (workers, the order service) to the job queue API.
 * They send a shared secret in {@code X-Service-Token}; a match grants ROLE_SERVICE, a mismatch is a 401.
 *
 * <p>Kept deliberately simple: one static secret from config, compared in constant time. It's
 * separate from customer JWTs so a customer token can never reach the queue, and the queue can
 * move to its own service later with only this shared secret in common.
 */
class ServiceTokenFilter extends OncePerRequestFilter {

    /** Same header name as client's HttpJobQueueClient.SERVICE_TOKEN_HEADER (security/ doesn't import client/). */
    static final String HEADER = "X-Service-Token";

    private final byte[] expected;
    private final ProblemDetailAuthHandlers problems;

    ServiceTokenFilter(String serviceToken, ProblemDetailAuthHandlers problems) {
        this.expected = serviceToken.getBytes(StandardCharsets.UTF_8);
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String presented = request.getHeader(HEADER);
        if (presented == null) {
            chain.doFilter(request, response);
            return;
        }
        if (!MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), expected)) {
            problems.commence(request, response, new BadCredentialsException("Invalid service token"));
            return;
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "queue-service", null, List.of(new SimpleGrantedAuthority("ROLE_" + SecurityConfiguration.SERVICE_ROLE))));
        SecurityContextHolder.setContext(context);
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
