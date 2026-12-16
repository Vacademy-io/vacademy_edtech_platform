package vacademy.io.assessment_service.features.open_evaluation.portal;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.assessment_service.features.assessment.client.EvalApiStorageClient;
import vacademy.io.assessment_service.features.open_evaluation.submission.ApiSubmissionStore;
import vacademy.io.assessment_service.features.open_evaluation.submission.SubmissionViews;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.media.service.FileService;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The dashboard's read of the copies a partner's system sent through the public API
 * ({@code api_submission}). The dashboard's own copy lists are built from bulk-check batches
 * and learner attempts; an API copy is neither, so without this the institute's teachers saw
 * the question paper but none of the copies that were checked for it.
 *
 * <p>Read-only. Every row is scoped by institute, and only the live version of each copy is
 * listed (a re-sent copy replaces the earlier one).
 */
@Slf4j
@Service
public class ApiCopiesPortalService {

    static final int LIST_LIMIT = 1000;
    static final int LINK_SECONDS = 300;

    /** One API copy as the dashboard lists it. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ApiCopy(
            String attemptId, String candidateName, String rollNumber, String externalId, String status,
            Integer pages, Double marks, Double maxMarks, boolean needsReview, boolean checkedCopyAvailable,
            String submittedAt, String gradedAt, String errorMessage, String source) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Link(String url, String expiresAt) {
    }

    private final ApiSubmissionStore store;
    private final NamedParameterJdbcTemplate jdbc;
    private final EvalApiStorageClient storage;
    private final FileService fileService;

    @Autowired
    public ApiCopiesPortalService(ApiSubmissionStore store, JdbcTemplate jdbcTemplate, EvalApiStorageClient storage,
            FileService fileService) {
        this.store = store;
        this.jdbc = new NamedParameterJdbcTemplate(jdbcTemplate);
        this.storage = storage;
        this.fileService = fileService;
    }

    /** Newest first. */
    @Transactional(readOnly = true)
    public List<ApiCopy> list(String instituteId, String assessmentId) {
        List<ApiSubmissionStore.SubmissionView> views = store.list(instituteId, assessmentId, true,
                ApiSubmissionStore.Filters.none(), null, LIST_LIMIT);
        if (views.isEmpty()) {
            return List.of();
        }
        Map<String, Double> marks = marksOf(views.stream().map(ApiSubmissionStore.SubmissionView::attemptId).toList());
        Double max = maxMarks(assessmentId);
        return views.stream()
                .sorted((a, b) -> b.createdAt().compareTo(a.createdAt()))
                .map(v -> toCopy(v, marks.get(v.attemptId()), max))
                .toList();
    }

    static ApiCopy toCopy(ApiSubmissionStore.SubmissionView v, Double marks, Double max) {
        boolean available = v.evaluatedFileId() != null && !v.evaluatedFileId().isBlank();
        String status = SubmissionViews.publicStatus(v);
        boolean graded = "graded".equals(status) || "partially_graded".equals(status);
        return new ApiCopy(
                v.attemptId(), v.candidateName(), v.candidateRoll(), v.candidateExternalId(), status, v.pages(),
                graded ? marks : null, max,
                !SubmissionViews.submissionReasons(v).isEmpty() || v.questionNeedsReview(),
                available,
                v.createdAt() == null ? null : v.createdAt().toString(),
                v.processCompletedAt() == null ? null : v.processCompletedAt().toString(),
                "failed".equals(status) ? v.errorMessage() : null,
                "API");
    }

    /** A short signed link to the checked copy; the private store is not served by the public CDN. */
    @Transactional(readOnly = true)
    public Link checkedCopyLink(String instituteId, String attemptId) {
        ApiSubmissionStore.SubmissionView v = store.findView(instituteId, attemptId)
                .orElseThrow(() -> new VacademyException("Copy not found"));
        String fileId = v.evaluatedFileId();
        if (fileId == null || fileId.isBlank()) {
            throw new VacademyException("This copy has no checked copy yet");
        }
        try {
            EvalApiStorageClient.SignedUrl signed = storage.signedUrl(fileId, LINK_SECONDS);
            return new Link(signed.url(), signed.expiresAt());
        } catch (EvalApiStorageClient.NotFound e) {
            // Copies rendered before API copies went to the private prefix sit in the public store.
            try {
                String url = fileService.getPublicUrlForFileId(fileId);
                if (url != null && !url.isBlank()) {
                    return new Link(url, null);
                }
            } catch (Exception inner) {
                log.warn("[api-copies] no public URL for checked copy {}: {}", attemptId, inner.getMessage());
            }
            throw new VacademyException("The checked copy could not be found");
        } catch (EvalApiStorageClient.Refused | EvalApiStorageClient.Unavailable e) {
            throw new VacademyException("The checked copy store is busy, try again in a minute");
        }
    }

    private Map<String, Double> marksOf(List<String> attemptIds) {
        Map<String, Double> out = new HashMap<>();
        jdbc.query("SELECT id, result_marks FROM student_attempt WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", attemptIds), rs -> {
                    double m = rs.getDouble("result_marks");
                    out.put(rs.getString("id"), rs.wasNull() ? null : m);
                });
        return out;
    }

    private Double maxMarks(String assessmentId) {
        Double sum = jdbc.queryForObject("SELECT SUM(total_marks) FROM public.section"
                + " WHERE assessment_id = :id AND status <> 'DELETED'",
                new MapSqlParameterSource("id", assessmentId), Double.class);
        return sum != null && sum > 0 ? sum : null;
    }
}
