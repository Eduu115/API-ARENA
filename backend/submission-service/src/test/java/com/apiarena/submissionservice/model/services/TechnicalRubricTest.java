package com.apiarena.submissionservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TechnicalRubricTest {

    @Test
    void flawlessSuiteScoresTheFullThousand() {
        var b = SubmissionService.buildTechnicalBreakdown(1000, 600, 200, 200);
        assertEquals(375, b.correctness());
        assertEquals(375, b.performance());
        assertEquals(250, b.design());
        assertEquals(1000, b.technicalTotal());
    }

    @Test
    void eachComponentEarnsOnlyItsAchievedFraction() {
        var b = SubmissionService.buildTechnicalBreakdown(0, 300, 100, 0);
        assertEquals(188, b.correctness());
        assertEquals(188, b.performance());
        assertEquals(0, b.design());
        assertEquals(376, b.technicalTotal());
    }
}
