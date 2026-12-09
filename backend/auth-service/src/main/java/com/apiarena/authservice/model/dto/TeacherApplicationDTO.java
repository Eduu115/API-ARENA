package com.apiarena.authservice.model.dto;

import java.time.LocalDateTime;

import com.apiarena.authservice.model.entities.TeacherApplication;
import com.apiarena.authservice.model.entities.User;

/**
 * One application. The applicant sees their own; the admin queue also gets the applicant's
 * account (username, email, current role) and the reviewer's username.
 */
public record TeacherApplicationDTO(
        Long id,
        String status,
        String institutionName,
        String institutionalEmail,
        LocalDateTime institutionalEmailVerifiedAt,
        String personalEmail,
        String subject,
        String message,
        String rejectionReason,
        LocalDateTime reviewedAt,
        LocalDateTime createdAt,
        Long userId,
        String username,
        String accountEmail,
        String accountRole,
        String reviewedByUsername) {

    /** Applicant view: no reviewer identity. */
    public static TeacherApplicationDTO forApplicant(TeacherApplication a) {
        return of(a, null, null);
    }

    public static TeacherApplicationDTO of(TeacherApplication a, User applicant, User reviewer) {
        return new TeacherApplicationDTO(
                a.getId(),
                a.getStatus() != null ? a.getStatus().name() : null,
                a.getInstitutionName(),
                a.getInstitutionalEmail(),
                a.getInstitutionalEmailVerifiedAt(),
                a.getPersonalEmail(),
                a.getSubject(),
                a.getMessage(),
                a.getRejectionReason(),
                a.getReviewedAt(),
                a.getCreatedAt(),
                a.getUserId(),
                applicant != null ? applicant.getUsername() : null,
                applicant != null ? applicant.getEmail() : null,
                applicant != null && applicant.getRole() != null ? applicant.getRole().name() : null,
                reviewer != null ? reviewer.getUsername() : null);
    }
}
