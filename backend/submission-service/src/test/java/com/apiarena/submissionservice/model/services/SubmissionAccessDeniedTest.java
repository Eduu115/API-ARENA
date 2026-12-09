package com.apiarena.submissionservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.apiarena.submissionservice.model.entities.Submission;
import com.apiarena.submissionservice.repository.SubmissionRepository;

/**
 * A student reaching another student's submission gets 403. Before, the service threw a
 * SecurityException that nothing mapped, so the client saw a 500.
 */
@ExtendWith(MockitoExtension.class)
class SubmissionAccessDeniedTest {

    private static final long SUBMISSION_ID = 5L;
    private static final long OWNER_ID = 20L;
    private static final long OTHER_STUDENT_ID = 21L;

    @Mock SubmissionRepository submissionRepository;
    @InjectMocks SubmissionService service;

    @BeforeEach
    void setUp() {
        Submission submission = new Submission();
        submission.setId(SUBMISSION_ID);
        submission.setUserId(OWNER_ID);
        submission.setChallengeId(1L);
        when(submissionRepository.findById(SUBMISSION_ID)).thenReturn(Optional.of(submission));
    }

    @Test
    void getSubmission_byAnotherStudent_isForbidden() {
        assertForbidden(() -> service.getSubmissionById(SUBMISSION_ID, OTHER_STUDENT_ID, false, false));
    }

    @Test
    void getLogs_byAnotherStudent_isForbidden() {
        assertForbidden(() -> service.getLogs(SUBMISSION_ID, OTHER_STUDENT_ID, false, false));
    }

    @Test
    void deleteSubmission_byAnotherStudent_isForbiddenAndKeepsIt() {
        assertForbidden(() -> service.deleteSubmission(SUBMISSION_ID, OTHER_STUDENT_ID, false, false));

        verify(submissionRepository, never()).delete(any());
        verify(submissionRepository, never()).deleteById(any());
    }

    private static void assertForbidden(org.junit.jupiter.api.function.Executable call) {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, call);
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }
}
