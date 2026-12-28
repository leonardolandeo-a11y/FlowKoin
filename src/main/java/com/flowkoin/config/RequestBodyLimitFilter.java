package com.flowkoin.config;

import com.flowkoin.service.SecurityProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Tomcat does not limit JSON bodies. Runs before sessions and security, so an
 * oversized request costs nothing else. Every body of this API is JSON.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestBodyLimitFilter extends OncePerRequestFilter {

    private final int maxBytes;

    RequestBodyLimitFilter(SecurityProperties properties) {
        this.maxBytes = Math.toIntExact(properties.maxRequestBody().toBytes());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain
    ) throws ServletException, IOException {

        long declared = request.getContentLengthLong();

        if (declared > maxBytes) {
            reject(response);
            return;
        }

        // The container stops at a declared length. Otherwise read the body
        // here (chunked, or HTTP/2): the limit is small enough to hold in memory.
        if (declared < 0) {
            byte[] body = request.getInputStream().readNBytes(maxBytes + 1);

            if (body.length > maxBytes) {
                reject(response);
                return;
            }

            request = new BufferedBodyRequest(request, body);
        }

        chain.doFilter(request, response);
    }

    private static void reject(HttpServletResponse response) throws IOException {
        ProblemResponses.write(response, HttpStatus.CONTENT_TOO_LARGE, "Request body is too large");
    }

    private static class BufferedBodyRequest extends HttpServletRequestWrapper {

        private final ByteArrayInputStream body;

        BufferedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = new ByteArrayInputStream(body);
        }

        @Override
        public ServletInputStream getInputStream() {
            return new ServletInputStream() {
                @Override
                public int read() {
                    return body.read();
                }

                @Override
                public int read(byte[] target, int offset, int length) {
                    return body.read(target, offset, length);
                }

                @Override
                public boolean isFinished() {
                    return body.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new IllegalStateException("The body is already buffered");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
