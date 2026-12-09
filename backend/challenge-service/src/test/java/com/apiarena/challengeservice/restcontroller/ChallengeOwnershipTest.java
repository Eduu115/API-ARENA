package com.apiarena.challengeservice.restcontroller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.apiarena.challengeservice.model.entities.Challenge;
import com.apiarena.challengeservice.model.repositories.CategoryRepository;
import com.apiarena.challengeservice.model.services.ChallengeService;
import com.apiarena.challengeservice.model.services.NewChallengePublishedNotifier;
import com.apiarena.challengeservice.repository.ChallengeRepository;

/**
 * PUT/DELETE /api/challenges/{id}: only an admin or the teacher who authored the challenge may
 * change it. Runs the real controller and service against mocked repositories, with the
 * authentication shaped like {@code JwtAuthenticationFilter} builds it (userId in the details map).
 */
@ExtendWith(MockitoExtension.class)
class ChallengeOwnershipTest {

    private static final long CHALLENGE_ID = 42L;
    private static final long OWNER_ID = 7L;
    private static final long OTHER_TEACHER_ID = 8L;
    private static final long ADMIN_ID = 1L;
    private static final String UPDATE_BODY = "{\"description\":\"changed\"}";

    @Mock ChallengeRepository challengeRepository;
    @Mock CategoryRepository categoryRepository;
    @Mock NewChallengePublishedNotifier newChallengePublishedNotifier;
    @InjectMocks ChallengeService challengeService;

    private MockMvc mvc;
    private Challenge challenge;

    @BeforeEach
    void setUp() {
        ChallengeController controller = new ChallengeController();
        ReflectionTestUtils.setField(controller, "challengeService", challengeService);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();

        challenge = new Challenge();
        challenge.setId(CHALLENGE_ID);
        challenge.setTitle("Owned challenge");
        challenge.setDescription("original");
        challenge.setDifficulty(Challenge.Difficulty.MEDIUM);
        challenge.setCreatedBy(OWNER_ID);
        challenge.setIsActive(true);
        when(challengeRepository.findById(CHALLENGE_ID)).thenReturn(Optional.of(challenge));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void update_byOwnerTeacher_isOk() throws Exception {
        authenticate(OWNER_ID, "ROLE_TEACHER");
        saveReturnsArgument();

        mvc.perform(put("/api/challenges/{id}", CHALLENGE_ID)
                        .contentType(MediaType.APPLICATION_JSON).content(UPDATE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("changed"));
    }

    @Test
    void update_byOtherTeacher_isForbidden() throws Exception {
        authenticate(OTHER_TEACHER_ID, "ROLE_TEACHER");

        mvc.perform(put("/api/challenges/{id}", CHALLENGE_ID)
                        .contentType(MediaType.APPLICATION_JSON).content(UPDATE_BODY))
                .andExpect(status().isForbidden());

        verify(challengeRepository, never()).save(any());
        assertThat(challenge.getDescription()).isEqualTo("original");
    }

    @Test
    void update_byAdmin_onAnotherAuthorsChallenge_isOk() throws Exception {
        authenticate(ADMIN_ID, "ROLE_ADMIN");
        saveReturnsArgument();

        mvc.perform(put("/api/challenges/{id}", CHALLENGE_ID)
                        .contentType(MediaType.APPLICATION_JSON).content(UPDATE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("changed"));
    }

    @Test
    void update_withoutUserId_onChallengeWithoutAuthor_isForbidden() throws Exception {
        challenge.setCreatedBy(null);
        authenticate(null, "ROLE_TEACHER");

        mvc.perform(put("/api/challenges/{id}", CHALLENGE_ID)
                        .contentType(MediaType.APPLICATION_JSON).content(UPDATE_BODY))
                .andExpect(status().isForbidden());

        verify(challengeRepository, never()).save(any());
    }

    @Test
    void delete_byOwnerTeacher_isNoContent() throws Exception {
        authenticate(OWNER_ID, "ROLE_TEACHER");

        mvc.perform(delete("/api/challenges/{id}", CHALLENGE_ID))
                .andExpect(status().isNoContent());

        verify(challengeRepository).save(challenge);
        assertThat(challenge.getIsActive()).isFalse();
    }

    @Test
    void delete_byOtherTeacher_isForbidden() throws Exception {
        authenticate(OTHER_TEACHER_ID, "ROLE_TEACHER");

        mvc.perform(delete("/api/challenges/{id}", CHALLENGE_ID))
                .andExpect(status().isForbidden());

        verify(challengeRepository, never()).save(any());
        assertThat(challenge.getIsActive()).isTrue();
    }

    @Test
    void delete_byAdmin_onAnotherAuthorsChallenge_isNoContent() throws Exception {
        authenticate(ADMIN_ID, "ROLE_ADMIN");

        mvc.perform(delete("/api/challenges/{id}", CHALLENGE_ID))
                .andExpect(status().isNoContent());

        verify(challengeRepository).save(challenge);
        assertThat(challenge.getIsActive()).isFalse();
    }

    private void saveReturnsArgument() {
        when(challengeRepository.save(any(Challenge.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    /** Same shape as JwtAuthenticationFilter: a JSON-number userId claim lands as an Integer. */
    private static void authenticate(Long userId, String role) {
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                "user@apiarena.test", null, List.of(new SimpleGrantedAuthority(role)));
        Map<String, Object> details = new HashMap<>();
        if (userId != null) {
            details.put("userId", userId.intValue());
        }
        auth.setDetails(details);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
