package com.apiarena.notificationservice.model.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Teacher access application events from auth-service. {@code userId} is the recipient:
 * the applicant for SUBMITTED / APPROVED / REJECTED, a MODERATION admin for REVIEW_REQUESTED.
 */
public record InternalTeacherApplicationRequest(
        @NotNull Long userId,
        @NotNull Long applicationId,
        @NotNull @Pattern(regexp = "SUBMITTED|APPROVED|REJECTED|REVIEW_REQUESTED") String event,
        @Size(max = 10) String locale,
        @Size(max = 50) String applicantUsername,
        @Size(max = 500) String reason) {
}
