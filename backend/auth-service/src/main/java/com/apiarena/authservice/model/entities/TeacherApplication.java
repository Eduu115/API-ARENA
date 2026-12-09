package com.apiarena.authservice.model.entities;

import java.time.LocalDateTime;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A student's request for the TEACHER role. Reviewed by an admin with MODERATION.
 * One PENDING row per user (partial unique index); rejected users may apply again.
 * Schema: docker/postgres/create-teacher-applications.sql.
 */
@Entity
@Table(name = "teacher_applications")
@Data
@NoArgsConstructor
public class TeacherApplication {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private TeacherApplicationStatus status = TeacherApplicationStatus.PENDING;

    @Column(name = "institution_name", nullable = false, length = 150)
    private String institutionName;

    @Column(name = "institutional_email", nullable = false, length = 100)
    private String institutionalEmail;

    @Column(name = "institutional_email_verified_at", nullable = false)
    private LocalDateTime institutionalEmailVerifiedAt;

    @Column(name = "personal_email", nullable = false, length = 100)
    private String personalEmail;

    @Column(length = 150)
    private String subject;

    @Column(length = 1000)
    private String message;

    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    @Column(name = "reviewed_by_user_id")
    private Long reviewedByUserId;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
