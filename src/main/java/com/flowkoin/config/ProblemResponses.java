package com.flowkoin.config;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** RFC 9457 errors raised by filters, before Spring MVC is involved. */
final class ProblemResponses {

    private ProblemResponses() {}

    // The detail must be a constant: it is not escaped.
    static void write(HttpServletResponse response, HttpStatus status, String detail)
            throws IOException {

        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getOutputStream().write("""
                {"title":"%s","status":%d,"detail":"%s"}"""
                .formatted(status.getReasonPhrase(), status.value(), detail)
                .getBytes(StandardCharsets.UTF_8));
    }
}
