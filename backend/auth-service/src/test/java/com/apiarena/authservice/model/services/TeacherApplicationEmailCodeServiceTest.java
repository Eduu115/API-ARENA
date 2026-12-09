package com.apiarena.authservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.apiarena.authservice.exception.ApiException;
import com.apiarena.authservice.model.entities.TeacherApplicationEmailCode;
import com.apiarena.authservice.model.entities.User;
import com.apiarena.authservice.repository.TeacherApplicationEmailCodeRepository;
import com.apiarena.authservice.security.RedisRateLimiter;

class TeacherApplicationEmailCodeServiceTest {

    private static final String CODE = "654321";
    private static final String SCHOOL = "teacher@school.example";

    private final List<TeacherApplicationEmailCode> rows = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong();
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);

    private RedisRateLimiter rateLimiter;
    private EmailDispatchService emailDispatchService;
    private TeacherApplicationEmailCodeService service;
    private User user;

    @BeforeEach
    void setUp() {
        TeacherApplicationEmailCodeRepository repository = mock(TeacherApplicationEmailCodeRepository.class);
        rateLimiter = mock(RedisRateLimiter.class);
        emailDispatchService = mock(EmailDispatchService.class);
        when(rateLimiter.check(anyString(), anyInt(), any())).thenReturn(allowed());
        when(repository.save(any())).thenAnswer(inv -> store(inv.getArgument(0)));
        when(repository.findFirstByUserIdOrderByCreatedAtDescIdDesc(any()))
                .thenAnswer(inv -> latest(inv.getArgument(0)));
        service = new TeacherApplicationEmailCodeService(
                repository, encoder, rateLimiter, () -> CODE, emailDispatchService, Clock.systemUTC());
        user = new User("profx", "profx@apiarena.dev", "hash", User.Role.STUDENT);
        user.setId(9L);
        user.setPreferredLocale("es");
    }

    @Test
    void codeIsHashedSentToInstitutionalAddressAndSingleUse() {
        service.issue(user, "  Teacher@School.example ");
        TeacherApplicationEmailCode stored = rows.get(0);
        assertEquals(SCHOOL, stored.getEmail());
        assertNotEquals(CODE, stored.getCodeHash());
        assertTrue(encoder.matches(CODE, stored.getCodeHash()));
        assertTrue(stored.getExpiresAt().isAfter(stored.getCreatedAt().plusMinutes(9)));
        assertTrue(stored.getExpiresAt().isBefore(stored.getCreatedAt().plusMinutes(11)));
        verify(emailDispatchService).sendTeacherApplicationCodeEmail(SCHOOL, "profx", CODE, "es");

        service.verify(user.getId(), "TEACHER@school.example", CODE);
        assertNotNull(stored.getConsumedAt());

        ApiException reused = assertThrows(ApiException.class,
                () -> service.verify(user.getId(), SCHOOL, CODE));
        assertEquals("TEACHER_APPLY_CODE_REUSED", reused.getCode());
    }

    @Test
    void codeOnlyWorksForTheAddressItWasSentTo() {
        service.issue(user, SCHOOL);
        ApiException other = assertThrows(ApiException.class,
                () -> service.verify(user.getId(), "someone@else.example", CODE));
        assertEquals("TEACHER_APPLY_CODE_INVALID", other.getCode());
        assertNull(rows.get(0).getConsumedAt());
    }

    @Test
    void expiredCodeIsRejected() {
        service.issue(user, SCHOOL);
        rows.get(0).setExpiresAt(LocalDateTime.now(Clock.systemUTC()).minusMinutes(1));
        ApiException expired = assertThrows(ApiException.class,
                () -> service.verify(user.getId(), SCHOOL, CODE));
        assertEquals("TEACHER_APPLY_CODE_EXPIRED", expired.getCode());
        assertNull(rows.get(0).getConsumedAt());
    }

    @Test
    void fifthWrongAttemptLocksTheCode() {
        service.issue(user, SCHOOL);
        for (int i = 0; i < 5; i++) {
            ApiException wrong = assertThrows(ApiException.class,
                    () -> service.verify(user.getId(), SCHOOL, "000000"));
            assertEquals("TEACHER_APPLY_CODE_INVALID", wrong.getCode());
        }
        assertEquals(5, rows.get(0).getAttempts());
        ApiException locked = assertThrows(ApiException.class,
                () -> service.verify(user.getId(), SCHOOL, CODE));
        assertEquals("TEACHER_APPLY_CODE_ATTEMPTS", locked.getCode());
        assertNull(rows.get(0).getConsumedAt());
    }

    @Test
    void sendsAreRateLimitedPerMinuteAndPerHour() {
        when(rateLimiter.check(org.mockito.ArgumentMatchers.startsWith("teacher-apply-email:60s:"), anyInt(), any()))
                .thenReturn(denied());
        ApiException burst = assertThrows(ApiException.class, () -> service.issue(user, SCHOOL));
        assertEquals("TEACHER_APPLY_CODE_RATE_LIMIT", burst.getCode());

        when(rateLimiter.check(org.mockito.ArgumentMatchers.startsWith("teacher-apply-email:60s:"), anyInt(), any()))
                .thenReturn(allowed());
        when(rateLimiter.check(org.mockito.ArgumentMatchers.startsWith("teacher-apply-email:1h:"), anyInt(), any()))
                .thenReturn(denied());
        ApiException hour = assertThrows(ApiException.class, () -> service.issue(user, SCHOOL));
        assertEquals("TEACHER_APPLY_CODE_RATE_LIMIT", hour.getCode());
        assertTrue(rows.isEmpty());
    }

    private TeacherApplicationEmailCode store(TeacherApplicationEmailCode row) {
        if (row.getId() == null) {
            row.setId(ids.incrementAndGet());
        }
        rows.removeIf(existing -> existing.getId().equals(row.getId()));
        rows.add(row);
        return row;
    }

    private Optional<TeacherApplicationEmailCode> latest(Long userId) {
        return rows.stream()
                .filter(row -> userId.equals(row.getUserId()))
                .max(Comparator.comparing(TeacherApplicationEmailCode::getCreatedAt)
                        .thenComparing(TeacherApplicationEmailCode::getId));
    }

    private static RedisRateLimiter.RateLimitDecision allowed() {
        return new RedisRateLimiter.RateLimitDecision(true, 5, 4, 60);
    }

    private static RedisRateLimiter.RateLimitDecision denied() {
        return new RedisRateLimiter.RateLimitDecision(false, 1, 0, 60);
    }
}
