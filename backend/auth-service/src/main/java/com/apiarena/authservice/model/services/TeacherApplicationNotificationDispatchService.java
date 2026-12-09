package com.apiarena.authservice.model.services;

import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

/**
 * In-app notifications for teacher applications (notification-service, token-checked internal API).
 * Best-effort: a failure is logged and never breaks the application flow.
 */
@Service
public class TeacherApplicationNotificationDispatchService {

    /** Matches the event values notification-service accepts. */
    public enum Event {
        SUBMITTED,
        APPROVED,
        REJECTED,
        REVIEW_REQUESTED
    }

    private static final Logger log = LoggerFactory.getLogger(TeacherApplicationNotificationDispatchService.class);

    private final RestTemplate restTemplate;

    @Value("${services.notification-url:http://localhost:8090}")
    private String notificationServiceUrl;

    @Value("${services.internal-token:}")
    private String internalToken;

    public TeacherApplicationNotificationDispatchService(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    public void notify(Long recipientUserId, Event event, Long applicationId, String locale,
            String applicantUsername, String reason) {
        if (recipientUserId == null || event == null || applicationId == null) {
            return;
        }
        if (internalToken == null || internalToken.isBlank()) {
            log.debug("Skip teacher application notification: services.internal-token is not set");
            return;
        }
        String base = notificationServiceUrl != null ? notificationServiceUrl.trim() : "http://localhost:8090";
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        Map<String, Object> body = new HashMap<>();
        body.put("userId", recipientUserId);
        body.put("event", event.name());
        body.put("applicationId", applicationId);
        body.put("locale", locale);
        if (applicantUsername != null) {
            body.put("applicantUsername", applicantUsername);
        }
        if (reason != null) {
            body.put("reason", reason);
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Token", internalToken.trim());
        try {
            restTemplate.postForEntity(base + "/internal/notifications/teacher-application",
                    new HttpEntity<>(body, headers), Void.class);
        } catch (Exception e) {
            log.warn("Could not create teacher application notification {} for user {}: {}",
                    event, recipientUserId, e.getMessage());
        }
    }
}
