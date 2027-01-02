package vacademy.io.admin_core_service.features.onboarding.documents;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.common.media.dto.FileDetailsDTO;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingRoleKey;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepInstanceStatus;
import vacademy.io.admin_core_service.features.onboarding.enums.OnboardingStepTypeEnum;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;
import vacademy.io.common.exceptions.VacademyException;

import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/** Handing papers in, opening them and checking them, on a documents step. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OnboardingDocumentsService {

    /** A reading still "running" after this was lost in a restart. */
    static final int READING_LOST_AFTER_MINUTES = 5;
    private static final int MAX_NOTE = 1000;

    private final OnboardingStepDocumentRepository documentRepository;
    private final OnboardingStepInstanceRepository stepInstanceRepository;
    private final OnboardingInstanceRepository instanceRepository;
    private final OnboardingStepRepository stepRepository;
    private final OnboardingStepInstanceService stepInstanceService;
    private final DocumentsStepTypeHandler stepTypeHandler;
    private final MediaService mediaService;
    private final NotificationService notificationService;
    private final ApplicationEventPublisher eventPublisher;
    private final PlatformTransactionManager transactionManager;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestTemplate fileClient = fileClient();

    /** A stored file as kept in onboarding_step_document.files. */
    public record StoredFile(String fileId, String name, String type, long size) {
    }

    public record OpenedFile(byte[] bytes, String name, String type) {
    }

    public OnboardingDocumentsDTO view(String stepInstanceId, boolean canEdit, boolean staff) {
        OnboardingStepInstance si = stepInstance(stepInstanceId);
        DocumentsStepConfig config = config(si);
        Map<String, OnboardingStepDocument> handedIn = stepTypeHandler.live(stepInstanceId);
        boolean open = isOpen(si);
        return OnboardingDocumentsDTO.builder()
                .stepInstanceId(stepInstanceId)
                .instructions(config.getInstructions())
                .reviewRequired(config.needsReview())
                .canUpload(open && canEdit)
                .canReview(open && canEdit && staff)
                .ready(open && DocumentsStepTypeHandler.waitingFor(config, handedIn).isEmpty())
                .documents(config.papers().stream().map(p -> OnboardingDocumentsDTO.Item.builder()
                        .key(p.getKey())
                        .name(p.getName())
                        .description(p.getDescription())
                        .required(p.isNeeded())
                        .isRead(p.isRead())
                        .handIn(handIn(handedIn.get(p.getKey()), staff))
                        .build()).toList())
                .build();
    }

    public void handIn(String stepInstanceId, String documentKey, List<MultipartFile> files,
                       boolean staff, String actorRoleKey, String actorUserId) {
        OnboardingStepInstance si = stepInstance(stepInstanceId);
        DocumentsStepConfig config = config(si);
        requireOpen(si);
        DocumentsStepConfig.Paper paper = config.paper(documentKey)
                .orElseThrow(() -> new InvalidRequestException("This step does not ask for that document."));
        if (files == null || files.isEmpty()) throw new InvalidRequestException("Choose a file to upload.");
        if (files.size() > DocumentUploadRules.MAX_FILES) {
            throw new InvalidRequestException("Upload at most " + DocumentUploadRules.MAX_FILES + " files for one document.");
        }
        requireReplaceable(si, config, documentKey, staff);
        List<String> types = files.stream().map(DocumentUploadRules::typeOf).toList();
        String storedFiles = store(files, types);
        String instituteId = instance(si).getInstituteId();

        inTransaction(() -> {
            OnboardingStepInstance locked = lock(stepInstanceId);
            requireOpen(locked);
            requireReplaceable(locked, config, documentKey, staff);
            documentRepository.findByStepInstanceIdAndDocumentKeyAndStatusNot(
                    stepInstanceId, documentKey, OnboardingStepDocument.REPLACED).ifPresent(old -> {
                old.setStatus(OnboardingStepDocument.REPLACED);
                documentRepository.saveAndFlush(old);
            });
            OnboardingStepDocument doc = new OnboardingStepDocument();
            doc.setId(UUID.randomUUID().toString());
            doc.setInstituteId(instituteId);
            doc.setStepInstanceId(stepInstanceId);
            doc.setDocumentKey(documentKey);
            doc.setDocumentName(paper.getName());
            doc.setFiles(storedFiles);
            doc.setStatus(config.needsReview() ? OnboardingStepDocument.IN_REVIEW : OnboardingStepDocument.APPROVED);
            doc.setUploadedBy(actorUserId);
            doc.setUploadedByRole(actorRoleKey);
            doc.setUploadedAt(LocalDateTime.now());
            doc.setReadStatus(OnboardingStepDocument.READ_OFF);
            if (paper.isRead()) startReading(doc);
            documentRepository.save(doc);
            if (paper.isRead()) eventPublisher.publishEvent(new DocumentHandedIn(doc.getId()));
        });
    }

    public void review(String stepInstanceId, String documentId, boolean approve, String note,
                       String actorRoleKey, String actorUserId) {
        String cleanNote = StringUtils.hasText(note) ? note.trim() : null;
        if (!approve && cleanNote == null) {
            throw new InvalidRequestException("Say what needs fixing, so they know what to send again.");
        }
        String shownNote = cleanNote != null && cleanNote.length() > MAX_NOTE ? cleanNote.substring(0, MAX_NOTE) : cleanNote;
        inTransaction(() -> {
            OnboardingStepInstance si = lock(stepInstanceId);
            requireOpen(si);
            OnboardingStepDocument doc = document(stepInstanceId, documentId);
            if (OnboardingStepDocument.REPLACED.equals(doc.getStatus())) {
                throw new InvalidRequestException("A newer copy of this document was uploaded. Check that one.");
            }
            doc.setStatus(approve ? OnboardingStepDocument.APPROVED : OnboardingStepDocument.SENT_BACK);
            doc.setReviewNote(approve ? null : shownNote);
            doc.setReviewedBy(actorUserId);
            doc.setReviewedAt(LocalDateTime.now());
            documentRepository.saveAndFlush(doc);
            if (approve && nothingLeft(si)) {
                stepInstanceService.completeStep(stepInstanceId, Map.of(), actorRoleKey, actorUserId);
            }
        });
        if (!approve) tellSentBack(stepInstanceId, documentId, shownNote);
    }

    public void readAgain(String stepInstanceId, String documentId) {
        inTransaction(() -> {
            OnboardingStepInstance si = lock(stepInstanceId);
            OnboardingStepDocument doc = document(stepInstanceId, documentId);
            if (!config(si).paper(doc.getDocumentKey()).map(DocumentsStepConfig.Paper::isRead).orElse(false)) {
                throw new InvalidRequestException("This document is not set to be read automatically.");
            }
            if (OnboardingStepDocument.READING.equals(readStatus(doc))) return;
            startReading(doc);
            documentRepository.save(doc);
            eventPublisher.publishEvent(new DocumentHandedIn(doc.getId()));
        });
    }

    /** Passed through this service rather than handed out as a link, which would outlive the permission. */
    public OpenedFile open(String stepInstanceId, String documentId, int index, String actorUserId) {
        OnboardingStepDocument doc = document(stepInstanceId, documentId);
        List<StoredFile> files = files(doc);
        if (index < 0 || index >= files.size()) throw new ResourceNotFoundException("File not found");
        StoredFile file = files.get(index);
        log.info("onboarding.document_opened documentId={} file={} by={}", documentId, index, actorUserId);
        try {
            String url = mediaService.getFileUrlById(file.fileId());
            byte[] bytes = fileClient.getForObject(URI.create(url.trim().replace("\"", "")), byte[].class);
            if (bytes != null) return new OpenedFile(bytes, file.name(), file.type());
        } catch (Exception e) {
            log.error("onboarding.document_open_failed documentId={}: {}", documentId, e.getClass().getSimpleName());
        }
        throw new VacademyException("The file could not be opened. Please try again.");
    }

    List<StoredFile> files(OnboardingStepDocument doc) {
        try {
            return objectMapper.readValue(doc.getFiles(), new TypeReference<>() { });
        } catch (Exception e) {
            return List.of();
        }
    }

    static String readStatus(OnboardingStepDocument doc) {
        boolean lost = OnboardingStepDocument.READING.equals(doc.getReadStatus()) && (doc.getReadStartedAt() == null
                || doc.getReadStartedAt().isBefore(LocalDateTime.now().minusMinutes(READING_LOST_AFTER_MINUTES)));
        return lost ? OnboardingStepDocument.READ_FAILED : doc.getReadStatus();
    }

    private static void startReading(OnboardingStepDocument doc) {
        doc.setReadStatus(OnboardingStepDocument.READING);
        doc.setReadStartedAt(LocalDateTime.now());
        doc.setReadError(null);
        doc.setReadResult(null);
    }

    /** Optional papers do not hold the step open, but one waiting to be checked does. */
    private boolean nothingLeft(OnboardingStepInstance si) {
        Map<String, OnboardingStepDocument> handedIn = stepTypeHandler.live(si.getId());
        return DocumentsStepTypeHandler.waitingFor(config(si), handedIn).isEmpty()
                && handedIn.values().stream().noneMatch(d -> OnboardingStepDocument.IN_REVIEW.equals(d.getStatus()));
    }

    private void requireReplaceable(OnboardingStepInstance si, DocumentsStepConfig config, String key, boolean staff) {
        if (staff || !config.needsReview()) return;
        OnboardingStepDocument current = stepTypeHandler.live(si.getId()).get(key);
        if (current != null && OnboardingStepDocument.APPROVED.equals(current.getStatus())) {
            throw new InvalidRequestException("This document is already approved.");
        }
    }

    private String store(List<MultipartFile> files, List<String> types) {
        List<StoredFile> stored = new ArrayList<>();
        try {
            for (int i = 0; i < files.size(); i++) {
                MultipartFile file = files.get(i);
                FileDetailsDTO saved = mediaService.uploadPrivateFileV2(file);
                if (saved == null || !StringUtils.hasText(saved.getId())) {
                    throw new IllegalStateException("media service returned no file id");
                }
                stored.add(new StoredFile(saved.getId(), DocumentUploadRules.safeName(file.getOriginalFilename()),
                        types.get(i), file.getSize()));
            }
            return objectMapper.writeValueAsString(stored);
        } catch (Exception e) {
            log.error("onboarding.document_store_failed: {}", e.getMessage(), e);
            throw new VacademyException("The document could not be saved. Please try again.");
        }
    }

    private void tellSentBack(String stepInstanceId, String documentId, String note) {
        try {
            OnboardingStepDocument doc = document(stepInstanceId, documentId);
            OnboardingInstance instance = instance(stepInstance(stepInstanceId));
            boolean byFamily = OnboardingRoleKey.STUDENT.name().equals(doc.getUploadedByRole())
                    || OnboardingRoleKey.PARENT.name().equals(doc.getUploadedByRole());
            List<String> to = Stream.of(instance.getEffectiveSubjectUserId(), byFamily ? doc.getUploadedBy() : null)
                    .filter(StringUtils::hasText).distinct().toList();
            notificationService.createSystemAlertAnnouncement(doc.getInstituteId(), to,
                    "Please send this document again", doc.getDocumentName() + ": " + note,
                    "system", "Onboarding", OnboardingRoleKey.ADMIN.name(),
                    Map.of("priority", 3, "isDismissible", true, "showBadge", true, "isActive", true));
        } catch (Exception e) {
            log.warn("onboarding.document_sent_back_alert_failed documentId={}: {}", documentId, e.getMessage());
        }
    }

    private OnboardingDocumentsDTO.HandIn handIn(OnboardingStepDocument doc, boolean staff) {
        if (doc == null) return null;
        return OnboardingDocumentsDTO.HandIn.builder()
                .id(doc.getId())
                .status(doc.getStatus())
                .uploadedAt(Date.from(doc.getUploadedAt().atZone(ZoneId.systemDefault()).toInstant()))
                .reviewNote(doc.getReviewNote())
                .files(files(doc).stream().map(f -> OnboardingDocumentsDTO.StoredFile.builder()
                        .name(f.name()).type(f.type()).size(f.size()).build()).toList())
                .readStatus(staff ? readStatus(doc) : null)
                .readError(staff ? doc.getReadError() : null)
                .reading(staff ? reading(doc) : null)
                .build();
    }

    private DocumentReading reading(OnboardingStepDocument doc) {
        if (!StringUtils.hasText(doc.getReadResult())) return null;
        try {
            return objectMapper.readValue(doc.getReadResult(), DocumentReading.class);
        } catch (Exception e) {
            return null;
        }
    }

    private OnboardingStepDocument document(String stepInstanceId, String documentId) {
        return documentRepository.findById(documentId)
                .filter(d -> d.getStepInstanceId().equals(stepInstanceId))
                .orElseThrow(() -> new ResourceNotFoundException("Document not found"));
    }

    private DocumentsStepConfig config(OnboardingStepInstance si) {
        OnboardingStep step = stepRepository.findById(si.getStepId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding step not found"));
        if (!OnboardingStepTypeEnum.DOCUMENTS.name().equalsIgnoreCase(step.getStepType())) {
            throw new InvalidRequestException("This step does not collect documents.");
        }
        return DocumentsStepConfig.of(step);
    }

    private OnboardingStepInstance stepInstance(String id) {
        return stepInstanceRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding step not found"));
    }

    private OnboardingStepInstance lock(String id) {
        return stepInstanceRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding step not found"));
    }

    private OnboardingInstance instance(OnboardingStepInstance si) {
        return instanceRepository.findById(si.getOnboardingInstanceId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboarding not found"));
    }

    private static boolean isOpen(OnboardingStepInstance si) {
        return OnboardingStepInstanceStatus.IN_PROGRESS.name().equals(si.getStatus());
    }

    private static void requireOpen(OnboardingStepInstance si) {
        if (!isOpen(si)) throw new InvalidRequestException("This step is not open, so its documents cannot be changed.");
    }

    private void inTransaction(Runnable work) {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> work.run());
    }

    private static RestTemplate fileClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(30_000);
        return new RestTemplate(factory);
    }
}
