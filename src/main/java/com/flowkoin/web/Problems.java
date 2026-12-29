package com.flowkoin.web;

import org.springframework.http.HttpStatus;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Documents the errors of an endpoint that {@link OpenApiConfiguration} cannot
 * deduce from its signature. It has no effect on the endpoint itself.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@interface Problems {

    ProblemType[] value() default {};

    /** Errors without a type of their own. */
    HttpStatus[] untyped() default {};
}
