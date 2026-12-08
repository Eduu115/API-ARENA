package com.apiarena.authservice.model.services;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.apiarena.authservice.exception.ApiException;

import com.apiarena.authservice.model.dto.ProfileComplianceRequest;
import com.apiarena.authservice.model.dto.PublicProfileDTO;
import com.apiarena.authservice.model.dto.RewardRequest;
import com.apiarena.authservice.model.dto.UpdateProfileRequest;
import com.apiarena.authservice.model.dto.UserDTO;
import com.apiarena.authservice.model.entities.User;
import com.apiarena.authservice.util.AccountStatus;
import com.apiarena.authservice.util.ComplianceRules;
import com.apiarena.authservice.util.LocaleSupport;
import com.apiarena.authservice.model.entities.AccountDeletion;
import com.apiarena.authservice.repository.AccountDeletionRepository;
import com.apiarena.authservice.repository.AdminPermissionRepository;
import com.apiarena.authservice.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import jakarta.transaction.Transactional;

@Service
public class UserService implements IUserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    private static final Duration LAST_SEEN_TOUCH_INTERVAL = Duration.ofMinutes(2);

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AdminPermissionRepository adminPermissionRepository;

    @Autowired
    private AccountDeletionRepository accountDeletionRepository;

    @Autowired
    private ObjectMapper objectMapper;

    /** Days a deleted account's email stays reserved and its archive kept before the purge job removes it. */
    @Value("${app.account-deletion.retention-days:14}")
    private int deletionRetentionDays;

    @Autowired
    private EmailDispatchService emailDispatchService;

    @Autowired
    private IRefreshTokenService refreshTokenService;

    @Autowired
    private SubmissionPurgeDispatchService submissionPurgeDispatchService;

    @Autowired
    private WeeklyStreakService weeklyStreakService;

    @Autowired
    private AchievementService achievementService;

    @Autowired
    private TwoFactorMethodService twoFactorMethodService;

    @Autowired
    private NewChallengeNotificationDispatchService newChallengeNotificationDispatchService;

    @Autowired
    private com.apiarena.authservice.kafka.UserActivityPublisher userActivityPublisher;

    @Autowired
    private SocialDataDispatchService socialDataDispatchService;

    @Autowired
    private com.apiarena.authservice.repository.TeacherApplicationRepository teacherApplicationRepository;

    @Autowired
    private UserOwnedDataPurger userOwnedDataPurger;

    @Override
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        User user = userRepository.findByEmailIgnoreCase(email.trim())
            .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + email));
        liftExpiredBan(user);
        AccountStatus.requireLoginAllowed(user, email);
        // ROLE_* plus, for admins, one CAP_* authority per granted capability (gates BI vs moderation).
        List<GrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()));
        if (user.getRole() == User.Role.ADMIN) {
            adminPermissionRepository.findByAdminUserId(user.getId()).forEach(p ->
                authorities.add(new SimpleGrantedAuthority("CAP_" + p.getCapability().name())));
        }
        return org.springframework.security.core.userdetails.User.builder()
            .username(user.getEmail())
            .password(user.getPasswordHash())
            .authorities(authorities)
            .build();
    }

    /** Temporary bans auto-expire: reactivate on the next login/auth check once the deadline passes. */
    private void liftExpiredBan(User user) {
        if (!Boolean.TRUE.equals(user.getIsActive())
                && user.getBannedUntil() != null
                && LocalDateTime.now().isAfter(user.getBannedUntil())) {
            user.setIsActive(true);
            user.setBanReason(null);
            user.setBannedAt(null);
            user.setBannedUntil(null);
            user.setWarnings(0);
            userRepository.save(user);
        }
    }

    @Override
    public UserDTO getUserById(Long id) {
        User user = userRepository.findById(id)
            .orElseThrow(() -> new IllegalArgumentException("User not found with id: " + id));
        return toDto(user);
    }

    @Override
    public PublicProfileDTO getPublicProfile(Long id) {
        User user = userRepository.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        if (!AccountStatus.isLoginAllowed(user)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found");
        }
        var streakState = weeklyStreakService.findState(id).orElse(null);
        return PublicProfileDTO.fromEntity(user, streakState);
    }

    @Override
    public UserDTO getUserByEmail(String email) {
        User user = userRepository.findByEmailIgnoreCase(email.trim())
            .orElseThrow(() -> new IllegalArgumentException("User not found with email: " + email));
        return toDto(user);
    }

    private UserDTO toDto(User user) {
        return twoFactorMethodService.enrich(UserDTO.fromEntity(user), user);
    }

    @Override
    @Transactional
    public UserDTO updateProfile(Long userId, UpdateProfileRequest request) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new IllegalArgumentException("User not found with id: " + userId));

        if (request.getAvatarUrl() != null) {
            user.setAvatarUrl(request.getAvatarUrl());
        }
        if (request.getBio() != null) {
            user.setBio(request.getBio());
        }
        if (request.getGithubUsername() != null) {
            user.setGithubUsername(request.getGithubUsername());
        }
        if (request.getNewChallengeEmailAlerts() != null) {
            if (user.getRole() != User.Role.STUDENT) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "New challenge email alerts are only available for student accounts");
            }
            user.setNewChallengeEmailAlerts(request.getNewChallengeEmailAlerts());
        }
        if (request.getPreferredLocale() != null) {
            user.setPreferredLocale(LocaleSupport.normalize(request.getPreferredLocale()));
        }

        User savedUser = userRepository.save(user);
        achievementService.syncForUserId(userId);
        return toDto(savedUser);
    }

    @Override
    @Transactional
    public UserDTO completeProfileCompliance(Long userId, ProfileComplianceRequest request) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new IllegalArgumentException("User not found with id: " + userId));

        if (!ComplianceRules.requiresProfileCompliance(user)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "AUTH_COMPLIANCE_ALREADY_COMPLETE",
                    "Profile compliance data is already on file");
        }

        ComplianceRules.validateDateOfBirth(request.getDateOfBirth());
        ComplianceRules.requireTermsAccepted(request.isAcceptTerms());

        user.setDateOfBirth(request.getDateOfBirth());
        user.setPrivacyConsentAt(LocalDateTime.now());
        user.setPrivacyConsentVersion(ComplianceRules.CURRENT_CONSENT_VERSION);

        User savedUser = userRepository.save(user);
        return toDto(savedUser);
    }

    @Override
    @Transactional
    public void updateLastLogin(String email) {
        User user = userRepository.findByEmailIgnoreCase(email.trim())
            .orElseThrow(() -> new IllegalArgumentException("User not found with email: " + email));
        LocalDateTime now = LocalDateTime.now();
        user.setLastLogin(now);
        user.setLastSeenAt(now);
        userRepository.save(user);
    }

    @Override
    public User getUserEntityByEmail(String email) {
        return userRepository.findByEmailIgnoreCase(email.trim())
            .orElseThrow(() -> new IllegalArgumentException("User not found with email: " + email));
    }

    @Override
    @Transactional
    public void applyReward(Long userId, RewardRequest request) {
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new IllegalArgumentException("User not found with id: " + userId));

        int xp = request.getXpEarned() != null ? request.getXpEarned() : 0;
        int elo = request.getEloChange() != null ? request.getEloChange() : 0;
        int eloBefore = user.getRating() != null ? user.getRating() : 1000;
        int levelBefore = user.getLevel() != null ? user.getLevel() : 1;
        String tierBefore = com.apiarena.authservice.util.EloTier.of(eloBefore);

        user.setExperiencePoints(user.getExperiencePoints() + xp);
        user.setRating(user.getRating() + elo);

        user.setLevel(calculateLevel(user.getExperiencePoints()));

        if (Boolean.TRUE.equals(request.getIsFirstCompletion())) {
            user.setTotalChallengesCompleted(user.getTotalChallengesCompleted() + 1);
        }

        userRepository.save(user);

        int eloAfter = user.getRating() != null ? user.getRating() : eloBefore;
        int levelAfter = user.getLevel() != null ? user.getLevel() : levelBefore;
        String tierAfter = com.apiarena.authservice.util.EloTier.of(eloAfter);
        Long submissionId = request.getSubmissionId();
        userActivityPublisher.elo(userId, submissionId, request.getChallengeId(), eloBefore, eloAfter);
        userActivityPublisher.level(userId, submissionId, levelBefore, levelAfter);
        userActivityPublisher.tier(userId, submissionId, tierBefore, tierAfter);

        int pipelineScore = request.getPipelineTotalScore() != null ? request.getPipelineTotalScore() : 0;
        WeeklyStreakService.StreakMilestone streak = weeklyStreakService.recordActivity(
                userId, xp, request.getChallengeId(), pipelineScore);
        if (streak != null) {
            userActivityPublisher.streak(userId, streak.weeks(), streak.isoYear(), streak.isoWeek());
        }
        achievementService.syncForUserId(userId);
    }

    private int calculateLevel(int totalXp) {
        // level = floor((1 + sqrt(1 + 8*xp/300)) / 2)
        // L1: 0, L2: 300, L3: 900, L4: 1800, L5: 3000, L6: 4500 ...
        return (int) Math.floor((1.0 + Math.sqrt(1.0 + 8.0 * totalXp / 300.0)) / 2.0);
    }

    @Override
    @Transactional
    public void sendNotificationEmail(Long userId, String title, String body, String importanceLabel) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        emailDispatchService.sendNotificationAlertEmail(
                user.getEmail(),
                user.getUsername(),
                title,
                body != null ? body : "",
                importanceLabel);
    }

    @Override
    @Transactional
    public void addDevelopmentTimeSeconds(Long userId, int seconds) {
        if (seconds <= 0) {
            return;
        }
        int capped = Math.min(seconds, 604800);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with id: " + userId));
        long cur = user.getTotalDevelopmentSeconds() != null ? user.getTotalDevelopmentSeconds() : 0L;
        user.setTotalDevelopmentSeconds(cur + capped);
        userRepository.save(user);
        achievementService.syncForUserId(userId);
    }

    @Override
    @Transactional
    public void addBrowsingTimeSeconds(Long userId, int seconds) {
        if (seconds <= 0) {
            return;
        }
        int capped = Math.min(seconds, 120);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with id: " + userId));
        long cur = user.getTotalBrowsingSeconds() != null ? user.getTotalBrowsingSeconds() : 0L;
        user.setTotalBrowsingSeconds(cur + capped);
        touchLastSeenIfDue(user);
        userRepository.save(user);
        achievementService.syncForUserId(userId);
    }

    private void touchLastSeenIfDue(User user) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime previous = user.getLastSeenAt();
        if (previous == null || previous.isBefore(now.minus(LAST_SEEN_TOUCH_INTERVAL))) {
            user.setLastSeenAt(now);
        }
    }

    @Override
    @Transactional
    public void notifyNewChallengeEmailSubscribers(Long challengeId, String challengeTitle, Long createdByUserId) {
        if (challengeId == null) {
            return;
        }
        List<User> subscribers = userRepository.findByRoleAndEmailVerifiedTrueAndNewChallengeEmailAlertsTrue(
                User.Role.STUDENT);
        String title = challengeTitle != null && !challengeTitle.isBlank() ? challengeTitle : "New challenge";
        int notified = 0;
        for (User u : subscribers) {
            if (createdByUserId != null && createdByUserId.equals(u.getId())) {
                continue;
            }
            emailDispatchService.sendNewChallengePublishedEmail(
                    u.getEmail(), u.getUsername(), title, challengeId, u.getPreferredLocale());
            newChallengeNotificationDispatchService.notifySubscriber(
                    u.getId(), challengeId, title, u.getPreferredLocale());
            notified++;
        }
        log.info("New challenge {} published: notified {} newsletter subscriber(s)", challengeId, notified);
    }

    @Override
    public java.util.Map<String, Object> exportUserData(String email) {
        User u = getUserEntityByEmail(email);

        java.util.Map<String, Object> account = new java.util.LinkedHashMap<>();
        account.put("id", u.getId());
        account.put("username", u.getUsername());
        account.put("email", u.getEmail());
        account.put("role", u.getRole() != null ? u.getRole().name() : null);
        account.put("dateOfBirth", u.getDateOfBirth());
        account.put("emailVerified", u.getEmailVerified());
        account.put("betaLegacy", u.getBetaLegacy());
        account.put("createdAt", u.getCreatedAt());
        account.put("updatedAt", u.getUpdatedAt());
        account.put("lastLogin", u.getLastLogin());
        account.put("lastSeenAt", u.getLastSeenAt());

        java.util.Map<String, Object> profile = new java.util.LinkedHashMap<>();
        profile.put("avatarUrl", u.getAvatarUrl());
        profile.put("bio", u.getBio());
        profile.put("githubUsername", u.getGithubUsername());
        profile.put("preferredLocale", u.getPreferredLocale());

        java.util.Map<String, Object> activity = new java.util.LinkedHashMap<>();
        activity.put("rating", u.getRating());
        activity.put("level", u.getLevel());
        activity.put("experiencePoints", u.getExperiencePoints());
        activity.put("totalChallengesCompleted", u.getTotalChallengesCompleted());
        activity.put("totalTestsPassed", u.getTotalTestsPassed());
        activity.put("totalDevelopmentSeconds", u.getTotalDevelopmentSeconds());
        activity.put("totalBrowsingSeconds", u.getTotalBrowsingSeconds());

        java.util.Map<String, Object> consent = new java.util.LinkedHashMap<>();
        consent.put("privacyConsentAt", u.getPrivacyConsentAt());
        consent.put("privacyConsentVersion", u.getPrivacyConsentVersion());
        consent.put("newChallengeEmailAlerts", u.getNewChallengeEmailAlerts());

        java.util.Map<String, Object> root = new java.util.LinkedHashMap<>();
        root.put("exportedAt", LocalDateTime.now().toString());
        root.put("account", account);
        root.put("profile", profile);
        root.put("activity", activity);
        root.put("consent", consent);
        root.put("social", socialDataDispatchService.exportUserData(u.getId()));
        root.put("teacherApplications", teacherApplicationRepository.findByUserIdOrderByCreatedAtDesc(u.getId())
                .stream()
                .map(a -> {
                    java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
                    row.put("id", a.getId());
                    row.put("status", a.getStatus() != null ? a.getStatus().name() : null);
                    row.put("institutionName", a.getInstitutionName());
                    row.put("institutionalEmail", a.getInstitutionalEmail());
                    row.put("institutionalEmailVerifiedAt", a.getInstitutionalEmailVerifiedAt());
                    row.put("personalEmail", a.getPersonalEmail());
                    row.put("subject", a.getSubject());
                    row.put("message", a.getMessage());
                    row.put("rejectionReason", a.getRejectionReason());
                    row.put("reviewedAt", a.getReviewedAt());
                    row.put("createdAt", a.getCreatedAt());
                    return row;
                })
                .toList());
        root.put("note", "Submissions and uploaded files are available from the Submissions area of the app.");
        return root;
    }

    /**
     * Self-service deletion (deferred): archives a snapshot, reserves the email for the retention window,
     * frees the live account and emails the user. Full/immediate erasure of the archive is via privacy contact.
     */
    @Override
    @Transactional
    public void deleteAccount(String email) {
        User user = getUserEntityByEmail(email);
        String normalizedEmail = user.getEmail().trim().toLowerCase();
        String username = user.getUsername();
        String locale = user.getPreferredLocale();

        LocalDateTime purgeAfter = LocalDateTime.now().plusDays(deletionRetentionDays);
        String snapshot = serializeSnapshot(exportUserData(email));
        accountDeletionRepository.save(new AccountDeletion(normalizedEmail, username, snapshot, purgeAfter));

        hardErase(user);

        emailDispatchService.sendAccountDeletionEmail(normalizedEmail, username, purgeAfter, locale);
    }

    /**
     * Admin/staff erasure (immediate): wipes the account now with no archive, no email reservation and no
     * notification email. Used by the admin console; the self-service path uses the deferred flow instead.
     */
    @Override
    @Transactional
    public void eraseAccountImmediately(String email) {
        hardErase(getUserEntityByEmail(email));
    }

    /**
     * Purge the live account: cross-service submission/ZIP data, sessions, the auth rows that hang off
     * the user (badges, streak, weekly progress, 2FA), then the row. Postgres ON DELETE CASCADE removes
     * refresh tokens, friendships, notifications, achievements, leaderboard and group links.
     */
    private void hardErase(User user) {
        socialDataDispatchService.purgeUserData(user.getId());
        submissionPurgeDispatchService.purgeUserData(user.getId());
        refreshTokenService.revokeAllUserTokens(user);
        userOwnedDataPurger.purge(user.getId());
        userRepository.delete(user);
    }

    /** True while a deleted account's email is still reserved (blocks re-registration until purge). */
    @Override
    public boolean isEmailReserved(String email) {
        return accountDeletionRepository.existsByEmailIgnoreCase(email.trim().toLowerCase());
    }

    /** Scheduled purge: drop archives past their retention window; the email frees up then. */
    @Override
    @Transactional
    public int purgeExpiredAccountDeletions() {
        List<AccountDeletion> due = accountDeletionRepository.findByPurgeAfterBefore(LocalDateTime.now());
        if (!due.isEmpty()) {
            accountDeletionRepository.deleteAll(due);
        }
        return due.size();
    }

    private String serializeSnapshot(java.util.Map<String, Object> data) {
        try {
            return objectMapper.writeValueAsString(data);
        } catch (Exception e) {
            // Never block the deletion on a serialization hiccup; keep a minimal marker instead.
            log.error("Failed to serialize deletion snapshot: {}", e.getMessage());
            return "{}";
        }
    }

    @Override
    @Transactional
    public void deactivateAccount(String email) {
        User user = getUserEntityByEmail(email);
        user.setIsActive(false);
        user.setDeactivatedAt(LocalDateTime.now());
        userRepository.save(user);
        refreshTokenService.revokeAllUserTokens(user);
    }
}
