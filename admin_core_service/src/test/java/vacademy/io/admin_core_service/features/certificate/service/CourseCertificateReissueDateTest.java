package vacademy.io.admin_core_service.features.certificate.service;

import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.certificate.entity.IssuedCertificate;

import java.util.Date;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A re-rendered certificate keeps the date it was issued on. */
class CourseCertificateReissueDateTest {

    @Test
    void reRenderKeepsTheOriginalIssueDate() {
        Date issued = new Date(1_765_324_800_000L); // 2025-12-10
        IssuedCertificate existing = IssuedCertificate.builder().issuedAt(issued).build();

        assertEquals(issued, CourseCertificateService.originalOrToday(Optional.of(existing)));
    }

    @Test
    void withNoExistingCertificateTodayIsUsed() {
        long before = System.currentTimeMillis();

        Date printed = CourseCertificateService.originalOrToday(Optional.empty());

        assertTrue(printed.getTime() >= before);
    }
}
