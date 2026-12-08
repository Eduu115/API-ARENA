package com.apiarena.authservice.model.services;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.apiarena.authservice.exception.ApiException;
import com.apiarena.authservice.model.dto.TeacherApplicationDTO;
import com.apiarena.authservice.model.dto.TeacherApplicationRequest;
import com.apiarena.authservice.model.dto.TeacherApplicationStatusDTO;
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

import lombok.RequiredArgsConstructor;

/**
 * Teacher access applications: a verified STUDENT with 2FA applies, proves the institutional
 * mailbox with a code, and an admin with MODERATION approves (role becomes TEACHER) or rejects.
 */
@Service
@RequiredArgsConstructor
public class TeacherApplicationService {

    private final TeacherApplicationRepository applicationRepository;
    private final UserRepository userRepository;
    private final TwoFactorMethodService twoFactorMethodService;
    private final TeacherApplicationEmailCodeService codeService;
    private final EmailDispatchService emailDispatchService;
    private final TeacherApplicationNotificationDispatchService notificationDispatchService;
    private final AdminService adminService;
    private final AdminAuditLogRepository auditRepository;
    private final AdminPermissionRepository permissionRepository;
    private final Clock clock;

    // ---- Applicant ----

    public TeacherApplicationStatusDTO status(String email) {
        User user = loadUserByEmail(email);
        TeacherApplicationDTO latest = applicationRepository
                .findFirstByUserIdOrderByCreatedAtDescIdDesc(user.getId())
                .map(TeacherApplicationDTO::forApplicant)
                .orElse(null);
        return new TeacherApplicationStatusDTO(
                user.getRole() != null ? user.getRole().name() : null,
                Boolean.TRUE.equals(user.getEmailVerified()),
                twoFactorMethodService.hasAnyTwoFactorEnabled(user),
                blocker(user) == null,
                latest);
    }

    /** Send a code to the institutional address. Same prerequisites as submitting. */
    @Transactional
    public void sendInstitutionalCode(String email, String institutionalEmail) {
        User user = loadUserByEmail(email);
        requireEligible(user);
        codeService.issue(user, institutionalEmail);
    }

    /**
     * Every check that can fail runs before the code is consumed, so a typo elsewhere never burns it.
     * noRollbackFor: a wrong code keeps its attempt (see {@link TeacherApplicationEmailCodeService#verify}).
     */
    @Transactional(noRollbackFor = ApiException.class)
    public TeacherApplicationDTO submit(String email, TeacherApplicationRequest request) {
        User user = loadUserByEmail(email);
        requireEligible(user);
        String institutional = TeacherApplicationEmailCodeService.normalize(request.institutionalEmail());
        String personal = TeacherApplicationEmailCodeService.normalize(request.personalEmail());
        if (institutional.equals(personal)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TEACHER_APPLY_SAME_EMAILS",
                    "The personal email must be different from the institutional email");
        }
        codeService.verify(user.getId(), institutional, request.code());

        TeacherApplication app = new TeacherApplication();
        app.setUserId(user.getId());
        app.setStatus(TeacherApplicationStatus.PENDING);
        app.setInstitutionName(request.institutionName().trim());
        app.setInstitutionalEmail(institutional);
        app.setInstitutionalEmailVerifiedAt(LocalDateTime.now(clock));
        app.setPersonalEmail(personal);
        app.setSubject(blankToNull(request.subject()));
        app.setMessage(blankToNull(request.message()));
        // ponytail: a double submit racing past requireEligible hits uq_teacher_applications_one_pending
        // and fails as a 500; the form disables the button while it waits.
        TeacherApplication saved = applicationRepository.save(app);

        emailDispatchService.sendTeacherApplicationReceivedEmail(
                user.getEmail(), user.getUsername(), saved.getInstitutionName(), user.getPreferredLocale());
        notificationDispatchService.notify(user.getId(), Event.SUBMITTED, saved.getId(),
                user.getPreferredLocale(), null, null);
        for (User admin : moderators()) {
            notificationDispatchService.notify(admin.getId(), Event.REVIEW_REQUESTED, saved.getId(),
                    admin.getPreferredLocale(), user.getUsername(), null);
        }
        return TeacherApplicationDTO.forApplicant(saved);
    }

    /** Null when a new application can be started; otherwise the error that explains why not. */
    ApiException blocker(User user) {
        if (user.getRole() != User.Role.STUDENT) {
            return new ApiException(HttpStatus.CONFLICT, "TEACHER_APPLY_NOT_STUDENT",
                    "Only student accounts can apply for the teacher role");
        }
        if (!Boolean.TRUE.equals(user.getEmailVerified())) {
            return new ApiException(HttpStatus.FORBIDDEN, "TEACHER_APPLY_EMAIL_UNVERIFIED",
                    "Verify your account email first");
        }
        if (!twoFactorMethodService.hasAnyTwoFactorEnabled(user)) {
            return new ApiException(HttpStatus.FORBIDDEN, "TEACHER_APPLY_2FA_REQUIRED",
                    "Turn on two-factor authentication first");
        }
        if (applicationRepository.existsByUserIdAndStatus(user.getId(), TeacherApplicationStatus.PENDING)) {
            return new ApiException(HttpStatus.CONFLICT, "TEACHER_APPLY_PENDING_EXISTS",
                    "You already have a request waiting for review");
        }
        return null;
    }

    private void requireEligible(User user) {
        ApiException blocked = blocker(user);
        if (blocked != null) {
            throw blocked;
        }
    }

    // ---- Admin review queue ----

    public Page<TeacherApplicationDTO> list(TeacherApplicationStatus status, int page, int size) {
        // A pending queue reads oldest first; history reads newest first.
        Sort sort = status == TeacherApplicationStatus.PENDING
                ? Sort.by(Sort.Direction.ASC, "createdAt", "id")
                : Sort.by(Sort.Direction.DESC, "createdAt", "id");
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), sort);
        Page<TeacherApplication> rows = status == null
                ? applicationRepository.findAll(pageable)
                : applicationRepository.findByStatus(status, pageable);
        Map<Long, User> users = usersFor(rows.getContent());
        return rows.map(a -> TeacherApplicationDTO.of(a, users.get(a.getUserId()), users.get(a.getReviewedByUserId())));
    }

    public TeacherApplicationDTO get(Long id) {
        TeacherApplication app = load(id);
        Map<Long, User> users = usersFor(List.of(app));
        return TeacherApplicationDTO.of(app, users.get(app.getUserId()), users.get(app.getReviewedByUserId()));
    }

    /** Approve: the applicant becomes TEACHER through the console's own role change (audited as SET_ROLE). */
    @Transactional
    public TeacherApplicationDTO approve(Long id, String actingEmail) {
        User reviewer = requireModerator(actingEmail);
        TeacherApplication app = loadPending(id);
        User applicant = loadUser(app.getUserId());
        if (applicant.getRole() == User.Role.ADMIN) {
            throw new ApiException(HttpStatus.CONFLICT, "TEACHER_APPLY_APPLICANT_ADMIN",
                    "The applicant is an admin; their role is not changed from here");
        }
        if (applicant.getRole() != User.Role.TEACHER) {
            adminService.setRole(applicant.getId(), User.Role.TEACHER, null, actingEmail);
        }
        markReviewed(app, TeacherApplicationStatus.APPROVED, null, reviewer);
        audit(actingEmail, "TEACHER_APPLICATION_APPROVE", applicant, "#" + app.getId() + " " + app.getInstitutionName());

        emailDispatchService.sendTeacherApplicationDecisionEmail(
                applicant.getEmail(), applicant.getUsername(), true, null, applicant.getPreferredLocale());
        notificationDispatchService.notify(applicant.getId(), Event.APPROVED, app.getId(),
                applicant.getPreferredLocale(), null, null);
        return TeacherApplicationDTO.of(app, applicant, reviewer);
    }

    @Transactional
    public TeacherApplicationDTO reject(Long id, String reason, String actingEmail) {
        User reviewer = requireModerator(actingEmail);
        String cleanReason = reason == null ? "" : reason.trim();
        if (cleanReason.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TEACHER_APPLY_REASON_REQUIRED",
                    "A reason is required to reject a request");
        }
        TeacherApplication app = loadPending(id);
        User applicant = loadUser(app.getUserId());
        markReviewed(app, TeacherApplicationStatus.REJECTED, cleanReason, reviewer);
        audit(actingEmail, "TEACHER_APPLICATION_REJECT", applicant, "#" + app.getId() + " " + cleanReason);

        emailDispatchService.sendTeacherApplicationDecisionEmail(
                applicant.getEmail(), applicant.getUsername(), false, cleanReason, applicant.getPreferredLocale());
        notificationDispatchService.notify(applicant.getId(), Event.REJECTED, app.getId(),
                applicant.getPreferredLocale(), null, cleanReason);
        return TeacherApplicationDTO.of(app, applicant, reviewer);
    }

    private void markReviewed(TeacherApplication app, TeacherApplicationStatus status, String reason, User reviewer) {
        app.setStatus(status);
        app.setRejectionReason(reason);
        app.setReviewedByUserId(reviewer.getId());
        app.setReviewedAt(LocalDateTime.now(clock));
        applicationRepository.save(app);
    }

    /** Same gate as the controller's @PreAuthorize, repeated here so a new caller cannot skip it. */
    private User requireModerator(String actingEmail) {
        adminService.requireCapability(actingEmail, AdminCapability.MODERATION);
        return loadUserByEmail(actingEmail);
    }

    /** Active admins holding MODERATION: they get the "new request" notification. */
    private List<User> moderators() {
        Set<Long> ids = permissionRepository.findByCapability(AdminCapability.MODERATION).stream()
                .map(AdminPermission::getAdminUserId)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return List.of();
        }
        return userRepository.findAllById(ids).stream()
                .filter(u -> u.getRole() == User.Role.ADMIN && Boolean.TRUE.equals(u.getIsActive()))
                .toList();
    }

    private Map<Long, User> usersFor(List<TeacherApplication> apps) {
        Set<Long> ids = new HashSet<>();
        for (TeacherApplication a : apps) {
            ids.add(a.getUserId());
            if (a.getReviewedByUserId() != null) {
                ids.add(a.getReviewedByUserId());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        return userRepository.findAllById(ids).stream().collect(Collectors.toMap(User::getId, Function.identity()));
    }

    private void audit(String actor, String action, User target, String detail) {
        String trimmed = detail != null && detail.length() > 500 ? detail.substring(0, 500) : detail;
        auditRepository.save(new AdminAuditLog(actor, action, target.getId(), target.getUsername(), trimmed));
    }

    private TeacherApplication load(Long id) {
        return applicationRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TEACHER_APPLY_NOT_FOUND",
                        "Teacher request not found"));
    }

    private TeacherApplication loadPending(Long id) {
        TeacherApplication app = load(id);
        if (app.getStatus() != TeacherApplicationStatus.PENDING) {
            throw new ApiException(HttpStatus.CONFLICT, "TEACHER_APPLY_ALREADY_REVIEWED",
                    "This request was already reviewed");
        }
        return app;
    }

    private User loadUser(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ADMIN_USER_NOT_FOUND", "User not found"));
    }

    private User loadUserByEmail(String email) {
        return userRepository.findByEmailIgnoreCase(email.trim())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "AUTH_USER_NOT_FOUND", "User not found"));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
