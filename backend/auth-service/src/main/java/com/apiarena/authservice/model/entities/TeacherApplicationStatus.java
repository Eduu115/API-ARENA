package com.apiarena.authservice.model.entities;

/** Review state of a teacher access application. Stored as VARCHAR, checked in the database. */
public enum TeacherApplicationStatus {
    PENDING,
    APPROVED,
    REJECTED
}
