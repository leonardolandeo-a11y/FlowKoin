package com.flowkoin.exception;

public class DuplicateCategoryException extends RuntimeException {

    public DuplicateCategoryException(Throwable cause) {
        super("A category with this name and type already exists", cause);
    }
}
