package com.ice.iceenglish.config;

import com.ice.iceenglish.core.security.JwtAuthenticationFilter;
import com.ice.iceenglish.core.security.JwtService;
import com.ice.iceenglish.core.security.UserRoleCache;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(PingController.class)
@Import({SecurityConfig.class, PingController.class, JwtAuthenticationFilter.class})
class PingControllerTest {
    @Autowired private MockMvc mvc;
    @MockitoBean private JwtService jwt;
    @MockitoBean private UserRoleCache roles;

    @Test
    void pingIsPublicAndNeverLooksUpUsers() throws Exception {
        mvc.perform(get("/api/v1/ping")).andExpect(status().isOk()).andExpect(content().string("ok"))
                .andExpect(header().string("Cache-Control", "no-store"));
        verifyNoInteractions(jwt, roles);
    }
}
