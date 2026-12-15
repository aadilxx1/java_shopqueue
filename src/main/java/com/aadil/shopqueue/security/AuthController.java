package com.aadil.shopqueue.security;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService service;

    public AuthController(AuthService service) {
        this.service = service;
    }

    /** 201 with the new CUSTOMER account; 409 if the email is taken. */
    @PostMapping("/register")
    public ResponseEntity<CustomerResponse> register(@Valid @RequestBody AuthRequests.Register request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.register(request));
    }

    /** 200 with a bearer token; 401 for a wrong email or password (without saying which). */
    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody AuthRequests.Login request) {
        return service.login(request);
    }
}
