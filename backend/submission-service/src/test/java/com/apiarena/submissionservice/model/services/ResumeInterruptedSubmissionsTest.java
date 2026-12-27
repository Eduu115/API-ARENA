package com.apiarena.submissionservice.model.services;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import com.apiarena.submissionservice.model.entities.Submission;
import com.apiarena.submissionservice.repository.ReplayEventRepository;
import com.apiarena.submissionservice.repository.SubmissionRepository;

class ResumeInterruptedSubmissionsTest {

    /** After a deploy the sandbox may still be starting: the resumed submission has to wait for it. */
    @Test
    void resumedSubmissionWaitsForTheSandboxInsteadOfFailing() {
        Submission stuck = Submission.builder().id(26L).userId(1L).challengeId(2L)
                .status(Submission.Status.BUILDING).zipFilePath("/app/uploads/26.zip").build();
        SubmissionRepository submissions = mock(SubmissionRepository.class);
        when(submissions.findIdsByStatusInAndCreatedAtBefore(any(), any())).thenReturn(List.of(26L));
        when(submissions.findById(26L)).thenReturn(Optional.of(stuck));
        RestTemplate rest = mock(RestTemplate.class);
        when(rest.postForObject(contains("/internal/sandbox/build"), any(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("Connection refused"))
                .thenReturn(Map.of("status", "FAILED", "errorMessage", "does not compile"));

        SubmissionService service = new SubmissionService();
        ReflectionTestUtils.setField(service, "submissionRepository", submissions);
        ReflectionTestUtils.setField(service, "replayEventRepository", mock(ReplayEventRepository.class));
        ReflectionTestUtils.setField(service, "statusCacheService", mock(SubmissionStatusCacheService.class));
        ReflectionTestUtils.setField(service, "restTemplate", rest);
        ReflectionTestUtils.setField(service, "sandboxServiceUrl", "http://sandbox");
        ReflectionTestUtils.setField(service, "serviceWait", Duration.ofSeconds(10));

        service.resumeInterruptedSubmissions();

        verify(rest, timeout(10_000).times(2)).postForObject(contains("/internal/sandbox/build"), any(), eq(Map.class));
        verify(rest, times(1)).getForObject(eq("http://sandbox/actuator/health"), eq(String.class));
        verify(submissions, timeout(5_000).atLeastOnce()).save(org.mockito.ArgumentMatchers.argThat(
                s -> s.getStatus() == Submission.Status.FAILED && "does not compile".equals(s.getErrorMessage())));
    }
}
