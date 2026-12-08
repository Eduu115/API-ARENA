package com.apiarena.authservice.restcontroller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import com.apiarena.authservice.model.dto.DevelopmentTimeDeltaRequest;
import com.apiarena.authservice.model.dto.InternalNotificationEmailRequest;
import com.apiarena.authservice.model.dto.RewardRequest;
import com.apiarena.authservice.model.services.IUserService;

/** Reward, development time and notification email change user data or send mail: internal callers only. */
@ExtendWith(MockitoExtension.class)
class InternalControllerTokenTest {

    private static final String TOKEN = "test-internal-token";

    @Mock IUserService userService;
    @InjectMocks InternalController controller;

    @BeforeEach
    void token() {
        ReflectionTestUtils.setField(controller, "internalServiceToken", TOKEN);
    }

    private static void assertStatus(HttpStatus expected, Runnable call) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, call::run);
        assertEquals(expected, e.getStatusCode());
    }

    @Test
    void rewardRejectsMissingOrWrongToken() {
        RewardRequest body = new RewardRequest();
        assertStatus(HttpStatus.UNAUTHORIZED, () -> controller.applyReward(null, 1L, body));
        assertStatus(HttpStatus.UNAUTHORIZED, () -> controller.applyReward("wrong", 1L, body));
        verify(userService, never()).applyReward(anyLong(), any());
    }

    @Test
    void rewardAcceptsTheToken() {
        RewardRequest body = new RewardRequest();
        assertEquals(HttpStatus.OK, controller.applyReward(TOKEN, 1L, body).getStatusCode());
        verify(userService).applyReward(1L, body);
    }

    @Test
    void developmentTimeRejectsMissingToken() {
        DevelopmentTimeDeltaRequest body = new DevelopmentTimeDeltaRequest();
        assertStatus(HttpStatus.UNAUTHORIZED, () -> controller.addDevelopmentTime(null, 1L, body));
        verify(userService, never()).addDevelopmentTimeSeconds(anyLong(), anyInt());
    }

    @Test
    void notificationEmailRejectsMissingToken() {
        InternalNotificationEmailRequest body = new InternalNotificationEmailRequest("t", "b", "IMPORTANT");
        assertStatus(HttpStatus.UNAUTHORIZED, () -> controller.sendNotificationEmail(null, 1L, body));
        verifyNoInteractions(userService);
    }

    @Test
    void unconfiguredTokenFailsClosed() {
        ReflectionTestUtils.setField(controller, "internalServiceToken", "");
        assertStatus(HttpStatus.SERVICE_UNAVAILABLE, () -> controller.applyReward(TOKEN, 1L, new RewardRequest()));
        verifyNoInteractions(userService);
    }
}
