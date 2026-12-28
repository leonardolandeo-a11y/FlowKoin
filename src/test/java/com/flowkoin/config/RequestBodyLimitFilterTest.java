package com.flowkoin.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.unit.DataSize;

import static org.junit.jupiter.api.Assertions.*;

class RequestBodyLimitFilterTest {

    // HTTP/2 may send a body with neither Content-Length nor Transfer-Encoding.
    @Test
    void shouldLimitBodyThatDeclaresNoLength() throws Exception {

        MockHttpServletRequest request = new MockHttpServletRequest() {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        request.setContent(new byte[16 * 1024 + 1]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        new RequestBodyLimitFilter(SecurityPropertiesFixture.withMaxBody(DataSize.ofKilobytes(16)))
                .doFilter(request, response, chain);

        assertEquals(413, response.getStatus());
        assertNull(chain.getRequest());
    }
}
