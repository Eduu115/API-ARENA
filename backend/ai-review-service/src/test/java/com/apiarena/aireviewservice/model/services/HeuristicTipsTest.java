package com.apiarena.aireviewservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.apiarena.aireviewservice.model.dto.AiReviewRequest;

class HeuristicTipsTest {

    private final AiReviewService service = new AiReviewService();

    private static AiReviewRequest request(String testLogs, int corr, int perf, int design) {
        AiReviewRequest r = new AiReviewRequest();
        r.setSubmissionId(1L);
        r.setChallengeId(1L);
        r.setTestLogs(testLogs);
        r.setCorrectnessScore(corr);
        r.setPerformanceScore(perf);
        r.setDesignScore(design);
        return r;
    }

    @Test
    void correctErrorBodyIsNotPenalised() {
        String logs = "[TEST] GET /items/99 returns 404 error => PASSED {\"error\":\"Not found\"}\n"
                + "[TEST] POST /items => PASSED 201\n";
        var res = service.reviewHeuristic(request(logs, 375, 375, 250));

        assertEquals("All 2 tests passed.", res.getSummary());
        assertTrue(res.getSuggestions().isEmpty());
        assertEquals(0, res.getAiScore());
    }

    @Test
    void listsTheTestsThatDidNotPassAndWeakPillars() {
        String logs = "[TEST] GET /items => PASSED []\n"
                + "[TEST] POST /items => FAILED 500\n"
                + "[TEST] GET /slow => ERROR timeout\n";
        var res = service.reviewHeuristic(request(logs, 375, 100, 250));

        assertEquals("2 of 3 tests did not pass.", res.getSummary());
        assertTrue(res.getSuggestions().get(0).contains("POST /items, GET /slow"));
        assertTrue(res.getSuggestions().stream().anyMatch(s -> s.contains("respond slowly")));
        assertEquals(2, res.getSuggestions().size());
    }
}
