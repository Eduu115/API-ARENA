package com.apiarena.submissionservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.apiarena.submissionservice.model.entities.Submission;
import com.apiarena.submissionservice.repository.SubmissionRepository;

class QueuePositionTest {

    @Test
    void onlyASubmissionWaitingForASlotIsInTheQueue() {
        assertNull(ahead(Submission.Status.BUILDING, 1), "it has one of the two slots");
        assertEquals(2, ahead(Submission.Status.BUILDING, 2));
        assertEquals(5, ahead(Submission.Status.PENDING, 5));
        assertNull(ahead(Submission.Status.TESTING, 5));
        assertNull(ahead(Submission.Status.COMPLETED, 5));
    }

    private static Integer ahead(Submission.Status status, long before) {
        SubmissionRepository submissions = mock(SubmissionRepository.class);
        when(submissions.countByStatusInAndIdLessThan(any(), eq(9L))).thenReturn(before);
        SubmissionService service = new SubmissionService();
        ReflectionTestUtils.setField(service, "submissionRepository", submissions);
        ReflectionTestUtils.setField(service, "sandboxBuildSlots", 2);
        return ReflectionTestUtils.invokeMethod(service, "submissionsAhead",
                Submission.builder().id(9L).status(status).build());
    }
}
