package com.apiarena.notificationservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.apiarena.notificationservice.model.dto.InternalTeacherApplicationRequest;
import com.apiarena.notificationservice.model.entities.Notification;
import com.apiarena.notificationservice.model.entities.NotificationImportance;
import com.apiarena.notificationservice.repository.NotificationRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

class TeacherApplicationNotificationTest {

    private NotificationRepository repository;
    private NotificationEmailDispatchService emailDispatch;
    private NotificationService service;

    @BeforeEach
    void setUp() {
        repository = mock(NotificationRepository.class);
        emailDispatch = mock(NotificationEmailDispatchService.class);
        service = new NotificationService(repository, new ObjectMapper(), mock(NotificationPushService.class), emailDispatch);
    }

    @Test
    void rejectionIsImportantCarriesTheReasonAndIsNotMirroredToEmail() {
        service.createTeacherApplicationNotification(
                new InternalTeacherApplicationRequest(5L, 42L, "REJECTED", "es", null, "Usa el email del centro."));
        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(repository).save(saved.capture());
        Notification n = saved.getValue();
        assertEquals("TEACHER_APPLICATION_REJECTED", n.getType());
        assertEquals(NotificationImportance.IMPORTANT, n.getImportance());
        assertTrue(n.getBody().contains("Usa el email del centro."));
        assertTrue(n.getMetadataJson().contains("\"applicationId\":42"));
        verify(emailDispatch, never()).mirrorNotificationToEmail(any());
    }

    @Test
    void reviewRequestNamesTheApplicantForTheAdmin() {
        service.createTeacherApplicationNotification(
                new InternalTeacherApplicationRequest(1L, 42L, "REVIEW_REQUESTED", "en", "ana", null));
        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(repository).save(saved.capture());
        assertEquals("TEACHER_APPLICATION_REVIEW_REQUESTED", saved.getValue().getType());
        assertTrue(saved.getValue().getBody().startsWith("ana "));
    }

    @Test
    void unknownEventIsIgnored() {
        service.createTeacherApplicationNotification(
                new InternalTeacherApplicationRequest(1L, 42L, "DELETED", "en", null, null));
        verify(repository, never()).save(any());
    }
}
