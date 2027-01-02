package vacademy.io.assessment_service.features.assessment.service.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.assessment_service.features.assessment.dto.ClosedAssessmentParticipantsResponse;
import vacademy.io.assessment_service.features.assessment.dto.ParticipantsDetailsDto;
import vacademy.io.assessment_service.features.assessment.dto.export.copies.AnswerCopiesRequest;
import vacademy.io.assessment_service.features.assessment.dto.export.copies.AnswerCopiesResponse;
import vacademy.io.assessment_service.features.assessment.dto.export.copies.AnswerCopyRow;
import vacademy.io.assessment_service.features.assessment.manager.AssessmentParticipantsManager;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Lists the answer copies (the uploaded sheet and the checked copy) of the submissions
 * on the Submissions tab, so the admin's browser can fetch and zip them. Only file ids
 * leave the server: nothing is downloaded, rendered or zipped here.
 */
@Slf4j
@Service
public class AnswerCopyExportService {

    /** Submissions per export. The browser holds the zip, so keep it to a class-sized batch. */
    static final int MAX_ATTEMPTS = 1000;

    /** Attempt ids per IN (...) query. */
    private static final int CHUNK = 200;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private AssessmentParticipantsManager assessmentParticipantsManager;

    @Autowired
    private StudentAttemptRepository studentAttemptRepository;

    public AnswerCopiesResponse listAnswerCopies(CustomUserDetails user, AnswerCopiesRequest req) {
        if (req == null || !StringUtils.hasText(req.getAssessmentId()) || !StringUtils.hasText(req.getInstituteId())) {
            throw new VacademyException("Invalid Request");
        }

        List<String> attemptIds = resolveAttemptIds(user, req);
        if (attemptIds.isEmpty()) {
            throw new VacademyException("No submissions match the export selection");
        }
        if (attemptIds.size() > MAX_ATTEMPTS) {
            throw new VacademyException("Selection of " + attemptIds.size()
                    + " exceeds the limit of " + MAX_ATTEMPTS
                    + ". Narrow the filter or select fewer submissions.");
        }

        Map<String, AnswerCopyRow> rowsById = new HashMap<>();
        for (int from = 0; from < attemptIds.size(); from += CHUNK) {
            List<String> chunk = attemptIds.subList(from, Math.min(from + CHUNK, attemptIds.size()));
            for (AnswerCopyRow row : studentAttemptRepository.findAnswerCopyRows(
                    req.getAssessmentId(), req.getInstituteId(), chunk)) {
                rowsById.put(row.getAttemptId(), row);
            }
        }

        // Keep the tab's order. An id that is not on this assessment and institute
        // (only possible with explicit ids) has no row and is dropped.
        List<AnswerCopiesResponse.Item> items = new ArrayList<>();
        for (String id : attemptIds) {
            AnswerCopyRow row = rowsById.get(id);
            if (row == null) continue;
            items.add(AnswerCopiesResponse.Item.builder()
                    .attemptId(row.getAttemptId())
                    .studentName(row.getStudentName())
                    .username(row.getUsername())
                    .email(row.getEmail())
                    .originalFileId(extractOriginalFileId(row.getAttemptData()))
                    .checkedFileId(StringUtils.hasText(row.getEvaluatedFileId()) ? row.getEvaluatedFileId() : null)
                    .build());
        }
        return AnswerCopiesResponse.builder().items(items).build();
    }

    private List<String> resolveAttemptIds(CustomUserDetails user, AnswerCopiesRequest req) {
        if (req.getAttemptIds() != null && !req.getAttemptIds().isEmpty()) {
            return req.getAttemptIds().stream()
                    .filter(StringUtils::hasText)
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new))
                    .stream().toList();
        }
        if (req.getFilter() == null) {
            throw new VacademyException("Provide either attempt_ids or a filter");
        }

        // One page of cap+1 so an over-cap selection is caught without paging the whole list.
        ClosedAssessmentParticipantsResponse response = assessmentParticipantsManager
                .getAllParticipantsForAssessment(user, req.getInstituteId(), req.getAssessmentId(),
                        req.getFilter(), 0, MAX_ATTEMPTS + 1)
                .getBody();
        if (response == null || response.getContent() == null) {
            return List.of();
        }
        return response.getContent().stream()
                .map(ParticipantsDetailsDto::getAttemptId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    /** attempt_data's top-level "fileId"; null when absent, blank or the JSON is unreadable. */
    static String extractOriginalFileId(String attemptData) {
        if (!StringUtils.hasText(attemptData)) return null;
        try {
            JsonNode fileId = MAPPER.readTree(attemptData).path("fileId");
            return fileId.isTextual() && StringUtils.hasText(fileId.asText()) ? fileId.asText() : null;
        } catch (Exception e) {
            return null;
        }
    }
}
