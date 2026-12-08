package com.apiarena.authservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;

import com.apiarena.authservice.exception.ApiException;
import com.apiarena.authservice.model.dto.TeacherApplicationDTO;
import com.apiarena.authservice.model.dto.TeacherApplicationRequest;
import com.apiarena.authservice.model.entities.AdminAuditLog;
import com.apiarena.authservice.model.entities.AdminCapability;
import com.apiarena.authservice.model.entities.AdminPermission;
import com.apiarena.authservice.model.entities.TeacherApplication;
import com.apiarena.authservice.model.entities.TeacherApplicationStatus;
import com.apiarena.authservice.model.entities.User;
import com.apiarena.authservice.model.services.TeacherApplicationNotificationDispatchService.Event;
import com.apiarena.authservice.repository.AdminAuditLogRepository;
import com.apiarena.authservice.repository.AdminPermissionRepository;
import com.apiarena.authservice.repository.TeacherApplicationRepository;
import com.apiarena.authservice.repository.UserRepository;
import com.apiarena.authservice.restcontroller.AdminTeacherApplicationController;

@ExtendWith(MockitoExtension.class)
class TeacherApplicationServiceTest {

    @Mock TeacherApplicationRepository applicationRepository;
    @Mock UserRepository userRepository;
    @Mock TwoFactorMethodService twoFactorMethodService;
    @Mock TeacherApplicationEmailCodeService codeService;
    @Mock EmailDispatchService emailDispatchService;
    @Mock TeacherApplicationNotificationDispatchService notificationDispatchService;
    @Mock AdminService adminService;
    @Mock AdminAuditLogRepository auditRepository;
    @Mock AdminPermissionRepository permissionRepository;

    private TeacherApplicationService service;
    private User student;
    private User moderator;

    @BeforeEach
    void setUp() {
        service = new TeacherApplicationService(applicationRepository, userRepository, twoFactorMethodService,
                codeService, emailDispatchService, notificationDispatchService, adminService, auditRepository,
                permissionRepository, Clock.systemUTC());
        student = user(5L, "ana", "ana@apiarena.dev", User.Role.STUDENT);
        student.setEmailVerified(true);
        moderator = user(1L, "boss", "boss@apiarena.dev", User.Role.ADMIN);
        lenient().when(userRepository.findByEmailIgnoreCase("ana@apiarena.dev")).thenReturn(Optional.of(student));
        lenient().when(userRepository.findByEmailIgnoreCase("boss@apiarena.dev")).thenReturn(Optional.of(moderator));
        lenient().when(userRepository.findById(5L)).thenReturn(Optional.of(student));
        lenient().when(twoFactorMethodService.hasAnyTwoFactorEnabled(student)).thenReturn(true);
    }

    private static User user(Long id, String username, String email, User.Role role) {
        User u = new User(username, email, "hash", role);
        u.setId(id);
        return u;
    }

    private static TeacherApplicationRequest request(String institutional, String personal) {
        return new TeacherApplicationRequest("IES Arena", institutional, personal, "Backend", null, "123456");
    }

    private static TeacherApplication pending(Long id) {
        TeacherApplication a = new TeacherApplication();
        a.setId(id);
        a.setUserId(5L);
        a.setStatus(TeacherApplicationStatus.PENDING);
        a.setInstitutionName("IES Arena");
        a.setInstitutionalEmail("ana@ies.example");
        a.setPersonalEmail("ana@home.example");
        return a;
    }

    // ---- prerequisites ----

    @Test
    void unverifiedEmailCannotApply() {
        student.setEmailVerified(false);
        ApiException ex = assertThrows(ApiException.class,
                () -> service.sendInstitutionalCode("ana@apiarena.dev", "ana@ies.example"));
        assertEquals("TEACHER_APPLY_EMAIL_UNVERIFIED", ex.getCode());
        verify(codeService, never()).issue(any(), anyString());
    }

    @Test
    void twoFactorIsRequired() {
        when(twoFactorMethodService.hasAnyTwoFactorEnabled(student)).thenReturn(false);
        ApiException ex = assertThrows(ApiException.class,
                () -> service.submit("ana@apiarena.dev", request("ana@ies.example", "ana@home.example")));
        assertEquals("TEACHER_APPLY_2FA_REQUIRED", ex.getCode());
        verify(codeService, never()).verify(any(), anyString(), anyString());
    }

    @Test
    void onlyStudentsCanApply() {
        student.setRole(User.Role.TEACHER);
        ApiException ex = assertThrows(ApiException.class,
                () -> service.sendInstitutionalCode("ana@apiarena.dev", "ana@ies.example"));
        assertEquals("TEACHER_APPLY_NOT_STUDENT", ex.getCode());
    }

    @Test
    void statusReportsWhatIsMissing() {
        student.setEmailVerified(false);
        when(twoFactorMethodService.hasAnyTwoFactorEnabled(student)).thenReturn(false);
        when(applicationRepository.findFirstByUserIdOrderByCreatedAtDescIdDesc(5L)).thenReturn(Optional.empty());
        var status = service.status("ana@apiarena.dev");
        assertFalse(status.emailVerified());
        assertFalse(status.twoFactorEnabled());
        assertFalse(status.eligible());
        assertNull(status.application());
    }

    // ---- one pending per user ----

    @Test
    void secondPendingApplicationIsRefused() {
        when(applicationRepository.existsByUserIdAndStatus(5L, TeacherApplicationStatus.PENDING)).thenReturn(true);
        ApiException ex = assertThrows(ApiException.class,
                () -> service.submit("ana@apiarena.dev", request("ana@ies.example", "ana@home.example")));
        assertEquals("TEACHER_APPLY_PENDING_EXISTS", ex.getCode());
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        verify(applicationRepository, never()).save(any());
    }

    @Test
    void sameInstitutionalAndPersonalEmailIsRefusedBeforeTheCodeIsUsed() {
        ApiException ex = assertThrows(ApiException.class,
                () -> service.submit("ana@apiarena.dev", request("Ana@IES.example", "ana@ies.example")));
        assertEquals("TEACHER_APPLY_SAME_EMAILS", ex.getCode());
        verify(codeService, never()).verify(any(), anyString(), anyString());
    }

    @Test
    void wrongCodeStoresNothing() {
        doThrow(new ApiException(HttpStatus.UNAUTHORIZED, "TEACHER_APPLY_CODE_INVALID", "Invalid code"))
                .when(codeService).verify(5L, "ana@ies.example", "123456");
        assertThrows(ApiException.class,
                () -> service.submit("ana@apiarena.dev", request("ana@ies.example", "ana@home.example")));
        verify(applicationRepository, never()).save(any());
        verify(emailDispatchService, never()).sendTeacherApplicationReceivedEmail(any(), any(), any(), any());
    }

    @Test
    void submitStoresPendingAndNotifiesApplicantAndModerators() {
        when(applicationRepository.save(any())).thenAnswer(inv -> {
            TeacherApplication a = inv.getArgument(0);
            a.setId(42L);
            return a;
        });
        when(permissionRepository.findByCapability(AdminCapability.MODERATION))
                .thenReturn(List.of(new AdminPermission(1L, AdminCapability.MODERATION, "seed")));
        when(userRepository.findAllById(any())).thenReturn(List.of(moderator));

        TeacherApplicationDTO dto = service.submit("ana@apiarena.dev",
                new TeacherApplicationRequest(" IES Arena ", "Ana@IES.example", "ana@home.example", " ", null, "123456"));

        assertEquals("PENDING", dto.status());
        assertEquals("ana@ies.example", dto.institutionalEmail());
        assertNotNull(dto.institutionalEmailVerifiedAt());
        assertNull(dto.subject());
        verify(codeService).verify(5L, "ana@ies.example", "123456");
        verify(emailDispatchService).sendTeacherApplicationReceivedEmail("ana@apiarena.dev", "ana", "IES Arena", "en");
        verify(notificationDispatchService).notify(5L, Event.SUBMITTED, 42L, "en", null, null);
        verify(notificationDispatchService).notify(1L, Event.REVIEW_REQUESTED, 42L, "en", "ana", null);
    }

    // ---- review ----

    @Test
    void approveSetsTeacherThroughTheConsoleRoleChange() {
        TeacherApplication app = pending(42L);
        when(applicationRepository.findById(42L)).thenReturn(Optional.of(app));

        TeacherApplicationDTO dto = service.approve(42L, "boss@apiarena.dev");

        verify(adminService).requireCapability("boss@apiarena.dev", AdminCapability.MODERATION);
        verify(adminService).setRole(5L, User.Role.TEACHER, null, "boss@apiarena.dev");
        assertEquals(TeacherApplicationStatus.APPROVED, app.getStatus());
        assertEquals(1L, app.getReviewedByUserId());
        assertNotNull(app.getReviewedAt());
        assertEquals("APPROVED", dto.status());
        ArgumentCaptor<AdminAuditLog> audit = ArgumentCaptor.forClass(AdminAuditLog.class);
        verify(auditRepository).save(audit.capture());
        assertEquals("TEACHER_APPLICATION_APPROVE", audit.getValue().getAction());
        verify(emailDispatchService).sendTeacherApplicationDecisionEmail("ana@apiarena.dev", "ana", true, null, "en");
        verify(notificationDispatchService).notify(5L, Event.APPROVED, 42L, "en", null, null);
    }

    @Test
    void approveNeverTouchesAnAdmin() {
        student.setRole(User.Role.ADMIN);
        when(applicationRepository.findById(42L)).thenReturn(Optional.of(pending(42L)));
        ApiException ex = assertThrows(ApiException.class, () -> service.approve(42L, "boss@apiarena.dev"));
        assertEquals("TEACHER_APPLY_APPLICANT_ADMIN", ex.getCode());
        verify(adminService, never()).setRole(any(), any(), any(), any());
    }

    @Test
    void rejectStoresTheReasonAndDoesNotChangeTheRole() {
        TeacherApplication app = pending(42L);
        when(applicationRepository.findById(42L)).thenReturn(Optional.of(app));

        service.reject(42L, "  Use your school address  ", "boss@apiarena.dev");

        assertEquals(TeacherApplicationStatus.REJECTED, app.getStatus());
        assertEquals("Use your school address", app.getRejectionReason());
        assertEquals(User.Role.STUDENT, student.getRole());
        verify(adminService, never()).setRole(any(), any(), any(), any());
        verify(emailDispatchService).sendTeacherApplicationDecisionEmail(
                "ana@apiarena.dev", "ana", false, "Use your school address", "en");
        verify(notificationDispatchService).notify(5L, Event.REJECTED, 42L, "en", null, "Use your school address");
    }

    @Test
    void reviewedApplicationCannotBeDecidedTwice() {
        TeacherApplication app = pending(42L);
        app.setStatus(TeacherApplicationStatus.REJECTED);
        when(applicationRepository.findById(42L)).thenReturn(Optional.of(app));
        ApiException ex = assertThrows(ApiException.class, () -> service.approve(42L, "boss@apiarena.dev"));
        assertEquals("TEACHER_APPLY_ALREADY_REVIEWED", ex.getCode());
    }

    @Test
    void afterARejectionTheUserCanApplyAgain() {
        when(applicationRepository.existsByUserIdAndStatus(5L, TeacherApplicationStatus.PENDING)).thenReturn(false);
        assertNull(service.blocker(student));
    }

    // ---- admin gating ----

    @Test
    void decisionsNeedModerationCapability() {
        doThrow(new ApiException(HttpStatus.FORBIDDEN, "ADMIN_MISSING_CAPABILITY", "no"))
                .when(adminService).requireCapability("bi@apiarena.dev", AdminCapability.MODERATION);
        ApiException approve = assertThrows(ApiException.class, () -> service.approve(42L, "bi@apiarena.dev"));
        ApiException reject = assertThrows(ApiException.class, () -> service.reject(42L, "no", "bi@apiarena.dev"));
        assertEquals(HttpStatus.FORBIDDEN, approve.getStatus());
        assertEquals(HttpStatus.FORBIDDEN, reject.getStatus());
        verify(applicationRepository, never()).findById(any());
        verify(adminService, never()).setRole(any(), any(), any(), any());
    }

    @Test
    void controllerGatesDecisionsLikeOtherModerationEndpoints() throws Exception {
        String moderation = "hasRole('ADMIN') and hasAuthority('CAP_MODERATION')";
        Class<?> c = AdminTeacherApplicationController.class;
        assertEquals("hasRole('ADMIN')", c.getAnnotation(PreAuthorize.class).value());
        for (String name : List.of("approve", "reject")) {
            Method m = java.util.Arrays.stream(c.getDeclaredMethods())
                    .filter(x -> x.getName().equals(name)).findFirst().orElseThrow();
            PreAuthorize gate = m.getAnnotation(PreAuthorize.class);
            assertNotNull(gate, name + " must be gated");
            assertEquals(moderation, gate.value());
        }
        assertTrue(java.util.Arrays.stream(c.getDeclaredMethods())
                .filter(x -> x.getName().equals("list")).findFirst().orElseThrow()
                .getAnnotation(PreAuthorize.class) == null);
    }
}
