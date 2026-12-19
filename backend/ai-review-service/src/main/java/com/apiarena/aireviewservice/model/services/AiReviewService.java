package com.apiarena.aireviewservice.model.services;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.apiarena.aireviewservice.model.dto.AiReviewRequest;
import com.apiarena.aireviewservice.model.dto.AiReviewResponse;

@Service
public class AiReviewService {

    private static final Logger log = LoggerFactory.getLogger(AiReviewService.class);

    @Value("${ai-review.provider:heuristic}")
    private String provider;

    @Value("${ai-review.model:gemini-2.0-flash}")
    private String model;

    @Value("${ai-review.google-api-key:}")
    private String googleApiKey;

    @Value("${ai-review.google-base-url:https://generativelanguage.googleapis.com/v1beta/models}")
    private String googleBaseUrl;

    @Value("${ai-review.timeout-ms:12000}")
    private int timeoutMs;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public AiReviewResponse review(AiReviewRequest request) {
        if ("gemini".equalsIgnoreCase(provider) && googleApiKey != null && !googleApiKey.isBlank()) {
            try {
                return reviewWithGemini(request);
            } catch (Exception e) {
                log.warn("Gemini review failed, fallback to heuristic: {}", e.getMessage());
                AiReviewResponse fallback = reviewHeuristic(request);
                fallback.setDiagnostics(mergeDiagnostics(fallback.getDiagnostics(), Map.of(
                        "fallbackActivated", true,
                        "fallbackReason", e.getMessage() != null ? e.getMessage() : "unknown")));
                return fallback;
            }
        }
        return reviewHeuristic(request);
    }

    /** Technical rubric caps, mirrored from submission-service (correctness/performance/design). */
    private static final int MAX_CORRECTNESS = 375;
    private static final int MAX_PERFORMANCE = 375;
    private static final int MAX_DESIGN = 250;
    /** Below this fraction of a pillar's cap, the tip for that pillar is shown. */
    private static final double TIP_THRESHOLD = 0.7;
    private static final int MAX_LISTED_TESTS = 5;
    /** submission-service writes one line per test: "[TEST] name => STATUS actualResult". */
    private static final Pattern TEST_LINE = Pattern.compile("^\\[TEST\\] (.+?) => (\\S+)", Pattern.MULTILINE);

    /**
     * Advisory tips built only from the real test outcome and pillar scores: it never reads
     * free text from the logs (a correct {"error": ...} body must not count against anyone)
     * and it never scores (all numeric fields stay 0; the submission total ignores them).
     */
    AiReviewResponse reviewHeuristic(AiReviewRequest request) {
        List<String> strengths = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();

        List<String> notPassed = new ArrayList<>();
        int testCount = 0;
        Matcher m = TEST_LINE.matcher(request.getTestLogs() != null ? request.getTestLogs() : "");
        while (m.find()) {
            testCount++;
            if (!"PASSED".equalsIgnoreCase(m.group(2))) {
                notPassed.add(m.group(1).trim());
            }
        }

        String summary;
        if (testCount == 0) {
            summary = "No test results were available to build tips from.";
        } else if (notPassed.isEmpty()) {
            summary = "All " + testCount + " tests passed.";
            strengths.add("Every test in the suite passed.");
        } else {
            summary = notPassed.size() + " of " + testCount + " tests did not pass.";
            List<String> shown = notPassed.subList(0, Math.min(MAX_LISTED_TESTS, notPassed.size()));
            String more = notPassed.size() > shown.size() ? " (and " + (notPassed.size() - shown.size()) + " more)" : "";
            suggestions.add("Start with the tests that did not pass: " + String.join(", ", shown) + more + ".");
        }

        addPillarTip(request.getCorrectnessScore(), MAX_CORRECTNESS, testCount, strengths, suggestions,
                "Functional behaviour matches the challenge contract.",
                "Compare your responses with the challenge contract: required fields, values and status codes.");
        addPillarTip(request.getPerformanceScore(), MAX_PERFORMANCE, testCount, strengths, suggestions,
                "Endpoints respond fast under the performance tests.",
                "Some endpoints respond slowly: look for repeated queries or heavy work done on every request.");
        addPillarTip(request.getDesignScore(), MAX_DESIGN, testCount, strengths, suggestions,
                "Responses follow the REST conventions the challenge asks for.",
                "Check REST conventions: status codes per method (201 on create, 404 when missing) and the response shape the contract asks for.");

        Map<String, Object> diagnostics = new LinkedHashMap<>();
        diagnostics.put("testCount", testCount);
        diagnostics.put("testsNotPassed", notPassed.size());
        diagnostics.put("providerConfigured", provider);

        return AiReviewResponse.builder()
                .provider("heuristic")
                .summary(summary)
                .strengths(strengths)
                .suggestions(suggestions)
                .diagnostics(diagnostics)
                .build();
    }

    private static void addPillarTip(Integer score, int max, int testCount, List<String> strengths,
            List<String> suggestions, String strength, String suggestion) {
        if (score == null || testCount == 0) {
            return;
        }
        if (score >= max * TIP_THRESHOLD) {
            strengths.add(strength);
        } else {
            suggestions.add(suggestion);
        }
    }

    private AiReviewResponse reviewWithGemini(AiReviewRequest request) throws Exception {
        String prompt = buildPrompt(request);
        Map<String, Object> payload = Map.of(
                "contents", List.of(Map.of("parts", List.of(Map.of("text", prompt)))),
                "generationConfig", Map.of(
                        "temperature", 0.2,
                        "responseMimeType", "application/json"));
        String url = String.format("%s/%s:generateContent?key=%s", googleBaseUrl, model, googleApiKey);

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .build();
        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                .build();
        HttpResponse<String> response = client.send(httpRequest, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Gemini returned HTTP " + response.statusCode());
        }

        Map<String, Object> raw = objectMapper.readValue(response.body(), new TypeReference<>() {});
        String text = extractGeminiText(raw);
        if (text == null || text.isBlank()) {
            throw new IllegalStateException("Gemini response did not include a parseable JSON block");
        }

        Map<String, Object> parsed = objectMapper.readValue(text, new TypeReference<>() {});
        int overall = clamp(safeInt(parsed.get("overallScore")), 0, 1000);
        int performance = clamp(safeInt(parsed.get("performanceScore")), 0, 100);
        int aesthetics = clamp(safeInt(parsed.get("aestheticsScore")), 0, 100);
        int cleanliness = clamp(safeInt(parsed.get("cleanlinessScore")), 0, 100);
        int structure = clamp(safeInt(parsed.get("structureScore")), 0, 100);
        int aiScore = clamp(safeInt(parsed.get("aiScore")), 0, 200);
        if (aiScore == 0 && overall > 0) {
            aiScore = clamp((int) Math.round((overall / 1000.0) * 200.0), 0, 200);
        }

        String summary = Objects.toString(parsed.get("summary"), "AI review completed.");
        List<String> strengths = toStringList(parsed.get("strengths"));
        List<String> suggestions = toStringList(parsed.get("suggestions"));
        Map<String, Object> diagnostics = new LinkedHashMap<>();
        diagnostics.put("providerModel", model);
        diagnostics.put("rawProvider", "gemini");

        return AiReviewResponse.builder()
                .aiScore(aiScore)
                .score(aiScore)
                .overallScore(overall)
                .performanceScore(performance)
                .aestheticsScore(aesthetics)
                .cleanlinessScore(cleanliness)
                .structureScore(structure)
                .provider("gemini")
                .summary(summary)
                .strengths(strengths)
                .suggestions(suggestions)
                .diagnostics(diagnostics)
                .build();
    }

    private String buildPrompt(AiReviewRequest request) {
        List<String> endpoints = request.getEndpoints() != null ? request.getEndpoints() : List.of();
        String buildLogs = trimForPrompt(request.getBuildLogs(), 1800);
        String testLogs = trimForPrompt(request.getTestLogs(), 2600);

        return """
                You are reviewing a backend coding challenge submission.
                Return ONLY valid JSON without markdown fences.

                Scoring rules:
                - overallScore: integer 0..1000
                - aiScore: integer 0..200 (this is the AI contribution to final grading)
                - performanceScore, aestheticsScore, cleanlinessScore, structureScore: integer 0..100

                Output schema:
                {
                  "overallScore": 0,
                  "aiScore": 0,
                  "performanceScore": 0,
                  "aestheticsScore": 0,
                  "cleanlinessScore": 0,
                  "structureScore": 0,
                  "summary": "short sentence",
                  "strengths": ["..."],
                  "suggestions": ["..."]
                }

                Input context:
                technicalScore=%d
                correctnessScore=%d
                performanceScore=%d
                designScore=%d
                endpoints=%s
                buildLogs=
                %s

                testLogs=
                %s
                """.formatted(
                safeInt(request.getTechnicalScore()),
                safeInt(request.getCorrectnessScore()),
                safeInt(request.getPerformanceScore()),
                safeInt(request.getDesignScore()),
                endpoints,
                buildLogs,
                testLogs);
    }

    @SuppressWarnings("unchecked")
    private String extractGeminiText(Map<String, Object> raw) {
        Object cands = raw.get("candidates");
        if (!(cands instanceof List<?> list) || list.isEmpty()) {
            return null;
        }
        Object first = list.get(0);
        if (!(first instanceof Map<?, ?> firstMap)) {
            return null;
        }
        Object content = firstMap.get("content");
        if (!(content instanceof Map<?, ?> contentMap)) {
            return null;
        }
        Object parts = contentMap.get("parts");
        if (!(parts instanceof List<?> partList) || partList.isEmpty()) {
            return null;
        }
        Object firstPart = partList.get(0);
        if (!(firstPart instanceof Map<?, ?> partMap)) {
            return null;
        }
        Object text = partMap.get("text");
        if (text == null) {
            return null;
        }
        return text.toString().trim();
    }

    @SuppressWarnings("unchecked")
    private List<String> toStringList(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (Object item : list) {
            if (item != null) {
                String text = item.toString().trim();
                if (!text.isBlank()) {
                    values.add(text);
                }
            }
        }
        return values;
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    private static int safeInt(Object raw) {
        if (raw instanceof Number n) {
            return n.intValue();
        }
        return 0;
    }

    private String trimForPrompt(String input, int maxLen) {
        if (input == null || input.isBlank()) {
            return "(empty)";
        }
        if (input.length() <= maxLen) {
            return input;
        }
        return input.substring(0, maxLen) + "\n...[truncated]";
    }

    private Map<String, Object> mergeDiagnostics(Map<String, Object> base, Map<String, Object> extra) {
        Map<String, Object> merged = new LinkedHashMap<>();
        if (base != null) {
            merged.putAll(base);
        }
        merged.putAll(extra);
        return Collections.unmodifiableMap(merged);
    }
}
