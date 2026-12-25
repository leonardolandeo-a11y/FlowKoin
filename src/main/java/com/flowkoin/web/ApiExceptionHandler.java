package com.flowkoin.web;

import com.flowkoin.exception.DuplicateEmailException;
import com.flowkoin.exception.InvalidCredentialsException;
import com.flowkoin.exception.InvalidPasswordException;
import com.flowkoin.exception.RegistrationDisabledException;
import com.flowkoin.exception.TooManyLoginAttemptsException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Errors as RFC 9457 problem details. Unlisted exceptions remain a plain 500. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler
    ProblemDetail handle(InvalidCredentialsException exception) {
        return problem(HttpStatus.UNAUTHORIZED, exception.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(InvalidPasswordException exception) {
        return problem(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(RegistrationDisabledException exception) {
        return problem(HttpStatus.FORBIDDEN, exception.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(DuplicateEmailException exception) {
        return problem(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(TooManyLoginAttemptsException exception) {
        return problem(HttpStatus.TOO_MANY_REQUESTS, exception.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(OptimisticLockingFailureException exception) {
        return problem(HttpStatus.CONFLICT, "The resource changed, reload it and try again");
    }

    // The message may come from a library, so it is not exposed.
    @ExceptionHandler
    ProblemDetail handle(IllegalArgumentException exception) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request");
    }

    private static ProblemDetail problem(HttpStatus status, String detail) {
        return ProblemDetail.forStatusAndDetail(status, detail);
    }
}
