package com.apiarena.authservice.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Reason shown to the applicant in the decision email and notification. */
public record TeacherApplicationRejectRequest(@NotBlank @Size(max = 500) String reason) {
}
