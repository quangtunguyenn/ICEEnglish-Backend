package com.ice.iceenglish.core.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BodyLimitFilterTest {

    @RestController
    static class Echo {
        @PostMapping("/api/v1/events")
        int text(@RequestBody String body) {
            return body.length();
        }

        @PostMapping({ "/api/v1/json", "/api/v1/admin/json" })
        int json(@RequestBody Map<String, String> body) {
            return body.get("a").length();
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Echo()).addFilters(new BodyLimitFilter()).build();

    @Test
    void bodiesWithoutADeclaredLengthAreCounted() throws Exception {
        chunked("/api/v1/events", "text/plain", "v".repeat(BodyLimitFilter.EVENTS_BYTES), 200);
        chunked("/api/v1/events", "text/plain", "v".repeat(BodyLimitFilter.EVENTS_BYTES + 1), 413);
        chunked("/api/v1/json", "application/json", "{\"a\":\"123\"}", 200);
        String large = "{\"a\":\"" + "x".repeat(BodyLimitFilter.DEFAULT_BYTES) + "\"}";
        chunked("/api/v1/json", "application/json", large, 413);
        chunked("/api/v1/admin/json", "application/json", large, 200);
    }

    private void chunked(String path, String type, String body, int expected) throws Exception {
        mvc.perform(context -> {
            MockHttpServletRequest request = new MockHttpServletRequest(context, "POST", path) {
                @Override
                public int getContentLength() {
                    return -1;
                }

                @Override
                public long getContentLengthLong() {
                    return -1;
                }
            };
            request.setContentType(type);
            request.setContent(body.getBytes(StandardCharsets.UTF_8));
            return request;
        }).andExpect(status().is(expected)).andExpect(expected == 200 ? content().string(org.hamcrest.Matchers.not("")) : result -> { });
    }
}
