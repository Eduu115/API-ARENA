package com.apiarena.leaderboardservice.config;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.apiarena.leaderboardservice.model.services.LeaderboardService;
import com.apiarena.leaderboardservice.restcontroller.LeaderboardController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Scores reach the leaderboard through Kafka only. The HTTP submit endpoint sits under the public
 * /api/leaderboard/** rule, so it must be denied explicitly; reads stay public. No database is used.
 */
@WebMvcTest(LeaderboardController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class LeaderboardSubmitSecurityTest {

    @Autowired MockMvc mvc;
    @MockitoBean LeaderboardService leaderboardService;
    @MockitoBean IJwtService jwtService;

    @Test
    void anonymousCannotSubmitAScore() throws Exception {
        mvc.perform(post("/api/leaderboard/submit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challengeId\":1,\"userId\":1,\"submissionId\":1,\"username\":\"x\",\"score\":100}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(leaderboardService);
    }

    @Test
    void theGlobalLeaderboardStaysPublic() throws Exception {
        mvc.perform(get("/api/leaderboard/global")).andExpect(status().isOk());
    }
}
