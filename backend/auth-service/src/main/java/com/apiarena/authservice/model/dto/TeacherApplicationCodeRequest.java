package com.apiarena.authservice.model.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Ask for a code at the institutional address before submitting the application. */
public record TeacherApplicationCodeRequest(
        @NotBlank @Email @Size(max = 100) String institutionalEmail) {
}
