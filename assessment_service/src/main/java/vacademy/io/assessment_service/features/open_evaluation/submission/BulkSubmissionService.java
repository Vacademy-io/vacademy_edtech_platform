package vacademy.io.assessment_service.features.open_evaluation.submission;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vacademy.io.assessment_service.features.open_evaluation.error.ApiErrorCode;
import vacademy.io.assessment_service.features.open_evaluation.error.OpenApiException;
import vacademy.io.assessment_service.features.open_evaluation.submission.dto.SubmissionInputs;
import vacademy.io.common.auth.apikey.ApiKeyPrincipal;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code POST /exams/{id}/submissions/bulk}: up to 100 handwritten copies in one call.
 *
 * <p>Every item is the same call as a single {@code POST /exams/{id}/submissions}
 * ({@link OpenSubmissionService#create}): same checks, same credit reservation, same daily
 * quota, same one-upload-one-submission rule. Items run one after the other, each in its own
 * transaction, so one refused copy never undoes another and credits are never reserved beyond
 * the balance (every item re-checks it under the institute's credit lock).
 *
 * <p><b>Retries.</b> An item whose upload is already used by a live submission of the same
 * exam and the same candidate is reported as accepted with that submission and
 * {@code replayed: true}: a partner that lost the response resends the same body and gets
 * the same answer, without a second charge. Anything else is a per-item error.
 *
 * <p><b>Quota.</b> Once the daily copy quota says no, the rest of the call would say no too,
 * so the remaining items are rejected with the same code without being tried. A shortage of
 * credits is not treated that way: a later, shorter copy may still fit.
 */
@Slf4j
@Service
public class BulkSubmissionService {

    public static final int MAX_ITEMS = 100;
    /** Codes after which no later item of the same call can be accepted. */
    static final Set<String> STOP_CODES = Set.of(ApiErrorCode.DAILY_QUOTA_EXCEEDED);

    private final OpenSubmissionService submissions;

    public BulkSubmissionService(OpenSubmissionService submissions) {
        this.submissions = submissions;
    }

    /** {@code {results: [...], accepted: n, rejected: m}}. */
    public Map<String, Object> submit(ApiKeyPrincipal key, String examId, SubmissionInputs.BulkSubmissions body) {
        List<SubmissionInputs.BulkItem> items = body == null ? null : body.getItems();
        if (items == null || items.isEmpty() || items.size() > MAX_ITEMS) {
            throw OpenApiException.validation("items", "out_of_range", "Send 1 to " + MAX_ITEMS + " items.");
        }
        submissions.requireBulkTarget(key, examId);

        List<Map<String, Object>> results = new ArrayList<>();
        int accepted = 0;
        Map<String, Object> stop = null;
        for (int i = 0; i < items.size(); i++) {
            Map<String, Object> result = stop != null ? notTried(i, stop) : attempt(key, examId, i, items.get(i), body);
            if ("accepted".equals(result.get("status"))) {
                accepted++;
            } else if (stop == null && result.get("error") instanceof Map<?, ?> error
                    && STOP_CODES.contains(String.valueOf(error.get("code")))) {
                @SuppressWarnings("unchecked")
                Map<String, Object> reason = (Map<String, Object>) error;
                stop = reason;
            }
            results.add(result);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("results", results);
        out.put("accepted", accepted);
        out.put("rejected", results.size() - accepted);
        return out;
    }

    private Map<String, Object> attempt(ApiKeyPrincipal key, String examId, int index, SubmissionInputs.BulkItem item,
            SubmissionInputs.BulkSubmissions bulk) {
        if (item == null) {
            return rejected(index, OpenApiException.validation("items[" + index + "]", "required", "The item is empty."));
        }
        SubmissionInputs.CreateSubmission single = new SubmissionInputs.CreateSubmission();
        single.setCandidate(item.getCandidate());
        single.setCandidateId(item.getCandidateId());
        single.setUploadId(item.getUploadId());
        single.setMetadata(item.getMetadata());
        single.setReplace(bulk.getReplace());
        try {
            OpenSubmissionService.Created created = submissions.create(key, examId, single);
            Map<String, Object> out = base(index, "accepted");
            out.put("submission_id", created.submissionId());
            out.put("pages", created.quote() == null ? null : created.quote().get("pages"));
            out.put("quote", created.quote());
            out.put("error", null);
            return out;
        } catch (OpenApiException e) {
            if (ApiErrorCode.UPLOAD_ALREADY_USED.equals(e.getCode())) {
                Map<String, Object> replay = replayed(key, examId, index, item, e);
                if (replay != null) {
                    return replay;
                }
            }
            return rejected(index, e);
        } catch (RuntimeException e) {
            log.error("[open-api] bulk item {} of exam {} failed: {}", index, examId, e.toString());
            Map<String, Object> out = base(index, "rejected");
            out.put("submission_id", null);
            out.put("pages", null);
            out.put("quote", null);
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", ApiErrorCode.INTERNAL_ERROR);
            error.put("message", "This copy could not be accepted. Send it again.");
            out.put("error", error);
            return out;
        }
    }

    /**
     * The upload was used by a submission of this same exam and candidate: this item was
     * already accepted by an earlier call. Null when it was something else (another exam, another
     * candidate, a replaced or deleted submission), which stays the 409 it is.
     */
    private Map<String, Object> replayed(ApiKeyPrincipal key, String examId, int index, SubmissionInputs.BulkItem item,
            OpenApiException conflict) {
        Object submissionId = conflict.getDetails().get("submission_id");
        if (submissionId == null) {
            return null;
        }
        ApiSubmissionStore.SubmissionView view;
        try {
            view = submissions.requireView(key, String.valueOf(submissionId));
        } catch (OpenApiException notFound) {
            return null;
        }
        boolean sameCandidate = (item.getCandidateId() != null && item.getCandidateId().trim().equals(view.candidateId()))
                || (item.getCandidate() != null && item.getCandidate().getExternalId() != null
                        && item.getCandidate().getExternalId().trim().equals(view.candidateExternalId()));
        if (!examId.equals(view.examId()) || !view.isLive() || !sameCandidate) {
            return null;
        }
        Map<String, Object> out = base(index, "accepted");
        out.put("submission_id", view.attemptId());
        out.put("pages", view.pages());
        out.put("quote", null);
        out.put("replayed", true);
        out.put("error", null);
        return out;
    }

    private static Map<String, Object> notTried(int index, Map<String, Object> stop) {
        Map<String, Object> out = base(index, "rejected");
        out.put("submission_id", null);
        out.put("pages", null);
        out.put("quote", null);
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", stop.get("code"));
        error.put("message", "Not submitted: " + stop.get("message"));
        out.put("error", error);
        return out;
    }

    private static Map<String, Object> rejected(int index, OpenApiException e) {
        Map<String, Object> out = base(index, "rejected");
        out.put("submission_id", null);
        out.put("pages", null);
        out.put("quote", null);
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", e.getCode());
        error.put("message", e.getMessage());
        if (!e.getDetails().isEmpty()) {
            error.put("details", e.getDetails());
        }
        out.put("error", error);
        return out;
    }

    private static Map<String, Object> base(int index, String status) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("index", index);
        out.put("status", status);
        return out;
    }
}
