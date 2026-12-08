package com.apiarena.authservice.model.dto;

/**
 * What /teacher/apply needs to render: the prerequisites and the latest application (or null).
 * {@code eligible} means a new application can be started right now.
 */
public record TeacherApplicationStatusDTO(
        String role,
        boolean emailVerified,
        boolean twoFactorEnabled,
        boolean eligible,
        TeacherApplicationDTO application) {
}
