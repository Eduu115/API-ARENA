package com.apiarena.testingservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import com.apiarena.testingservice.config.RestTemplateConfig;
import com.apiarena.testingservice.model.dto.RunTestsRequest;
import com.apiarena.testingservice.model.dto.TestResultDTO;
import com.apiarena.testingservice.repository.TestResultRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** Correct answers to the challenges that chain requests must pass every check. */
class ChallengeGradingTest {

    private final Set<String> served = ConcurrentHashMap.newKeySet();
    private HttpServer candidate;
    private TestingService service;

    @BeforeEach
    void start() throws IOException {
        candidate = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        candidate.start();
        service = new TestingService();
        ReflectionTestUtils.setField(service, "testResultRepository", mock(TestResultRepository.class));
        ReflectionTestUtils.setField(service, "restTemplate", new RestTemplateConfig().restTemplate());
    }

    @AfterEach
    void stop() {
        candidate.stop(0);
    }

    @Test
    void urlShortenerUsesTheReturnedCodeAndDoesNotFollowTheRedirect() {
        on("/api/shorten", ex -> body(ex).contains("\"url\"") ? reply(ex, 201, "{\"code\":\"Ab1\"}") : reply(ex, 400, "{}"));
        on("/Ab1", ex -> {
            ex.getResponseHeaders().add("Location", "/target");
            return reply(ex, 302, "");
        });
        on("/api/stats/Ab1", ex -> reply(ex, 200, "{\"hits\":1}"));
        on("/target", ex -> reply(ex, 200, "{}"));

        assertAllPassed(run(List.of(
                Map.of("method", "POST", "path", "/api/shorten", "jsonBody", "{\"url\":\"https://example.com\"}"),
                Map.of("method", "GET", "path", "/{code}", "expectStatus", 301),
                Map.of("method", "GET", "path", "/api/stats/{code}"))));
        assertFalse(served.contains("/target"), "the redirect of a submission was followed");
    }

    @Test
    void authFlowReusesTheReturnedTokens() {
        on("/login", ex -> reply(ex, 200, "{\"token\":\"t1\",\"refreshToken\":\"r1\"}"));
        on("/refresh", ex -> body(ex).contains("\"r1\"") ? reply(ex, 200, "{\"token\":\"t2\"}") : reply(ex, 401, "{}"));
        on("/me", ex -> "Bearer t2".equals(ex.getRequestHeaders().getFirst("Authorization"))
                ? reply(ex, 200, "{\"username\":\"u\"}") : reply(ex, 401, "{}"));

        assertAllPassed(run(List.of(
                Map.of("method", "POST", "path", "/login", "expectStatus", 200),
                Map.of("method", "POST", "path", "/refresh", "expectStatus", 200,
                        "jsonBody", "{\"refreshToken\":\"{refreshToken}\"}"),
                Map.of("method", "GET", "path", "/me"))));
    }

    @Test
    void patchIsSentAndRunsBeforeTheDeleteOfTheSameElement() {
        on("/api/todos", ex -> reply(ex, 200, "[]"));
        on("/api/todos/1", ex -> reply(ex, 204, ""));
        on("/api/todos/1/complete", ex -> reply(ex,
                "PATCH".equals(ex.getRequestMethod()) && !served.contains("/api/todos/1") ? 200 : 404, "{}"));

        assertAllPassed(run(List.of(
                Map.of("method", "GET", "path", "/api/todos"),
                Map.of("method", "DELETE", "path", "/api/todos/{id}"),
                Map.of("method", "PATCH", "path", "/api/todos/{id}/complete"))));
    }

    @Test
    void anEndlessResponseIsCutInsteadOfFillingTheMemory() {
        AtomicLong sent = new AtomicLong();
        candidate.createContext("/endless", ex -> {
            ex.sendResponseHeaders(500, 0); // error bodies are read too, by the error handler
            byte[] chunk = new byte[64 * 1024];
            try (var out = ex.getResponseBody()) {
                while (sent.addAndGet(chunk.length) < 200_000_000L) {
                    out.write(chunk);
                }
            }
        });
        RestTemplate client = new RestTemplateConfig().restTemplate();

        assertThrows(ResourceAccessException.class, () -> client.getForEntity(
                "http://127.0.0.1:" + candidate.getAddress().getPort() + "/endless", String.class));
        assertTrue(sent.get() < 50_000_000L, "read " + sent.get() + " bytes");
    }

    @Test
    void collectionsStillHaveToAnswerWithAList() {
        on("/api/books", ex -> reply(ex, 200, "{\"books\":[]}"));
        on("/api/books/1", ex -> reply(ex, 200, "{\"id\":1}"));

        TestResultDTO list = run(List.of(
                Map.of("method", "GET", "path", "/api/books"),
                Map.of("method", "GET", "path", "/api/books/{id}"))).get(0);

        assertEquals("Functional: GET /api/books", list.getTestName());
        assertEquals(true, list.getScoreAwarded() <= Math.round(300 * 0.45), "an object got full marks as a list");
    }

    @Test
    void answeringInUnderOneMillisecondIsTheFastestThroughputNotZero() {
        assertEquals(10_000, TestingService.estimatedRps(0));
        assertEquals(10_000, TestingService.estimatedRps(0.025)); // 1 ms in one of the 40 samples
        assertEquals(357, TestingService.estimatedRps(2.8));
    }

    private List<TestResultDTO> run(List<Map<String, Object>> endpoints) {
        RunTestsRequest request = new RunTestsRequest();
        request.setSubmissionId(1L);
        request.setChallengeId(1L);
        request.setContainerUrl("http://127.0.0.1:" + candidate.getAddress().getPort());
        request.setTestSuite(Map.of("requiredEndpoints", Map.of("items", endpoints)));
        return service.runAllTests(request).getResults();
    }

    /** Speed is left out: it depends on the machine running this test, not on the grading rules. */
    private static void assertAllPassed(List<TestResultDTO> results) {
        results.stream()
                .filter(r -> !r.getTestName().startsWith("Performance:") || r.getTestName().contains("Success rate"))
                .forEach(r -> assertEquals("PASSED", r.getStatus(), r.getTestName() + ": " + r.getActualResult()));
    }

    private interface Handler {
        int handle(HttpExchange exchange) throws IOException;
    }

    private void on(String path, Handler handler) {
        candidate.createContext(path, ex -> {
            served.add(ex.getRequestURI().getPath());
            handler.handle(ex);
        });
    }

    private static String body(HttpExchange ex) throws IOException {
        return new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static int reply(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
        return status;
    }
}
