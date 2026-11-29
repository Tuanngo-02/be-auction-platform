package com.auction.system.service;

import java.io.Serial;

/**
 * Exception raised when a requested resource does not exist.
 */
public class ResourceNotFoundException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
