package com.apiarena.sandboxservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;

class CommandLimitsTest {

    @TempDir
    Path dir;

    private final SandboxService service = new SandboxService(1);

    /** The child keeps the output open, like buildx under the docker CLI. */
    @Test
    void stopsTheCommandAndItsChildrenAtTheTimeLimit() {
        Path alive = dir.resolve("alive");
        var result = assertTimeoutPreemptively(Duration.ofSeconds(8), () -> service.runDockerCommand(
                List.of("sh", "-c", "echo started; (sleep 5; touch " + alive + ") & wait"), dir, 1, true));

        assertEquals(124, result.exitCode());
        assertTrue(result.output().contains("started"));
        assertTrue(result.output().contains("time limit"));
        assertDoesNotAppear(alive);
    }

    @Test
    void stopsTheCommandAtTheDiskLimit() {
        ReflectionTestUtils.setField(service, "buildMaxDisk", DataSize.ofMegabytes(-1_000_000_000L));

        var result = assertTimeoutPreemptively(Duration.ofSeconds(8),
                () -> service.runDockerCommand(List.of("sleep", "30"), dir, 60, true));

        assertEquals(124, result.exitCode());
        assertTrue(result.output().contains("disk limit"));
    }

    @Test
    void keepsTheEndOfAHugeOutput() throws Exception {
        var result = service.runDockerCommand(
                List.of("sh", "-c", "head -c 20000000 /dev/zero | tr '\\0' x; echo; echo the-error; exit 3"), dir, 30, true);

        assertEquals(3, result.exitCode());
        assertTrue(result.output().length() <= 2_100_000);
        assertTrue(result.output().endsWith("the-error\n"));
    }

    /** The first two are ours to forgive; the others are mistakes in the project. */
    @Test
    void tellsANetworkFailureFromAMistakeInTheProject() {
        assertTrue(SandboxService.isNetworkFailure(
                "[ERROR] Could not transfer artifact a:b:jar:1 from/to central (https://repo.maven.apache.org/maven2): timed out"));
        assertTrue(SandboxService.isNetworkFailure("ERROR: failed to resolve source metadata for docker.io/library/maven"));
        assertFalse(SandboxService.isNetworkFailure("[ERROR] Could not find artifact a:b:jar:1 in central"));
        assertFalse(SandboxService.isNetworkFailure("[ERROR] COMPILATION ERROR : cannot find symbol"));
    }

    private static void assertDoesNotAppear(Path file) {
        try {
            Thread.sleep(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        assertFalse(Files.exists(file), "the child outlived the command");
    }
}
