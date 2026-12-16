package vacademy.io.assessment_service.features.open_evaluation.portal;

import org.junit.jupiter.api.Test;
import vacademy.io.assessment_service.features.open_evaluation.submission.ApiSubmissionStore.SubmissionView;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiCopiesPortalServiceTest {

    private static SubmissionView view(String processStatus, String evaluatedFileId, String reviewReasons,
            boolean anyFailed, boolean needsReview, String error) {
        return new SubmissionView("att", "exam", "cand", "inst", "key", "LIVE", "handwritten", "up", 8, "{}",
                reviewReasons, null, null, Instant.parse("2026-12-15T15:04:58Z"), Instant.parse("2026-12-15T16:06:36Z"),
                "NX0020", "Janaki Sabareesh", "20", "PENDING", null, evaluatedFileId, "EVALUATING", "proc",
                processStatus, "GRADING", 5, 5, error, BigDecimal.valueOf(8), Instant.parse("2026-12-15T15:04:58Z"),
                Instant.parse("2026-12-15T16:02:03Z"), Instant.parse("2026-12-15T16:06:35Z"), "COPY", 8, "inst", 1,
                anyFailed, needsReview, null);
    }

    @Test
    void gradedCopyShowsMarksTagAndCheckedCopy() {
        ApiCopiesPortalService.ApiCopy c = ApiCopiesPortalService.toCopy(
                view("COMPLETED", "file-1", null, false, false, null), 23.0, 40.0);
        assertEquals("API", c.source());
        assertEquals("graded", c.status());
        assertEquals(23.0, c.marks());
        assertEquals(40.0, c.maxMarks());
        assertEquals("Janaki Sabareesh", c.candidateName());
        assertEquals("20", c.rollNumber());
        assertTrue(c.checkedCopyAvailable());
        assertFalse(c.needsReview());
        assertEquals("2026-12-15T16:06:35Z", c.gradedAt());
    }

    @Test
    void runningCopyHidesPartialMarksAndHasNoCheckedCopy() {
        ApiCopiesPortalService.ApiCopy c = ApiCopiesPortalService.toCopy(
                view("EVALUATING", null, null, false, false, null), 5.0, 40.0);
        assertEquals("grading", c.status());
        assertNull(c.marks());
        assertFalse(c.checkedCopyAvailable());
    }

    @Test
    void reviewReasonsOrLowConfidenceFlagNeedsReview() {
        assertTrue(ApiCopiesPortalService.toCopy(
                view("COMPLETED", "f", "[\"pages_beyond_vision_limit\"]", false, false, null), 1.0, 2.0).needsReview());
        assertTrue(ApiCopiesPortalService.toCopy(
                view("COMPLETED", "f", null, false, true, null), 1.0, 2.0).needsReview());
    }

    @Test
    void failedCopyCarriesTheReason() {
        ApiCopiesPortalService.ApiCopy c = ApiCopiesPortalService.toCopy(
                view("FAILED", null, null, false, false, "Unreadable scan"), null, 2.0);
        assertEquals("failed", c.status());
        assertEquals("Unreadable scan", c.errorMessage());
    }
}
