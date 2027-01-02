package com.apiarena.submissionservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestTemplate;

import com.apiarena.submissionservice.model.entities.Submission;
import com.apiarena.submissionservice.repository.ReplayEventRepository;
import com.apiarena.submissionservice.repository.SubmissionRepository;

/** Only a failure of the platform gives the attempt back. */
class PlatformFailureTest {

    private final Submission submission = Submission.builder().id(7L).userId(1L).challengeId(2L)
            .status(Submission.Status.PENDING).zipFilePath("/app/uploads/7.zip").build();
    private final SubmissionRepository submissions = mock(SubmissionRepository.class);
    private final RestTemplate rest = mock(RestTemplate.class);
    private final SubmissionService service = new SubmissionService();

    @BeforeEach
    void setUp() {
        when(submissions.findById(7L)).thenReturn(Optional.of(submission));
        ReflectionTestUtils.setField(service, "submissionRepository", submissions);
        ReflectionTestUtils.setField(service, "replayEventRepository", mock(ReplayEventRepository.class));
        ReflectionTestUtils.setField(service, "statusCacheService", mock(SubmissionStatusCacheService.class));
        ReflectionTestUtils.setField(service, "restTemplate", rest);
        ReflectionTestUtils.setField(service, "sandboxServiceUrl", "http://sandbox");
        ReflectionTestUtils.setField(service, "maxAttemptsPerDayPerChallenge", 3);
    }

    @Test
    void aProjectThatDoesNotCompileSpendsTheAttempt() {
        sandboxAnswers(Map.of("status", "FAILED", "errorMessage", "Docker build failed", "platformFailure", false));

        assertFalse(submission.isAttemptRefunded());
        assertEquals("Docker build failed", submission.getErrorMessage());
    }

    @Test
    void aSandboxFailureGivesItBack() {
        sandboxAnswers(Map.of("status", "FAILED", "errorMessage", "no space left", "platformFailure", true));

        assertTrue(submission.isAttemptRefunded());
        assertFalse(submission.getErrorMessage().contains("no space left"));
    }

    @Test
    void anErrorInThePipelineGivesItBackWithoutShowingInternalHosts() {
        when(rest.postForObject(contains("/internal/sandbox/build"), any(), eq(Map.class)))
                .thenThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR, "http://sandbox:8084"));
        run();

        assertTrue(submission.isAttemptRefunded());
        assertFalse(submission.getErrorMessage().contains("sandbox:8084"));
    }

    @Test
    void afterADayOfRefundsTheAttemptCounts() {
        when(submissions.countByUserIdAndChallengeIdAndAttemptRefundedAndCreatedAtGreaterThanEqual(
                anyLong(), anyLong(), eq(true), any())).thenReturn(3L);
        sandboxAnswers(Map.of("status", "FAILED", "platformFailure", true));

        assertFalse(submission.isAttemptRefunded());
    }

    private void sandboxAnswers(Map<String, Object> answer) {
        when(rest.postForObject(contains("/internal/sandbox/build"), any(), eq(Map.class))).thenReturn(answer);
        run();
    }

    private void run() {
        ReflectionTestUtils.invokeMethod(service, "runSubmissionPipeline", 7L);
        assertEquals(Submission.Status.FAILED, submission.getStatus());
    }
}
