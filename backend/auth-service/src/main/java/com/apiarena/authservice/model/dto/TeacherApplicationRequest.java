package com.apiarena.authservice.model.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Teacher access application. {@code code} is the 6-digit code sent to the institutional email. */
public record TeacherApplicationRequest(
        @NotBlank @Size(max = 150) String institutionName,
        @NotBlank @Email @Size(max = 100) String institutionalEmail,
        @NotBlank @Email @Size(max = 100) String personalEmail,
        @Size(max = 150) String subject,
        @Size(max = 1000) String message,
        @NotBlank @Pattern(regexp = "\\s*\\d{6}\\s*") String code) {
}
