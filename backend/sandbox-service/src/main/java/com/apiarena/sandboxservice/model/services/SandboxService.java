package com.apiarena.sandboxservice.model.services;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.unit.DataSize;

import jakarta.annotation.PostConstruct;

import com.apiarena.sandboxservice.model.dto.BuildRequest;
import com.apiarena.sandboxservice.model.dto.SandboxExecutionDTO;
import com.apiarena.sandboxservice.model.entities.SandboxExecution;
import com.apiarena.sandboxservice.repository.SandboxExecutionRepository;

@Service
public class SandboxService {

    private static final Logger log = LoggerFactory.getLogger(SandboxService.class);

    private static final int PROCESS_CANDIDATE_PORT = 9100;
    private static final int STARTUP_WAIT_SEC = 90;
    /** Characters of command output kept (the last ones: that is where the error is). */
    private static final int MAX_OUTPUT_CHARS = 1_000_000;
    private static final int EXIT_STOPPED = 124;

    /** Any HTTP response (even 4xx/5xx) on these paths means the JVM is serving HTTP. */
    private static final String[] READINESS_PATHS = {
            "/actuator/health",
            "/api/items",
            "/api/books",
            "/api/todos",
            "/api/products",
            "/api/tasks",
            "/api/messages",
            "/api/cache",
            "/ping",
            "/",
    };

    /**
     * Slots for untrusted builds, served in arrival order. All builds share one BuildKit container
     * capped by {@code buildxDriverOpt}, so a slot costs memory inside that cap, not on the host.
     */
    private final Semaphore buildSlots;

    public SandboxService(@Value("${sandbox.build.max-concurrent:2}") int maxConcurrentBuilds) {
        if (maxConcurrentBuilds < 1) {
            throw new IllegalArgumentException("sandbox.build.max-concurrent must be at least 1");
        }
        this.buildSlots = new Semaphore(maxConcurrentBuilds, true);
    }

    @Autowired
    private SandboxExecutionRepository executionRepository;

    @Autowired
    private SandboxProcessRegistry processRegistry;

    @Value("${sandbox.runner.mode:dind}")
    private String runnerMode;

    /**
     * "process" mode builds and runs untrusted submissions directly on the host with no isolation.
     * It must never run by accident in a real deployment, so it requires an explicit opt-in.
     */
    @Value("${sandbox.allow-process-mode:false}")
    private boolean allowProcessMode;

    /**
     * Prefix of the networks created inside the dedicated DinD daemon (not the host Compose network).
     * Each candidate gets its own: on a shared bridge they reach each other without going through the
     * DinD firewall, unless the host loads br_netfilter.
     */
    @Value("${sandbox.dind.network:apiarena-candidates-internal}")
    private String dindNetwork;

    /**
     * Hostname that testing-service (and readiness probes) use to reach published candidate ports.
     * Defaults to the Compose service name of the DinD sidecar.
     */
    @Value("${sandbox.dind.publish-host:sandbox-dind}")
    private String dindPublishHost;

    @Value("${sandbox.dind.container-port:8080}")
    private int dindContainerPort;

    @Value("${sandbox.container.memory-limit:256m}")
    private String memoryLimit;

    @Value("${sandbox.container.cpu-limit:1.0}")
    private double cpuLimit;

    @Value("${sandbox.container.timeout-seconds:900}")
    private int timeoutSeconds;

    @Value("${sandbox.dind.pids-limit:256}")
    private int dindPidsLimit;

    @Value("${sandbox.dind.use-init:true}")
    private boolean dindUseInit;

    /** Docker --ulimit nofile=soft:hard; empty disables. */
    @Value("${sandbox.dind.nofile-ulimit:8192:8192}")
    private String dindNofileUlimit;

    @Value("${sandbox.buildx.builder-name:apiarena-candidates}")
    private String buildxBuilderName;

    @Value("${sandbox.buildx.driver-opt:memory=1536m,memory-swap=1536m,cpu-quota=200000,cpu-period=100000}")
    private String buildxDriverOpt;

    @Value("${sandbox.buildx.keep-storage:2gb}")
    private String buildxKeepStorage;

    @Value("${sandbox.build.timeout:5m}")
    private Duration buildTimeout = Duration.ofMinutes(5);

    /** Disk that may disappear while a build runs before the build is stopped. */
    @Value("${sandbox.build.max-disk:4GB}")
    private DataSize buildMaxDisk = DataSize.ofGigabytes(4);

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    @PostConstruct
    void initBuildxBuilder() {
        if (!"dind".equalsIgnoreCase(runnerMode)) {
            return;
        }
        try {
            ensureBuildxBuilder(Path.of(System.getProperty("java.io.tmpdir")));
        } catch (Exception e) {
            // Retry on first build; do not block service startup if dockerd is briefly unavailable.
            log.warn("buildx builder '{}' not ready at startup: {}", buildxBuilderName, e.getMessage());
        }
    }

    /**
     * Not transactional on purpose: a transaction here would hold a database connection for the whole
     * wait and build, and with a pool of 5 the sixth queued submission failed after 30 s.
     */
    public SandboxExecutionDTO buildAndRun(BuildRequest request) {
        buildSlots.acquireUninterruptibly();
        try {
            if ("dind".equalsIgnoreCase(runnerMode)) {
                return buildAndRunDind(request);
            }
            if (!allowProcessMode) {
                throw new IllegalStateException(
                        "sandbox.runner.mode=" + runnerMode + " runs untrusted code on the host without isolation; "
                                + "set sandbox.allow-process-mode=true to opt in (never in production).");
            }
            return buildAndRunProcess(request);
        } finally {
            buildSlots.release();
        }
    }

    private SandboxExecutionDTO buildAndRunProcess(BuildRequest request) {
        Long submissionId = request.getSubmissionId();
        String zipPathStr = request.getZipFilePath();
        if (zipPathStr == null || zipPathStr.isBlank()) {
            return fail(submissionId, "zipFilePath is required");
        }

        Path zipPath = Path.of(zipPathStr).toAbsolutePath().normalize();
        if (!Files.exists(zipPath)) {
            return fail(submissionId, "ZIP not found at: " + zipPath);
        }

        executionRepository.findBySubmissionId(submissionId).ifPresent(executionRepository::delete);

        SandboxExecution execution = new SandboxExecution();
        execution.setSubmissionId(submissionId);
        execution.setStatus(SandboxExecution.Status.BUILDING);
        execution.setMemoryLimit(memoryLimit);
        execution.setCpuLimit(cpuLimit);
        execution.setTimeoutSeconds(timeoutSeconds);
        execution.setStartedAt(LocalDateTime.now());
        execution.setExposedPort(PROCESS_CANDIDATE_PORT);

        StringBuilder buildLog = new StringBuilder();
        buildLog.append("[BUILD] Submission ").append(submissionId).append("\n");
        buildLog.append("[BUILD] ZIP: ").append(zipPath).append("\n");

        Path workDir = Path.of(System.getProperty("java.io.tmpdir"), "sandbox-work-" + submissionId);
        try {
            if (Files.exists(workDir)) {
                deleteRecursive(workDir);
            }
            Files.createDirectories(workDir);

            ZipExtractUtil.unzipFile(zipPath, workDir);
            buildLog.append("[BUILD] Extracted to ").append(workDir).append("\n");

            Optional<Path> pomOpt = findPom(workDir);
            if (pomOpt.isEmpty()) {
                buildLog.append("[BUILD] ERROR: No pom.xml found (Maven project required)\n");
                execution.setBuildLogs(buildLog.toString());
                execution.setStatus(SandboxExecution.Status.FAILED);
                execution.setErrorMessage("No pom.xml in ZIP");
                execution.setFinishedAt(LocalDateTime.now());
                return SandboxExecutionDTO.fromEntity(executionRepository.save(execution));
            }

            Path pom = pomOpt.get();
            Path projectRoot = pom.getParent();
            buildLog.append("[BUILD] Found pom.xml at ").append(pom).append("\n");

            ProcessBuilder mvn = new ProcessBuilder(
                    "mvn", "-B", "-DskipTests", "package");
            mvn.directory(projectRoot.toFile());
            mvn.environment().put("JAVA_TOOL_OPTIONS", "-Dfile.encoding=UTF-8");
            mvn.redirectErrorStream(true);

            Process mvnProcess = mvn.start();
            StringBuilder mvnBuffer = new StringBuilder();
            Thread mvnDrain = new Thread(() -> {
                try {
                    mvnBuffer.append(readProcessOutput(mvnProcess.getInputStream()));
                } catch (IOException e) {
                    mvnBuffer.append("[BUILD] Error reading Maven output: ").append(e.getMessage());
                }
            }, "maven-out-" + submissionId);
            mvnDrain.start();

            boolean finished = mvnProcess.waitFor(buildTimeout.toSeconds(), TimeUnit.SECONDS);
            mvnDrain.join(5000);
            buildLog.append(mvnBuffer);
            if (!finished) {
                mvnProcess.destroyForcibly();
                buildLog.append("[BUILD] ERROR: Maven timed out after ").append(buildTimeout.toMinutes()).append(" minutes\n");
                return failExecution(execution, buildLog.toString(), "Maven build timed out");
            }
            if (mvnProcess.exitValue() != 0) {
                buildLog.append("[BUILD] ERROR: mvn package exit code ").append(mvnProcess.exitValue()).append("\n");
                return failExecution(execution, buildLog.toString(), "Maven build failed (exit " + mvnProcess.exitValue() + ")");
            }

            Optional<Path> jarOpt = findRunnableJar(projectRoot.resolve("target"));
            if (jarOpt.isEmpty()) {
                buildLog.append("[BUILD] ERROR: No runnable JAR in target/\n");
                return failExecution(execution, buildLog.toString(), "No JAR produced in target/");
            }
            Path jar = jarOpt.get();
            buildLog.append("[BUILD] JAR: ").append(jar.getFileName()).append("\n");

            ProcessBuilder run = new ProcessBuilder(
                    "java",
                    "-jar", jar.toAbsolutePath().toString(),
                    "--server.port=" + PROCESS_CANDIDATE_PORT,
                    "--spring.main.banner-mode=off");
            run.directory(projectRoot.toFile());
            run.redirectErrorStream(true);

            Process appProcess = run.start();
            processRegistry.register(submissionId, appProcess);
            new Thread(() -> drainStream(appProcess.getInputStream(), submissionId), "sandbox-app-log-" + submissionId).start();

            boolean ready = waitForCandidateReady("127.0.0.1", PROCESS_CANDIDATE_PORT);
            if (!ready) {
                appProcess.destroyForcibly();
                processRegistry.remove(submissionId);
                buildLog.append("[BUILD] ERROR: API did not become ready on port ").append(PROCESS_CANDIDATE_PORT)
                        .append(" (tried: ").append(String.join(", ", READINESS_PATHS)).append(")\n");
                return failExecution(execution, buildLog.toString(), "Candidate API failed to start (timeout " + STARTUP_WAIT_SEC + "s)");
            }

            buildLog.append("[BUILD] Candidate API listening on port ").append(PROCESS_CANDIDATE_PORT).append("\n");

            execution.setBuildLogs(buildLog.toString());
            execution.setStatus(SandboxExecution.Status.RUNNING);
            execution.setImageName("local-jar:" + submissionId);
            execution.setContainerId("proc-" + submissionId);
            execution.setExposedPort(PROCESS_CANDIDATE_PORT);
            execution.setRuntimeLogs("[SANDBOX] Process started PID " + appProcess.pid());

            SandboxExecution saved = executionRepository.save(execution);
            log.info("Sandbox(process) build OK for submission {} on port {}", submissionId, PROCESS_CANDIDATE_PORT);
            return SandboxExecutionDTO.fromEntity(saved);

        } catch (Exception e) {
            log.error("Sandbox build failed for {}", submissionId, e);
            buildLog.append("[BUILD] EXCEPTION: ").append(e.getMessage()).append("\n");
            return failExecution(execution, buildLog.toString(), e.getMessage());
        }
    }

    private SandboxExecutionDTO buildAndRunDind(BuildRequest request) {
        Long submissionId = request.getSubmissionId();
        String zipPathStr = request.getZipFilePath();
        if (zipPathStr == null || zipPathStr.isBlank()) {
            return platformFailure(fail(submissionId, "zipFilePath is required"));
        }
        Path zipPath = Path.of(zipPathStr).toAbsolutePath().normalize();
        if (!Files.exists(zipPath)) {
            return platformFailure(fail(submissionId, "ZIP not found at: " + zipPath));
        }

        executionRepository.findBySubmissionId(submissionId).ifPresent(executionRepository::delete);

        SandboxExecution execution = new SandboxExecution();
        execution.setSubmissionId(submissionId);
        execution.setStatus(SandboxExecution.Status.BUILDING);
        execution.setMemoryLimit(memoryLimit);
        execution.setCpuLimit(cpuLimit);
        execution.setTimeoutSeconds(timeoutSeconds);
        execution.setStartedAt(LocalDateTime.now());
        execution.setExposedPort(dindContainerPort);

        String imageName = "apiarena-candidate-img-" + submissionId + "-" + System.currentTimeMillis();
        String containerName = "apiarena-candidate-" + submissionId;
        StringBuilder buildLog = new StringBuilder();
        Path workDir = Path.of(System.getProperty("java.io.tmpdir"), "sandbox-dind-" + submissionId);
        try {
            if (Files.exists(workDir)) deleteRecursive(workDir);
            Files.createDirectories(workDir);
            try {
                ZipExtractUtil.unzipFile(zipPath, workDir);
            } catch (FileSystemException e) {
                throw e; // our disk, not their ZIP
            } catch (IOException | IllegalArgumentException e) {
                return failExecution(execution, "[BUILD] " + e.getMessage(), "The ZIP could not be extracted: " + e.getMessage());
            }
            Optional<Path> pomOpt = findPom(workDir);
            if (pomOpt.isEmpty()) {
                return failExecution(execution, "[BUILD] No pom.xml in ZIP", "No pom.xml in ZIP");
            }
            Path projectRoot = pomOpt.get().getParent();
            Path dockerfile = projectRoot.resolve("Dockerfile.apiarena");
            // Always use the server-controlled Dockerfile; never accept a caller-supplied one.
            Files.writeString(dockerfile, defaultCandidateDockerfile(), StandardCharsets.UTF_8);

            removeCandidate(workDir, submissionId, null);

            ensureBuildxBuilder(projectRoot);
            // buildx docker-container driver: memory/CPU capped; --load into host daemon for docker run.
            long buildStartedMs = System.currentTimeMillis();
            CommandResult buildResult = runDockerCommand(
                    List.of("docker", "buildx", "build",
                            "--builder", buildxBuilderName,
                            "--load",
                            "-t", imageName,
                            "-f", dockerfile.toString(),
                            projectRoot.toString()),
                    projectRoot,
                    (int) buildTimeout.toSeconds(),
                    true);
            long buildElapsedMs = System.currentTimeMillis() - buildStartedMs;
            buildLog.append(buildResult.output());
            buildLog.append("[BUILD] buildx --load finished in ").append(buildElapsedMs).append(" ms (builder=")
                    .append(buildxBuilderName).append(")\n");
            pruneBuildxCache(projectRoot);
            if (buildResult.exitCode() != 0) {
                if (buildResult.exitCode() == EXIT_STOPPED) {
                    return failExecution(execution, buildLog.toString(),
                            "Build stopped: it went over the time or disk limit");
                }
                SandboxExecutionDTO failed = failExecution(execution, buildLog.toString(), "Docker build failed");
                return isNetworkFailure(buildResult.output()) || dockerIsDown(projectRoot)
                        ? platformFailure(failed) : failed;
            }

            createCandidateNetwork(workDir, submissionId);
            List<String> runCmd = new ArrayList<>();
            runCmd.add("docker");
            runCmd.add("run");
            runCmd.add("-d");
            if (dindUseInit) {
                runCmd.add("--init");
            }
            runCmd.add("--name");
            runCmd.add(containerName);
            runCmd.add("--network");
            runCmd.add(candidateNetwork(submissionId));
            // Publish container port on the DinD sidecar so testing reaches http://sandbox-dind:<hostPort>.
            runCmd.add("-p");
            runCmd.add(dindContainerPort + "");
            runCmd.add("--cpus");
            runCmd.add(String.valueOf(cpuLimit));
            runCmd.add("--memory");
            runCmd.add(memoryLimit);
            runCmd.add("--pids-limit");
            runCmd.add(String.valueOf(Math.max(64, dindPidsLimit)));
            if (dindNofileUlimit != null && !dindNofileUlimit.isBlank()) {
                runCmd.add("--ulimit");
                runCmd.add("nofile=" + dindNofileUlimit.trim());
            }
            runCmd.add("--user=65534:65534");
            // Without a cap, a candidate printing in a loop fills the host disk.
            runCmd.add("--log-opt=max-size=10m");
            runCmd.add("--log-opt=max-file=1");
            runCmd.add("--cap-drop=ALL");
            runCmd.add("--security-opt=no-new-privileges:true");
            runCmd.add("--read-only");
            runCmd.add("--tmpfs");
            runCmd.add("/tmp:rw,nosuid,nodev,size=64m");
            runCmd.add("-e");
            runCmd.add("SERVER_PORT=" + dindContainerPort);
            runCmd.add(imageName);

            CommandResult runResult = runDockerCommand(runCmd, workDir, 20, true);
            buildLog.append(runResult.output());
            if (runResult.exitCode() != 0) {
                removeCandidate(workDir, submissionId, imageName);
                return platformFailure(failExecution(execution, buildLog.toString(), "Docker run failed"));
            }

            int publishedPort = resolvePublishedPort(workDir, containerName, dindContainerPort);
            if (publishedPort <= 0) {
                removeCandidate(workDir, submissionId, imageName);
                return platformFailure(failExecution(execution, buildLog.toString(),
                        "Could not resolve published port for candidate on " + dindPublishHost));
            }

            boolean ready = waitForCandidateReady(dindPublishHost, publishedPort);
            if (!ready) {
                try {
                    CommandResult logs = runDockerCommand(List.of("docker", "logs", "--tail", "200", containerName),
                            workDir, 10, true);
                    if (logs.output() != null && !logs.output().isBlank()) {
                        buildLog.append("\n[BUILD] Candidate logs (tail)\n").append(logs.output()).append("\n");
                    }
                    buildLog.append("[BUILD] Readiness paths tried: ")
                            .append(String.join(", ", READINESS_PATHS))
                            .append("\n");
                } catch (Exception ignored) {
                    // best-effort only
                }
                removeCandidate(workDir, submissionId, imageName);
                buildLog.append("[BUILD] Candidate not ready in time\n");
                SandboxExecutionDTO failed = failExecution(execution, buildLog.toString(), "Candidate API failed to start");
                return dockerIsDown(workDir) ? platformFailure(failed) : failed;
            }

            buildLog.append("[BUILD] Candidate ready at http://").append(dindPublishHost).append(":")
                    .append(publishedPort).append(" (container ").append(containerName).append(")\n");
            execution.setBuildLogs(buildLog.toString());
            execution.setStatus(SandboxExecution.Status.RUNNING);
            execution.setImageName(imageName);
            execution.setContainerId(containerName);
            execution.setExposedPort(publishedPort);
            execution.setRuntimeLogs("[SANDBOX] DinD candidate published on " + dindPublishHost + ":" + publishedPort);
            SandboxExecutionDTO dto = SandboxExecutionDTO.fromEntity(executionRepository.save(execution));
            // fromEntity maps candidateHost from containerId; override for testing reachability.
            dto.setCandidateHost(dindPublishHost);
            return dto;
        } catch (Exception e) {
            log.error("Sandbox(DinD) build failed for {}", submissionId, e);
            buildLog.append("\n[BUILD] EXCEPTION: ").append(e.getMessage());
            try {
                removeCandidate(workDir, submissionId, imageName);
            } catch (Exception cleanup) {
                log.warn("Could not remove candidate {}: {}", submissionId, cleanup.getMessage());
            }
            return platformFailure(failExecution(execution, buildLog.toString(), e.getMessage()));
        } finally {
            try {
                deleteRecursive(workDir); // up to 512 MB of extracted files
            } catch (IOException e) {
                log.warn("Could not delete {}: {}", workDir, e.getMessage());
            }
        }
    }

    private void drainStream(InputStream in, Long submissionId) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                log.debug("[candidate:{}] {}", submissionId, line);
            }
        } catch (IOException ignored) {
            // process ended
        }
    }

    /**
     * Polls common list/ping paths until one returns HTTP 200 (covers items, books, todos, etc.).
     */
    private boolean waitForCandidateReady(String host, int port) {
        String base = "http://" + host + ":" + port;
        for (int i = 0; i < STARTUP_WAIT_SEC; i++) {
            for (String path : READINESS_PATHS) {
                try {
                    HttpRequest req = HttpRequest.newBuilder()
                            .uri(URI.create(base + path))
                            .timeout(Duration.ofSeconds(4))
                            .GET()
                            .build();
                    // Only the status matters: the body is untrusted and could be endless.
                    HttpResponse<InputStream> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofInputStream());
                    resp.body().close();
                    int code = resp.statusCode();
                    if (code > 0) {
                        log.info("Candidate ready on {} — HTTP {}", path, code);
                        return true;
                    }
                } catch (Exception e) {
                    // connection refused / not ready — try next path
                }
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    /**
     * The {@code deps} stage holds the usual Spring dependencies already downloaded. It never sees
     * candidate files, and each build works on its own copy of the layer, so an untrusted pom cannot
     * poison the repository of the next one (a shared cache mount on ~/.m2 would allow that).
     *
     * MAVEN_OPTS matters as much as the layer: Maven sees every host thread but the builder only gets
     * 2 CPUs, and it spent the build throttled (two at once: 39 s without these flags, 8 s with them).
     *
     * ponytail: two fixed Spring Boot versions (the ones in examples/). Any other version still
     * builds, it just downloads what is missing; add it to the list when students move on.
     */
    static String defaultCandidateDockerfile() {
        return """
                FROM maven:3.9-eclipse-temurin-21-alpine AS deps
                WORKDIR /seed
                RUN mkdir -p src/main/java && echo 'public class Seed { public static void main(String[] a) {} }' > src/main/java/Seed.java \\
                 && for v in 3.2.5 3.5.10; do \\
                      { echo '<project><modelVersion>4.0.0</modelVersion><parent><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-parent</artifactId>'; \\
                        echo "<version>$v</version><relativePath/></parent><groupId>seed</groupId><artifactId>seed</artifactId><version>1</version>"; \\
                        echo '<properties><java.version>21</java.version></properties><dependencies>'; \\
                        for s in web validation data-jpa security websocket actuator test; do \\
                          echo "<dependency><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-$s</artifactId></dependency>"; done; \\
                        echo '<dependency><groupId>com.h2database</groupId><artifactId>h2</artifactId></dependency>'; \\
                        echo '<dependency><groupId>org.projectlombok</groupId><artifactId>lombok</artifactId></dependency>'; \\
                        echo '</dependencies><build><plugins><plugin><groupId>org.springframework.boot</groupId><artifactId>spring-boot-maven-plugin</artifactId></plugin></plugins></build></project>'; \\
                      } > pom.xml && mvn -B -q -DskipTests clean package || exit 1; done
                FROM deps AS build
                ENV MAVEN_OPTS="-XX:ActiveProcessorCount=2 -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xmx512m"
                WORKDIR /src
                COPY pom.xml .
                COPY src ./src
                RUN mvn -B -DskipTests package
                FROM eclipse-temurin:21-jre-alpine
                WORKDIR /app
                COPY --from=build /src/target/*.jar app.jar
                EXPOSE 8080
                ENTRYPOINT ["sh","-c","java -jar /app/app.jar --server.port=${SERVER_PORT:-8080} --spring.main.banner-mode=off"]
                """;
    }

    /**
     * Idempotent: create limited buildx builder if missing.
     * BuildKit in docker-container driver ignores host {@code docker build --memory}; limits come from driver-opt.
     */
    private synchronized void ensureBuildxBuilder(Path workDir) throws IOException, InterruptedException {
        CommandResult inspect = runDockerCommand(
                List.of("docker", "buildx", "inspect", buildxBuilderName),
                workDir, 30, false);
        if (inspect.exitCode() == 0) {
            return;
        }
        log.info("Creating buildx builder '{}' with driver-opt={}", buildxBuilderName, buildxDriverOpt);
        CommandResult create = runDockerCommand(
                List.of("docker", "buildx", "create",
                        "--name", buildxBuilderName,
                        "--driver", "docker-container",
                        "--driver-opt", buildxDriverOpt),
                workDir, 60, true);
        if (create.exitCode() != 0) {
            // Race with another startup/create: treat existing builder as success.
            CommandResult again = runDockerCommand(
                    List.of("docker", "buildx", "inspect", buildxBuilderName),
                    workDir, 30, false);
            if (again.exitCode() == 0) {
                return;
            }
            throw new IllegalStateException(
                    "Failed to create buildx builder '" + buildxBuilderName + "': " + create.output());
        }
    }

    /** docker-container BuildKit cache is not covered by daemon builder.gc — prune after each build. */
    private void pruneBuildxCache(Path workDir) {
        try {
            CommandResult prune = runDockerCommand(
                    List.of("docker", "buildx", "prune",
                            "--builder", buildxBuilderName,
                            "--keep-storage", buildxKeepStorage,
                            "-f"),
                    workDir, 120, false);
            if (prune.exitCode() != 0) {
                log.warn("buildx prune on '{}' exited {}: {}", buildxBuilderName, prune.exitCode(), prune.output());
            }
        } catch (Exception e) {
            log.warn("buildx prune on '{}' failed: {}", buildxBuilderName, e.getMessage());
        }
    }

    /**
     * Runs a command and stops it, with its children, when it goes over the time or disk limit. The
     * output is read on another thread: reading it here would wait for the process with no limit.
     *
     * ponytail: free space is measured on the whole disk (this container and the DinD volume share
     * it), so a greedy build also stops the one running next to it. A quota per build needs a
     * separate filesystem for DinD.
     */
    CommandResult runDockerCommand(List<String> command, Path workDir, int timeoutSeconds, boolean captureOutput)
            throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(workDir.toFile());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        StringBuffer out = new StringBuffer();
        Thread reader = Thread.ofVirtual().start(() -> drain(p.getInputStream(), out));

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        File disk = workDir.toFile();
        long minFree = disk.getUsableSpace() - buildMaxDisk.toBytes();
        String stopped = null;
        while (stopped == null && !p.waitFor(1, TimeUnit.SECONDS)) {
            if (System.nanoTime() > deadline) {
                stopped = "time limit (" + timeoutSeconds + " s)";
            } else if (disk.getUsableSpace() < minFree) {
                stopped = "disk limit (" + buildMaxDisk.toMegabytes() + " MB)";
            }
        }
        if (stopped != null) {
            // The docker CLI runs buildx as a child: killing only the parent leaves the build going.
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
            log.warn("Stopped by {}: {}", stopped, String.join(" ", command));
        }
        reader.join(5000);
        String output = captureOutput ? out.toString() : "";
        return stopped == null
                ? new CommandResult(p.exitValue(), output)
                : new CommandResult(EXIT_STOPPED, output + "\n[CMD] Stopped: " + stopped + "\n");
    }

    private static void drain(InputStream in, StringBuffer out) {
        try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) != -1) {
                out.append(buf, 0, n);
                if (out.length() > 2 * MAX_OUTPUT_CHARS) {
                    out.delete(0, out.length() - MAX_OUTPUT_CHARS);
                }
            }
        } catch (IOException ignored) {
            // the process was killed
        }
    }

    private String candidateNetwork(Long submissionId) {
        return dindNetwork + "-" + submissionId;
    }

    private void createCandidateNetwork(Path workDir, Long submissionId) throws IOException, InterruptedException {
        CommandResult create = runDockerCommand(
                List.of("docker", "network", "create", candidateNetwork(submissionId)), workDir, 30, true);
        if (create.exitCode() != 0) {
            throw new IllegalStateException("Failed to create candidate network: " + create.output());
        }
    }

    /** Removes the container, its network and, when given, its image. Missing ones are ignored. */
    private void removeCandidate(Path workDir, Long submissionId, String imageName)
            throws IOException, InterruptedException {
        runDockerCommand(List.of("docker", "rm", "-f", "apiarena-candidate-" + submissionId), workDir, 20, false);
        runDockerCommand(List.of("docker", "network", "rm", candidateNetwork(submissionId)), workDir, 20, false);
        if (imageName != null) {
            runDockerCommand(List.of("docker", "rmi", "-f", imageName), workDir, 20, false);
        }
    }

    /**
     * Parse {@code docker port <ctr> <ctrPort>} → host port published on the DinD sidecar.
     * Example line: {@code 0.0.0.0:32768}.
     */
    private int resolvePublishedPort(Path workDir, String containerName, int containerPort)
            throws IOException, InterruptedException {
        CommandResult result = runDockerCommand(
                List.of("docker", "port", containerName, String.valueOf(containerPort)),
                workDir,
                10,
                true);
        if (result.exitCode() != 0 || result.output() == null || result.output().isBlank()) {
            log.warn("docker port failed for {}:{}: {}", containerName, containerPort, result.output());
            return -1;
        }
        for (String line : result.output().split("\\R")) {
            String trimmed = line.trim();
            int colon = trimmed.lastIndexOf(':');
            if (colon < 0 || colon == trimmed.length() - 1) {
                continue;
            }
            try {
                return Integer.parseInt(trimmed.substring(colon + 1).trim());
            } catch (NumberFormatException ignored) {
                // try next line
            }
        }
        log.warn("Could not parse docker port output for {}: {}", containerName, result.output());
        return -1;
    }

    record CommandResult(int exitCode, String output) {
    }

    private SandboxExecutionDTO fail(Long submissionId, String message) {
        SandboxExecution ex = new SandboxExecution();
        ex.setSubmissionId(submissionId);
        ex.setStatus(SandboxExecution.Status.FAILED);
        ex.setErrorMessage(message);
        ex.setBuildLogs(message);
        ex.setFinishedAt(LocalDateTime.now());
        return SandboxExecutionDTO.fromEntity(executionRepository.save(ex));
    }

    private SandboxExecutionDTO failExecution(SandboxExecution execution, String logs, String err) {
        execution.setBuildLogs(logs);
        execution.setStatus(SandboxExecution.Status.FAILED);
        execution.setErrorMessage(err);
        execution.setFinishedAt(LocalDateTime.now());
        return SandboxExecutionDTO.fromEntity(executionRepository.save(execution));
    }

    private static SandboxExecutionDTO platformFailure(SandboxExecutionDTO dto) {
        dto.setPlatformFailure(true);
        return dto;
    }

    /** Maven Central or the image registry did not answer. A dependency that does not exist says "Could not find artifact". */
    static boolean isNetworkFailure(String buildOutput) {
        return buildOutput.contains("Could not transfer artifact")
                || buildOutput.contains("failed to resolve source metadata");
    }

    private boolean dockerIsDown(Path workDir) throws IOException, InterruptedException {
        return runDockerCommand(List.of("docker", "info"), workDir, 15, false).exitCode() != 0;
    }

    private Optional<Path> findPom(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root, 6)) {
            return walk.filter(p -> "pom.xml".equals(p.getFileName().toString())).findFirst();
        }
    }

    private Optional<Path> findRunnableJar(Path targetDir) throws IOException {
        if (!Files.isDirectory(targetDir)) {
            return Optional.empty();
        }
        try (Stream<Path> walk = Files.walk(targetDir, 1)) {
            return walk
                    .filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".jar"))
                    .filter(p -> {
                        String n = p.getFileName().toString();
                        return !n.contains("sources") && !n.contains("javadoc") && !n.endsWith("-original.jar");
                    })
                    .findFirst();
        }
    }

    private String readProcessOutput(InputStream in) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        }
    }

    private void deleteRecursive(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(path)) {
            walk.sorted((a, b) -> b.getNameCount() - a.getNameCount())
                    .forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException e) {
                            log.warn("Could not delete {}", p, e);
                        }
                    });
        }
    }

    public SandboxExecutionDTO getBySubmissionId(Long submissionId) {
        SandboxExecution execution = executionRepository.findBySubmissionId(submissionId)
                .orElseThrow(() -> new IllegalArgumentException("Sandbox execution not found for submission: " + submissionId));
        SandboxExecutionDTO dto = SandboxExecutionDTO.fromEntity(execution);
        if ("dind".equalsIgnoreCase(runnerMode)
                && execution.getStatus() == SandboxExecution.Status.RUNNING) {
            dto.setCandidateHost(dindPublishHost);
        }
        return dto;
    }

    /** Not transactional: docker rm/rmi can take seconds and must not hold a connection meanwhile. */
    public SandboxExecutionDTO stop(Long submissionId) {
        Optional<SandboxExecution> opt = executionRepository.findBySubmissionId(submissionId);
        if (opt.isEmpty()) {
            SandboxExecutionDTO empty = SandboxExecutionDTO.builder()
                    .submissionId(submissionId)
                    .status(SandboxExecution.Status.STOPPED.name())
                    .build();
            return empty;
        }
        SandboxExecution execution = opt.get();

        if ("dind".equalsIgnoreCase(runnerMode)) {
            String image = execution.getImageName();
            try {
                removeCandidate(Path.of(System.getProperty("java.io.tmpdir")), submissionId,
                        image != null && image.startsWith("apiarena-candidate-img-") ? image : null);
            } catch (Exception e) {
                log.warn("Could not remove candidate {}: {}", submissionId, e.getMessage());
            }
        } else {
            Process p = processRegistry.get(submissionId);
            if (p != null && p.isAlive()) {
                p.destroyForcibly();
                try {
                    p.waitFor(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                processRegistry.remove(submissionId);
            }
        }

        execution.setStatus(SandboxExecution.Status.STOPPED);
        execution.setFinishedAt(LocalDateTime.now());
        if (execution.getStartedAt() != null) {
            execution.setExecutionTimeMs(
                    java.time.Duration.between(execution.getStartedAt(), execution.getFinishedAt()).toMillis());
        }
        String logs = execution.getRuntimeLogs() != null ? execution.getRuntimeLogs() : "";
        execution.setRuntimeLogs(logs + "\n[SANDBOX] Stopped");

        SandboxExecution saved = executionRepository.save(execution);
        return SandboxExecutionDTO.fromEntity(saved);
    }

    public SandboxExecutionDTO getMetrics(String containerId) {
        SandboxExecution execution = executionRepository.findByContainerId(containerId)
                .orElseThrow(() -> new IllegalArgumentException("Container not found: " + containerId));
        return SandboxExecutionDTO.fromEntity(execution);
    }
}
