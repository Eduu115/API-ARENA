package com.apiarena.sandboxservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import com.apiarena.sandboxservice.model.dto.BuildRequest;
import com.apiarena.sandboxservice.repository.SandboxExecutionRepository;

class BuildQueueTest {

    /** A build without a ZIP fails on its first save(), which is enough to see who holds a slot. */
    @Test
    void neverRunsMoreBuildsThanSlotsAndReleasesThemOnFailure() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        SandboxExecutionRepository repository = mock(SandboxExecutionRepository.class);
        when(repository.save(any())).thenAnswer(call -> {
            peak.accumulateAndGet(running.incrementAndGet(), Math::max);
            Thread.sleep(50);
            running.decrementAndGet();
            throw new IllegalStateException("database down");
        });
        SandboxService service = new SandboxService(2);
        ReflectionTestUtils.setField(service, "executionRepository", repository);
        ReflectionTestUtils.setField(service, "runnerMode", "dind");

        int submissions = 10;
        CountDownLatch finished = new CountDownLatch(submissions);
        ExecutorService pool = Executors.newFixedThreadPool(submissions);
        for (int i = 0; i < submissions; i++) {
            pool.submit(() -> {
                try {
                    service.buildAndRun(new BuildRequest());
                } finally {
                    finished.countDown();
                }
            });
        }

        assertEquals(true, finished.await(10, TimeUnit.SECONDS), "a failed build kept its slot");
        pool.shutdown();
        assertEquals(2, peak.get());
    }

    @Test
    void rejectsAQueueThatCouldNeverAdvance() {
        assertThrows(IllegalArgumentException.class, () -> new SandboxService(0));
    }

    /** Either of these makes every waiting submission hold one of the 5 pooled connections. */
    @Test
    void waitingSubmissionsDoNotHoldADatabaseConnection() throws Exception {
        assertFalse(SandboxService.class.getMethod("buildAndRun", BuildRequest.class)
                .isAnnotationPresent(Transactional.class));
        Properties properties = new Properties();
        try (InputStream in = SandboxService.class.getResourceAsStream("/application.properties")) {
            properties.load(in);
        }
        assertEquals("false", properties.getProperty("spring.jpa.open-in-view"));
    }
}
