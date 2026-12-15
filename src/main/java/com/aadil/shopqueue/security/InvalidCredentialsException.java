package com.aadil.shopqueue.security;

/** Wrong email or password. Deliberately doesn't say which. */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException() {
        super("Invalid email or password");
    }
}
