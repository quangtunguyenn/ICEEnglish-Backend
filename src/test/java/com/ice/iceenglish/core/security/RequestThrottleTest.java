package com.ice.iceenglish.core.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RequestThrottleTest {

    @AfterEach
    void restoreDefault() {
        new RequestThrottle("");
    }

    @Test
    void clientAddressComesFromTheConfiguredHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.1");
        request.addHeader("X-Forwarded-For", "1.1.1.1, 2.2.2.2");
        new RequestThrottle("X-Forwarded-For");
        assertEquals("1.1.1.1", RequestThrottle.clientAddress(request));
        new RequestThrottle("CF-Connecting-IP");
        assertEquals("10.0.0.1", RequestThrottle.clientAddress(request), "Thiếu header thì không tin X-Forwarded-For");
        request.addHeader("CF-Connecting-IP", "3.3.3.3");
        assertEquals("3.3.3.3", RequestThrottle.clientAddress(request));
    }
}
