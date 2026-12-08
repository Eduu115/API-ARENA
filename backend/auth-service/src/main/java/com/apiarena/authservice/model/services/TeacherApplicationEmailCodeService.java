package com.apiarena.authservice.model.services;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.apiarena.authservice.exception.ApiException;
import com.apiarena.authservice.model.entities.TeacherApplicationEmailCode;
import com.apiarena.authservice.model.entities.User;
import com.apiarena.authservice.repository.TeacherApplicationEmailCodeRepository;
import com.apiarena.authservice.security.RedisRateLimiter;

import lombok.RequiredArgsConstructor;

/**
 * Codes that prove the applicant reads the institutional mailbox. Same rules as the email 2FA codes
 * ({@link EmailTwoFactorCodeService}): 6 digits, hashed, 10 minutes, single use, 5 attempts,
 * 1 send per 60 seconds and 5 per hour per user. A code only works for the address it was sent to.
 */
@Service
@RequiredArgsConstructor
public class TeacherApplicationEmailCodeService {

    static final Duration TTL = Duration.ofMinutes(10);
    static final int MAX_ATTEMPTS = 5;
    static final int SENDS_PER_MINUTE = 1;
    static final int SENDS_PER_HOUR = 5;

    private final TeacherApplicationEmailCodeRepository codeRepository;
    private final PasswordEncoder passwordEncoder;
    private final RedisRateLimiter rateLimiter;
    private final TwoFactorCodeGenerator codeGenerator;
    private final EmailDispatchService emailDispatchService;
    private final Clock clock;

    private String dummyHash;

    static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    /** Store a new code for {@code institutionalEmail} and send it there. */
    @Transactional
    public void issue(User user, String institutionalEmail) {
        assertSendAllowed(user.getId());
        String email = normalize(institutionalEmail);
        String code = codeGenerator.nextCode();
        LocalDateTime now = LocalDateTime.now(clock);
        TeacherApplicationEmailCode row = new TeacherApplicationEmailCode();
        row.setUserId(user.getId());
        row.setEmail(email);
        row.setCodeHash(passwordEncoder.encode(code));
        row.setCreatedAt(now);
        row.setExpiresAt(now.plus(TTL));
        row.setAttempts(0);
        codeRepository.save(row);
        emailDispatchService.sendTeacherApplicationCodeEmail(
                email, user.getUsername(), code, user.getPreferredLocale());
    }

    /**
     * Consume the latest code if it matches. Only the newest code counts, like the 2FA codes.
     * noRollbackFor: a wrong guess must keep its attempt even though the request fails.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public void verify(Long userId, String institutionalEmail, String rawCode) {
        String code = rawCode == null ? "" : rawCode.trim();
        TeacherApplicationEmailCode row = codeRepository
                .findFirstByUserIdOrderByCreatedAtDescIdDesc(userId)
                .orElse(null);
        if (row == null || !row.getEmail().equals(normalize(institutionalEmail))) {
            passwordEncoder.matches(code, dummyHash());
            throw invalid();
        }
        boolean matches = passwordEncoder.matches(code, row.getCodeHash());
        if (row.getConsumedAt() != null) {
            throw matches
                    ? new ApiException(HttpStatus.UNAUTHORIZED, "TEACHER_APPLY_CODE_REUSED", "That code was already used")
                    : invalid();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (row.getExpiresAt() == null || !row.getExpiresAt().isAfter(now)) {
            throw matches
                    ? new ApiException(HttpStatus.UNAUTHORIZED, "TEACHER_APPLY_CODE_EXPIRED", "That code has expired")
                    : invalid();
        }
        if (row.getAttempts() >= MAX_ATTEMPTS) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "TEACHER_APPLY_CODE_ATTEMPTS",
                    "Too many attempts. Request a new code");
        }
        row.setAttempts(row.getAttempts() + 1);
        if (!matches) {
            codeRepository.save(row);
            throw invalid();
        }
        row.setConsumedAt(now);
        codeRepository.save(row);
    }

    private void assertSendAllowed(Long userId) {
        String id = String.valueOf(userId);
        if (!rateLimiter.check("teacher-apply-email:60s:" + id, SENDS_PER_MINUTE, Duration.ofSeconds(60)).allowed()
                || !rateLimiter.check("teacher-apply-email:1h:" + id, SENDS_PER_HOUR, Duration.ofHours(1)).allowed()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TEACHER_APPLY_CODE_RATE_LIMIT",
                    "Wait a moment before requesting another code");
        }
    }

    private String dummyHash() {
        if (dummyHash == null) {
            dummyHash = passwordEncoder.encode("000000");
        }
        return dummyHash;
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "TEACHER_APPLY_CODE_INVALID", "Invalid code");
    }
}
