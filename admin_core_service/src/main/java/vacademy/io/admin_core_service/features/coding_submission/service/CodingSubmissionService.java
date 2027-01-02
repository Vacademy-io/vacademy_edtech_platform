package vacademy.io.admin_core_service.features.coding_submission.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.ReadRule;
import vacademy.io.admin_core_service.features.coding_submission.dto.CodingSubmissionDto;
import vacademy.io.admin_core_service.features.coding_submission.dto.CodingSubmissionSummaryDto;
import vacademy.io.admin_core_service.features.coding_submission.dto.SubmitCodingRequestDto;
import vacademy.io.admin_core_service.features.coding_submission.entity.CodingSubmission;
import vacademy.io.admin_core_service.features.coding_submission.repository.CodingSubmissionRepository;
import vacademy.io.admin_core_service.features.learner_quiz.answerkey.AuthoringAnswerAccess;
import vacademy.io.admin_core_service.features.learner_tracking.service.LearnerTrackingAsyncService;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;

import java.util.Date;

@Slf4j
@Service
public class CodingSubmissionService {

    @Autowired
    private CodingSubmissionRepository repository;

    @Autowired
    private LearnerTrackingAsyncService learnerTrackingAsyncService;

    @Autowired
    private ReadRule readRule;

    @Autowired
    private AuthoringAnswerAccess authoringAnswerAccess;

    @Autowired
    private InstituteAccessValidator instituteAccessValidator;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * Persist a learner-submitted coding attempt. Always uses the calling
     * user's id as `learner_id` — clients can't impersonate.
     */
    public CodingSubmissionDto submit(CustomUserDetails user, SubmitCodingRequestDto req) {
        if (user == null || user.getUserId() == null) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED,
                    "Authenticated user required to submit a coding attempt.");
        }
        if (req == null || req.getSlideId() == null || req.getSlideId().isBlank()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "slideId is required.");
        }
        if (req.getLanguage() == null || req.getLanguage().isBlank()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "language is required.");
        }
        if (req.getSourceCode() == null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "sourceCode is required (may be empty).");
        }

        CodingSubmission entity = CodingSubmission.builder()
                .slideId(req.getSlideId())
                .learnerId(user.getUserId())
                .packageSessionId(req.getPackageSessionId())
                .language(req.getLanguage())
                .sourceCode(req.getSourceCode())
                .verdict(safeStr(req.getVerdict(), "ERROR"))
                .passedCount(safeInt(req.getPassedCount()))
                .totalCount(safeInt(req.getTotalCount()))
                .score(safeDouble(req.getScore()))
                .maxPoints(safeDouble(req.getMaxPoints()))
                .testcaseResultsJson(req.getTestcaseResultsJson())
                .totalTimeMs(safeInt(req.getTotalTimeMs()))
                .peakMemoryKb(safeInt(req.getPeakMemoryKb()))
                .submittedAt(new Date())
                .sessionStartedAt(req.getSessionStartedAt())
                .build();

        CodingSubmission saved = repository.save(entity);

        // Fire the learner_operation cascade so this slide counts as completed
        // in chapter / module / subject / package_session rollups. Code Editor
        // is stored under source_type = DOCUMENT so the cascade writes
        // PERCENTAGE_DOCUMENT_COMPLETED = 100. Any submission counts —
        // verdict / score / passing tests don't gate this (intentional product
        // call: completion bar is "the learner submitted," and grade quality
        // lives separately on coding_submission for admin review). The
        // cascade runs @Async, so this call returns immediately.
        if (hasFullCascadeContext(req)) {
            learnerTrackingAsyncService.updateLearnerOperationsForCodingSubmission(
                    user.getUserId(),
                    req.getSlideId(),
                    req.getChapterId(),
                    req.getModuleId(),
                    req.getSubjectId(),
                    req.getPackageSessionId());
        } else {
            // Submission persisted, but cascade can't fire without all four
            // parent IDs. Log so this is visible if any caller forgets to
            // ship the context. Not throwing — the submission itself is
            // saved and recoverable; only the rollup is missed.
            log.warn("Coding submission {} saved without full cascade context "
                    + "(chapterId={}, moduleId={}, subjectId={}, packageSessionId={}). "
                    + "Slide-level progress not updated.",
                    saved.getId(), req.getChapterId(), req.getModuleId(),
                    req.getSubjectId(), req.getPackageSessionId());
        }

        return CodingSubmissionDto.from(saved);
    }

    private static boolean hasFullCascadeContext(SubmitCodingRequestDto req) {
        return notBlank(req.getChapterId())
                && notBlank(req.getModuleId())
                && notBlank(req.getSubjectId())
                && notBlank(req.getPackageSessionId());
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /**
     * List submissions for a slide. Auth rules:
     *   - Admins / root users: may see all submissions for the slide; optional
     *     learnerId filter narrows the list.
     *   - Other users: forced to learnerId = self, regardless of what they
     *     passed in the query (prevents cross-learner peeking).
     */
    public Page<CodingSubmissionSummaryDto> list(
            CustomUserDetails user,
            String slideId,
            String learnerIdFilter,
            int page,
            int size) {

        if (slideId == null || slideId.isBlank()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "slideId is required.");
        }

        Pageable pageable = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100));

        boolean privileged = isPrivileged(user)
                && readRule.allows("coding.submissions", "not_staff", user, () -> readsEveryRowOn(user, slideId));
        Page<CodingSubmission> rows;

        if (privileged) {
            if (learnerIdFilter != null && !learnerIdFilter.isBlank()) {
                rows = repository.findBySlideIdAndLearnerIdOrderBySubmittedAtDesc(
                        slideId, learnerIdFilter, pageable);
            } else {
                rows = repository.findBySlideIdOrderBySubmittedAtDesc(slideId, pageable);
            }
        } else {
            // Non-privileged: always scoped to self.
            String selfId = user != null ? user.getUserId() : null;
            if (selfId == null) {
                throw new VacademyException(HttpStatus.UNAUTHORIZED, "Unauthenticated request.");
            }
            rows = repository.findBySlideIdAndLearnerIdOrderBySubmittedAtDesc(
                    slideId, selfId, pageable);
        }

        return rows.map(CodingSubmissionSummaryDto::from);
    }

    /**
     * Fetch one submission by id. Privileged users get any row (including the
     * full hidden-test results, which they need for grading visibility). For
     * non-privileged users we still return their own row, but we redact the
     * `expected` and `stdout` fields on hidden test cases — otherwise a learner
     * could read the answer key from the network payload via DevTools.
     */
    public CodingSubmissionDto get(CustomUserDetails user, String id) {
        CodingSubmission row = repository.findById(id)
                .orElseThrow(() -> new VacademyException(
                        HttpStatus.NOT_FOUND, "Submission not found: " + id));

        boolean privileged = isPrivileged(user)
                && readRule.allows("coding.submissionById", "not_staff", user,
                        () -> readsEveryRowOn(user, row.getSlideId()));
        if (!privileged) {
            String selfId = user != null ? user.getUserId() : null;
            if (selfId == null || !selfId.equals(row.getLearnerId())) {
                throw new VacademyException(
                        HttpStatus.FORBIDDEN, "Not allowed to view this submission.");
            }
            row.setTestcaseResultsJson(redactHiddenTests(row.getTestcaseResultsJson()));
        }
        return CodingSubmissionDto.from(row);
    }

    /**
     * Strip `expected`, `stdout`, and `stderr` from any test-case result whose
     * `visible` flag is false. Pass/fail, time/memory and the visible-vs-hidden
     * marker are preserved so the UI still renders meaningful per-test status.
     *
     * Returns the original JSON unchanged if it can't be parsed (defensive —
     * we'd rather surface odd data than corrupt it).
     */
    private String redactHiddenTests(String json) {
        if (json == null || json.isBlank()) return json;
        try {
            JsonNode root = objectMapper.readTree(json);
            if (!(root instanceof ArrayNode arr)) return json;
            for (JsonNode node : arr) {
                if (!(node instanceof ObjectNode obj)) continue;
                JsonNode visible = obj.get("visible");
                if (visible != null && visible.isBoolean() && !visible.booleanValue()) {
                    obj.remove("expected");
                    obj.remove("stdout");
                    obj.remove("stderr");
                }
            }
            return objectMapper.writeValueAsString(arr);
        } catch (Exception e) {
            // Defensive: malformed JSON shouldn't break the read path.
            return json;
        }
    }

    // ---- helpers ---------------------------------------------------------

    private static boolean isPrivileged(CustomUserDetails user) {
        if (user == null) return false;
        if (SuperAdminAuthUtil.isSuperAdminUserId(user.getUserId())) {
            return true;
        }
        if (user.getAuthorities() == null) return false;
        return user.getAuthorities().stream()
                .map(a -> a.getAuthority())
                .anyMatch(a -> a != null && (a.equalsIgnoreCase("ADMIN")
                        || a.equalsIgnoreCase("TEACHER")));
    }

    private static String safeStr(String s, String fallback) {
        return (s == null || s.isBlank()) ? fallback : s;
    }
    private static int safeInt(Integer i) { return i == null ? 0 : i; }
    private static double safeDouble(Double d) { return d == null ? 0d : d; }

    /**
     * Who reads every learner's rows on a slide, hidden tests included: staff of the institute the
     * request is made in, where a course of that institute holds the slide; the creator of such a
     * course; a platform super admin. One lookup of the slide's courses; a platform super admin
     * needs none.
     */
    private boolean readsEveryRowOn(CustomUserDetails user, String slideId) {
        return instituteAccessValidator.isPlatformSuperAdmin(user)
                || authoringAnswerAccess.keepsAnswersOnSlide(user, slideId);
    }
}
