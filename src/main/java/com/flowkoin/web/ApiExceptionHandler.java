package com.flowkoin.web;

import com.flowkoin.exception.BillOverpaymentException;
import com.flowkoin.exception.CancelledBillException;
import com.flowkoin.exception.ConfirmedPaymentsException;
import com.flowkoin.exception.DuplicateCategoryException;
import com.flowkoin.exception.DuplicateEmailException;
import com.flowkoin.exception.HashingCapacityExceededException;
import com.flowkoin.exception.IdempotencyConflictException;
import com.flowkoin.exception.InactiveAccountException;
import com.flowkoin.exception.InsufficientFundsException;
import com.flowkoin.exception.InvalidCredentialsException;
import com.flowkoin.exception.InvalidPasswordException;
import com.flowkoin.exception.InvalidRequestException;
import com.flowkoin.exception.InvalidTransitionException;
import com.flowkoin.exception.PendingTransactionsException;
import com.flowkoin.exception.RegistrationDisabledException;
import com.flowkoin.exception.ResourceNotFoundException;
import com.flowkoin.exception.TooManyLoginAttemptsException;
import com.flowkoin.exception.TooManyRegistrationsException;
import com.flowkoin.exception.TotalBelowPaidException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Errors as RFC 9457 problem details. Conventions are in ADR 0004. */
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
    ResponseEntity<ProblemDetail> handle(TooManyLoginAttemptsException exception) {
        return retryLater(
                HttpStatus.TOO_MANY_REQUESTS, exception.getMessage(), exception.retryAfter());
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> handle(TooManyRegistrationsException exception) {
        return retryLater(
                HttpStatus.TOO_MANY_REQUESTS, exception.getMessage(), exception.retryAfter());
    }

    @ExceptionHandler
    ResponseEntity<ProblemDetail> handle(HashingCapacityExceededException exception) {
        return retryLater(
                HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage(), exception.retryAfter());
    }

    @ExceptionHandler
    ProblemDetail handle(OptimisticLockingFailureException exception) {
        return problem(ProblemType.STALE_VERSION,
                "The resource changed, reload it and try again");
    }

    @ExceptionHandler
    ProblemDetail handle(PendingTransactionsException exception) {
        return problem(ProblemType.PENDING_TRANSACTIONS, exception.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(DuplicateCategoryException exception) {
        return problem(ProblemType.DUPLICATE_CATEGORY, exception.getMessage());
    }

    // The messages of this one and of the next two contain amounts.
    @ExceptionHandler
    ProblemDetail handle(InsufficientFundsException exception) {
        return problem(ProblemType.INSUFFICIENT_FUNDS,
                "The amount exceeds the balance available from the transaction date onward");
    }

    @ExceptionHandler
    ProblemDetail handle(BillOverpaymentException exception) {
        return problem(ProblemType.BILL_OVERPAYMENT,
                "The amount exceeds what remains to be paid");
    }

    @ExceptionHandler
    ProblemDetail handle(TotalBelowPaidException exception) {
        return problem(ProblemType.TOTAL_BELOW_PAID,
                "The total is less than what is already paid");
    }

    @ExceptionHandler
    ProblemDetail handle(ConfirmedPaymentsException exception) {
        return problem(ProblemType.CONFIRMED_PAYMENTS, exception.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(CancelledBillException exception) {
        return problem(ProblemType.CANCELLED_BILL, exception.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(InactiveAccountException exception) {
        return problem(ProblemType.INACTIVE_ACCOUNT, exception.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(InvalidTransitionException exception) {
        return problem(ProblemType.INVALID_TRANSITION, exception.getMessage());
    }

    // Unlike a conflict with the current state, repeating it can never succeed.
    @ExceptionHandler
    ProblemDetail handle(IdempotencyConflictException exception) {
        return problem(ProblemType.IDEMPOTENCY_CONFLICT, exception.getMessage());
    }

    @ExceptionHandler
    ProblemDetail handle(ResourceNotFoundException exception) {
        return problem(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    // A lock timeout, or a deadlock that outlasted the retries. Rolled back.
    @ExceptionHandler
    ResponseEntity<ProblemDetail> handle(PessimisticLockingFailureException exception) {
        return retryLater(HttpStatus.SERVICE_UNAVAILABLE,
                "The resource is busy, try again shortly", Duration.ofSeconds(1));
    }

    @ExceptionHandler
    ProblemDetail handle(InvalidRequestException exception) {
        return problem(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    // Includes any other IllegalArgumentException or IllegalStateException: those
    // are bugs, not mistakes of the client. The cause goes to the log only.
    // Spring MVC's own errors never get here.
    @ExceptionHandler
    ProblemDetail handle(Exception exception) {
        logger.error("Unexpected error", exception);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected error");
    }

    // ==========================================
    // INVALID FIELDS
    // ==========================================

    /** Never carries the rejected value, which may be a password. */
    record InvalidField(String field, String message) {}

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException exception,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        return invalid(exception, exception.getBody(), exception.getFieldErrors().stream()
                .map(error -> new InvalidField(error.getField(), error.getDefaultMessage()))
                .toList(), headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException exception,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        return invalid(exception, exception.getBody(),
                exception.getParameterValidationResults().stream()
                        .flatMap(ApiExceptionHandler::invalidFields)
                        .toList(), headers, status, request);
    }

    // A body is reported here, and not as MethodArgumentNotValidException, when
    // another parameter of the same method has constraints.
    private static Stream<InvalidField> invalidFields(ParameterValidationResult result) {

        if (result instanceof ParameterErrors body) {
            return body.getFieldErrors().stream()
                    .map(error -> new InvalidField(error.getField(), error.getDefaultMessage()));
        }

        return result.getResolvableErrors().stream()
                .map(error -> new InvalidField(
                        result.getMethodParameter().getParameterName(), error.getDefaultMessage()));
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException exception,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        ProblemDetail body = problem(HttpStatus.BAD_REQUEST, "Failed to read request");

        List<InvalidField> fields = exception.getCause() instanceof DatabindException cause
                ? invalidField(cause) : List.of();

        return invalid(exception, body, fields, headers, status, request);
    }

    // Jackson's message quotes the value, so only the name of the field is used.
    private static List<InvalidField> invalidField(DatabindException exception) {

        String field = exception.getPath().stream()
                .map(JacksonException.Reference::getPropertyName)
                .filter(Objects::nonNull)
                .collect(Collectors.joining("."));

        return field.isEmpty() ? List.of() : List.of(new InvalidField(field,
                exception instanceof UnrecognizedPropertyException
                        ? "is not allowed" : "is missing or has an invalid value"));
    }

    private ResponseEntity<Object> invalid(
            Exception exception,
            ProblemDetail body,
            List<InvalidField> fields,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request
    ) {
        if (!fields.isEmpty()) {
            body.setProperty("errors", fields);
        }
        return handleExceptionInternal(exception, body, headers, status, request);
    }

    // ==========================================
    // RESPONSES
    // ==========================================

    private static ResponseEntity<ProblemDetail> retryLater(
            HttpStatus status,
            String detail,
            Duration retryAfter
    ) {
        return ResponseEntity.status(status)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter.toSeconds()))
                .body(problem(status, detail));
    }

    // A type of its own only where the status does not tell the client what to do.
    private static ProblemDetail problem(ProblemType type, String detail) {
        ProblemDetail problem = problem(type.status, detail);
        problem.setType(type.uri);
        return problem;
    }

    private static ProblemDetail problem(HttpStatus status, String detail) {
        return ProblemDetail.forStatusAndDetail(status, detail);
    }
}
