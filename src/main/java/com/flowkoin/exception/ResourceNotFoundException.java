package com.flowkoin.exception;

import java.util.NoSuchElementException;

/**
 * The resource does not exist or belongs to another user. A type of its own, so
 * that a NoSuchElementException from a library is not reported as "not found".
 */
public class ResourceNotFoundException extends NoSuchElementException {

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
