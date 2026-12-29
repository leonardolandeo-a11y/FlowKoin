package com.flowkoin.exception;

public class DuplicateCategoryException extends RuntimeException {

    public DuplicateCategoryException(Throwable cause) {
        super("You already have a category with this name and type; it may be inactive", cause);
    }
}
