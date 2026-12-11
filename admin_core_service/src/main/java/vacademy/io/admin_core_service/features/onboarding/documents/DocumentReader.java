package vacademy.io.admin_core_service.features.onboarding.documents;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.common.auth.dto.UserDTO;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a handed-in paper in the background and compares it with the person's profile. Nothing
 * waits for it and nothing depends on it: without a reading, staff check the paper by eye. What
 * was read is never logged.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentReader {

    private static final String UNAVAILABLE = "UNAVAILABLE";

    private final OnboardingStepDocumentRepository documentRepository;
    private final OnboardingStepInstanceRepository stepInstanceRepository;
    private final OnboardingInstanceRepository instanceRepository;
    private final OnboardingStepRepository stepRepository;
    private final OnboardingDocumentsService documentsService;
    private final DocumentReadClient client;
    private final AuthService authService;
    private final PlatformTransactionManager transactionManager;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Async("taskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(DocumentHandedIn event) {
        OnboardingStepDocument doc = documentRepository.findById(event.documentId()).orElse(null);
        if (doc == null || !OnboardingStepDocument.READING.equals(doc.getReadStatus())) return;
        Outcome outcome;
        try {
            outcome = read(doc);
        } catch (Exception e) {
            log.warn("onboarding.document_read_failed documentId={}: {}", doc.getId(), e.getClass().getSimpleName());
            outcome = new Outcome(null, UNAVAILABLE);
        }
        store(doc.getId(), outcome);
    }

    private record Outcome(String result, String error) {
    }

    /** On a fresh copy of the row: staff may have approved the paper while it was being read. */
    private void store(String documentId, Outcome outcome) {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx ->
                documentRepository.findById(documentId).ifPresent(doc -> {
                    doc.setReadStatus(outcome.error() == null
                            ? OnboardingStepDocument.READ : OnboardingStepDocument.READ_FAILED);
                    doc.setReadResult(outcome.result());
                    doc.setReadError(outcome.error());
                    documentRepository.save(doc);
                }));
    }

    private Outcome read(OnboardingStepDocument doc) throws Exception {
        OnboardingStepInstance si = stepInstanceRepository.findById(doc.getStepInstanceId()).orElseThrow();
        OnboardingInstance instance = instanceRepository.findById(si.getOnboardingInstanceId()).orElseThrow();
        DocumentsStepConfig.Paper paper = stepRepository.findById(si.getStepId())
                .flatMap(step -> DocumentsStepConfig.of(step).paper(doc.getDocumentKey())).orElseThrow();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("institute_id", doc.getInstituteId());
        body.put("user_id", doc.getUploadedBy());
        body.put("subject_user_id", instance.getEffectiveSubjectUserId());
        body.put("document_id", doc.getId());
        body.put("document_name", paper.getName());
        body.put("document_hint", paper.getDescription());
        body.put("file_ids", documentsService.files(doc).stream()
                .map(OnboardingDocumentsService.StoredFile::fileId).toList());
        body.put("details", paper.getDetails().stream().map(d -> Map.of(
                "key", d.getKey(), "label", d.getLabel(),
                "is_date", d.getCompareWith() == DocumentsStepConfig.CompareWith.DATE_OF_BIRTH)).toList());

        JsonNode answer = client.read(body);
        String error = answer == null ? UNAVAILABLE : text(answer, "error");
        if (error != null) return new Outcome(null, error.length() > 40 ? UNAVAILABLE : error);
        UserDTO person = person(instance.getEffectiveSubjectUserId());
        List<DocumentReading.Value> values = paper.getDetails().stream()
                .map(d -> DocumentChecks.compare(d, text(answer.path("values"), d.getKey()), person))
                .toList();
        return new Outcome(objectMapper.writeValueAsString(DocumentReading.builder()
                .looksRight(answer.path("looks_right").isBoolean() ? answer.path("looks_right").booleanValue() : null)
                .seenAs(text(answer, "seen_as"))
                .clear(answer.path("clear").isBoolean() ? answer.path("clear").booleanValue() : null)
                .values(values)
                .build()), null);
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.path(key);
        return value.isNull() || value.isMissingNode() || value.asText().isBlank() ? null : value.asText().trim();
    }

    private UserDTO person(String userId) {
        try {
            return authService.getUsersFromAuthServiceByUserIds(List.of(userId)).stream().findFirst().orElse(null);
        } catch (Exception e) {
            return null; // the details are still worth showing without the comparison
        }
    }
}
