package com.aadil.shopqueue.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService service;

    public OrderController(OrderService service) {
        this.service = service;
    }

    /**
     * 201 with the order in PLACED; poll GET to watch it move through the pipeline.
     * Send an {@code Idempotency-Key} (e.g. a UUID) to make retries safe: repeating it
     * returns 200 with the original order instead of creating and charging a second one.
     */
    @PostMapping
    public ResponseEntity<OrderResponse> place(
            @Valid @RequestBody PlaceOrderRequest request,
            @RequestHeader(name = "Idempotency-Key", required = false)
            @Pattern(regexp = "[\\x21-\\x7E]{1,200}", message = "must be 1-200 printable ASCII characters, no spaces")
            String idempotencyKey,
            @AuthenticationPrincipal Jwt token,
            Authentication authentication) {
        OrderService.PlaceResult result = service.place(OrderCaller.from(token, authentication), request, idempotencyKey);
        if (!result.created()) {
            return ResponseEntity.ok(result.order());
        }
        return ResponseEntity.created(URI.create("/api/orders/" + result.order().id())).body(result.order());
    }

    /** 404 for orders that don't exist or belong to another customer; admins see every order. */
    @GetMapping("/{id}")
    public OrderResponse get(@PathVariable UUID id, @AuthenticationPrincipal Jwt token, Authentication authentication) {
        return service.get(id, OrderCaller.from(token, authentication));
    }
}
