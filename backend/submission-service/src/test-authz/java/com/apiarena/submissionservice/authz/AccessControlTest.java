package com.apiarena.submissionservice.authz;

import io.github.eduu115.authzsnapshot.core.model.Severity;
import io.github.eduu115.authzsnapshot.junit.AuthzReport;
import io.github.eduu115.authzsnapshot.junit.slice.AuthzSnapshotTest;
import org.junit.jupiter.api.Test;

/**
 * Who can call each endpoint, checked against authz-snapshot.md, and no warning that authz-baseline.json does not
 * accept. The slice starts only the web and security layers and
 * mocks everything else. Every infrastructure address of this service points at a closed port, so even a missed
 * connection attempt cannot reach a real database, broker or service.
 */
@AuthzSnapshotTest(
        properties = {
            "influx.url=http://127.0.0.1:1",
            "services.ai-review-url=http://127.0.0.1:1",
            "services.auth-url=http://127.0.0.1:1",
            "services.candidate-host=127.0.0.1",
            "services.challenge-url=http://127.0.0.1:1",
            "services.notification-url=http://127.0.0.1:1",
            "services.sandbox-url=http://127.0.0.1:1",
            "services.testing-url=http://127.0.0.1:1",
            "spring.data.mongodb.uri=mongodb://127.0.0.1:1/none",
            "spring.data.redis.host=127.0.0.1",
            "spring.data.redis.port=1",
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:1/none",
            "spring.kafka.bootstrap-servers=127.0.0.1:1"
        })
class AccessControlTest {

    @Test
    void accessMatrixIsReviewed(AuthzReport report) {
        report.assertMatchesSnapshot();
        report.assertNoFindings(Severity.WARNING);
    }
}
