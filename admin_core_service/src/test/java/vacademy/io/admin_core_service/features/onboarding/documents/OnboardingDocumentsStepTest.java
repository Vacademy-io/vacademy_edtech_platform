package vacademy.io.admin_core_service.features.onboarding.documents;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.multipart.MultipartFile;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingInstance;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStep;
import vacademy.io.admin_core_service.features.onboarding.entity.OnboardingStepInstance;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepInstanceRepository;
import vacademy.io.admin_core_service.features.onboarding.repository.OnboardingStepRepository;
import vacademy.io.admin_core_service.features.onboarding.service.OnboardingStepInstanceService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.InvalidRequestException;
import vacademy.io.common.exceptions.ResourceNotFoundException;
import vacademy.io.common.media.dto.FileDetailsDTO;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OnboardingDocumentsStepTest {

    static final byte[] PDF = "%PDF-1.7 body of the file".getBytes();

    @Mock OnboardingStepDocumentRepository documentRepository;
    @Mock OnboardingStepInstanceRepository stepInstanceRepository;
    @Mock OnboardingInstanceRepository instanceRepository;
    @Mock OnboardingStepRepository stepRepository;
    @Mock OnboardingStepInstanceService stepInstanceService;
    @Mock MediaService mediaService;
    @Mock NotificationService notificationService;
    @Mock ApplicationEventPublisher eventPublisher;
    @Mock PlatformTransactionManager transactionManager;
    @Mock DocumentReadClient readClient;
    @Mock AuthService authService;

    DocumentsStepTypeHandler handler;
    OnboardingDocumentsService service;
    DocumentReader reader;
    final Map<String, OnboardingStepDocument> rows = new LinkedHashMap<>();
    final OnboardingStep step = OnboardingStep.builder().id("s").stepType("DOCUMENTS").stepTypeConfig("""
            {"documents":[
              {"key":"id","name":"ID card","required":true,"details":[
                 {"key":"n","label":"Name","compare_with":"NAME"},
                 {"key":"no","label":"Number","last_four_only":true}]},
              {"key":"photo","name":"Photo","required":true},
              {"key":"tc","name":"Transfer certificate","required":false}]}
            """).build();
    final OnboardingStepInstance si = OnboardingStepInstance.builder().id("si").stepId("s")
            .onboardingInstanceId("oi").status("IN_PROGRESS").build();

    @BeforeEach
    void setUp() throws Exception {
        handler = new DocumentsStepTypeHandler(documentRepository);
        service = new OnboardingDocumentsService(documentRepository, stepInstanceRepository, instanceRepository,
                stepRepository, stepInstanceService, handler, mediaService, notificationService, eventPublisher,
                transactionManager);
        reader = new DocumentReader(documentRepository, stepInstanceRepository, instanceRepository, stepRepository,
                service, readClient, authService, transactionManager);
        when(stepInstanceRepository.findById("si")).thenReturn(Optional.of(si));
        when(stepInstanceRepository.findByIdForUpdate("si")).thenReturn(Optional.of(si));
        when(stepRepository.findById("s")).thenReturn(Optional.of(step));
        when(instanceRepository.findById("oi")).thenReturn(Optional.of(
                OnboardingInstance.builder().id("oi").instituteId("inst").subjectUserId("child").build()));
        when(documentRepository.save(any())).thenAnswer(i -> put(i.getArgument(0)));
        when(documentRepository.saveAndFlush(any())).thenAnswer(i -> put(i.getArgument(0)));
        when(documentRepository.findById(anyString())).thenAnswer(i -> Optional.ofNullable(rows.get(i.<String>getArgument(0))));
        when(documentRepository.findByStepInstanceIdAndStatusNot("si", "REPLACED")).thenAnswer(i -> rows.values().stream()
                .filter(d -> !"REPLACED".equals(d.getStatus())).toList());
        when(documentRepository.findByStepInstanceIdAndDocumentKeyAndStatusNot(eq("si"), anyString(), eq("REPLACED")))
                .thenAnswer(i -> rows.values().stream().filter(d -> !"REPLACED".equals(d.getStatus())
                        && d.getDocumentKey().equals(i.getArgument(1))).findFirst());
        FileDetailsDTO stored = new FileDetailsDTO();
        stored.setId("file-1");
        when(mediaService.uploadPrivateFileV2(any())).thenReturn(stored);
    }

    private OnboardingStepDocument put(OnboardingStepDocument d) {
        rows.put(d.getId(), d);
        return d;
    }

    private static List<MultipartFile> pdf() {
        return List.of(new MockMultipartFile("files", "a.pdf", "application/pdf", PDF));
    }

    private OnboardingStepDocument handIn(String key) {
        service.handIn("si", key, pdf(), false, "PARENT", "mum");
        return live(key);
    }

    private OnboardingStepDocument live(String key) {
        return rows.values().stream().filter(d -> d.getDocumentKey().equals(key) && !"REPLACED".equals(d.getStatus()))
                .findFirst().orElseThrow();
    }

    @Test
    void theLearnerIsNeededUntilEveryRequiredPaperIsInAndAgainWhenOneComesBack() {
        assertThat(handler.awaitsLearner(si, step)).isTrue();
        handIn("id");
        assertThat(handler.awaitsLearner(si, step)).isTrue();
        OnboardingStepDocument photo = handIn("photo");
        assertThat(handler.awaitsLearner(si, step)).isFalse();

        service.review("si", photo.getId(), false, "Too dark", "ADMIN", "staff");
        assertThat(handler.awaitsLearner(si, step)).isTrue();
        verify(notificationService).createSystemAlertAnnouncement(eq("inst"), eq(List.of("child", "mum")), anyString(),
                eq("Photo: Too dark"), any(), any(), any(), any());
    }

    @Test
    void approvingTheLastPaperFinishesTheStep() {
        OnboardingStepDocument id = handIn("id");
        OnboardingStepDocument photo = handIn("photo");
        OnboardingStepDocument tc = handIn("tc");
        service.review("si", id.getId(), true, null, "ADMIN", "staff");
        service.review("si", photo.getId(), true, null, "ADMIN", "staff");
        // An optional paper that was handed in still has to be looked at.
        verify(stepInstanceService, never()).completeStep(any(), any(), any(), any());
        service.review("si", tc.getId(), true, null, "ADMIN", "staff");
        verify(stepInstanceService).completeStep("si", Map.of(), "ADMIN", "staff");
    }

    @Test
    void itCannotBeCompletedWhileSomethingIsMissing() {
        handIn("id");
        assertThatThrownBy(() -> handler.onSubmit(si, step, Map.of(), "ADMIN", "u", true))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("ID card, Photo");
    }

    @Test
    void withoutReviewHandingInIsEnough() {
        step.setStepTypeConfig("{\"review_required\":false,\"documents\":[{\"key\":\"id\",\"name\":\"ID\"}]}");
        assertThatThrownBy(() -> handler.onSubmit(si, step, Map.of(), "STUDENT", "u", true))
                .isInstanceOf(InvalidRequestException.class);
        handIn("id");
        assertThat(handler.onSubmit(si, step, Map.of(), "STUDENT", "u", true).name()).isEqualTo("COMPLETED");
    }

    @Test
    void aNewCopyReplacesTheOldOneButAnApprovedPaperIsFixedForFamilies() {
        OnboardingStepDocument first = handIn("photo");
        OnboardingStepDocument second = handIn("photo");
        assertThat(first.getStatus()).isEqualTo("REPLACED");
        assertThatThrownBy(() -> service.review("si", first.getId(), true, null, "ADMIN", "staff"))
                .isInstanceOf(InvalidRequestException.class);
        service.review("si", second.getId(), true, null, "ADMIN", "staff");
        assertThatThrownBy(() -> handIn("photo")).isInstanceOf(InvalidRequestException.class);
        service.handIn("si", "photo", pdf(), true, "ADMIN", "staff");
        assertThat(live("photo").getStatus()).isEqualTo("IN_REVIEW");
    }

    @Test
    void onlyRealPdfsAndPhotosAreTaken() throws Exception {
        MultipartFile fake = new MockMultipartFile("files", "x.pdf", "application/pdf", "<html><script>".getBytes());
        assertThatThrownBy(() -> service.handIn("si", "id", List.of(fake), false, "PARENT", "mum"))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.handIn("si", "other", pdf(), false, "PARENT", "mum"))
                .isInstanceOf(InvalidRequestException.class);
        si.setStatus("COMPLETED");
        assertThatThrownBy(() -> handIn("id")).isInstanceOf(InvalidRequestException.class);
        verify(mediaService, never()).uploadPrivateFileV2(any());
    }

    @Test
    void aPaperIsOnlyReachedThroughItsOwnStep() {
        OnboardingStepDocument id = handIn("id");
        when(stepInstanceRepository.findById("other")).thenReturn(Optional.of(si));
        assertThatThrownBy(() -> service.open("other", id.getId(), 0, "u")).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.open("si", id.getId(), 5, "u")).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void whatWasReadIsComparedMaskedAndShownToStaffOnly() throws Exception {
        OnboardingStepDocument id = handIn("id");
        verify(eventPublisher).publishEvent(new DocumentHandedIn(id.getId()));
        UserDTO child = new UserDTO();
        child.setFullName("Asha Rao");
        when(authService.getUsersFromAuthServiceByUserIds(anyList())).thenReturn(List.of(child));
        JsonNode answer = new ObjectMapper().readTree("""
                {"looks_right":true,"clear":true,"values":{"n":"Meera Shah","no":"1234 5678 9012"}}""");
        when(readClient.read(any())).thenReturn(answer);

        reader.on(new DocumentHandedIn(id.getId()));

        OnboardingDocumentsDTO.HandIn staff = service.view("si", true, true).getDocuments().get(0).getHandIn();
        assertThat(staff.getReadStatus()).isEqualTo("READ");
        assertThat(staff.getReading().getValues().get(0).getMatch()).isEqualTo("DIFFERENT");
        assertThat(staff.getReading().getValues().get(0).getOnProfile()).isEqualTo("Asha Rao");
        assertThat(staff.getReading().getValues().get(1).getValue()).isEqualTo("••••9012");
        assertThat(id.getReadResult()).doesNotContain("1234");
        OnboardingDocumentsDTO.HandIn family = service.view("si", true, false).getDocuments().get(0).getHandIn();
        assertThat(family.getReading()).isNull();
        assertThat(family.getReadStatus()).isNull();
    }

    @Test
    void aFailedReadingLeavesThePaperReadyToCheck() {
        OnboardingStepDocument id = handIn("id");
        when(readClient.read(any())).thenThrow(new RuntimeException("down"));
        reader.on(new DocumentHandedIn(id.getId()));
        assertThat(id.getReadStatus()).isEqualTo("FAILED");
        assertThat(id.getStatus()).isEqualTo("IN_REVIEW");
        service.review("si", id.getId(), true, null, "ADMIN", "staff");
        assertThat(id.getStatus()).isEqualTo("APPROVED");
    }

    @Test
    void aReadingLostInARestartCanBeStartedAgain() {
        OnboardingStepDocument id = handIn("id");
        id.setReadStartedAt(LocalDateTime.now().minusMinutes(10));
        assertThat(OnboardingDocumentsService.readStatus(id)).isEqualTo("FAILED");
        service.readAgain("si", id.getId());
        assertThat(OnboardingDocumentsService.readStatus(id)).isEqualTo("READING");
    }

    @Test
    void namesAreComparedLeniently() {
        assertThat(DocumentChecks.sameName("RAO ASHA", "Asha Rao")).isTrue();
        assertThat(DocumentChecks.sameName("A. Rao", "Asha Rao")).isTrue();
        assertThat(DocumentChecks.sameName("Asha Kumari Rao", "Asha Rao")).isTrue();
        assertThat(DocumentChecks.sameName("José Núñez", "Jose Nunez")).isTrue();
        assertThat(DocumentChecks.sameName("Meera Rao", "Asha Rao")).isFalse();
        assertThat(DocumentChecks.sameName("आशा राव", "Asha Rao")).isNull();
        assertThat(DocumentChecks.samePhone("+91 98765 43210", "9876543210")).isTrue();
        assertThat(DocumentChecks.samePhone("9876543211", "919876543210")).isFalse();
    }

    @Test
    void aBirthdayTypedInIndiaMatchesThePrintedOne() {
        DocumentsStepConfig.Detail dob = new DocumentsStepConfig.Detail();
        dob.setCompareWith(DocumentsStepConfig.CompareWith.DATE_OF_BIRTH);
        UserDTO person = new UserDTO();
        person.setDateOfBirth(Date.from(Instant.parse("2010-03-31T18:30:00Z"))); // midnight 1 April in India
        assertThat(DocumentChecks.compare(dob, "2010-04-01", person).getMatch()).isEqualTo("SAME");
        assertThat(DocumentChecks.compare(dob, "2010-04-02", person).getMatch()).isEqualTo("DIFFERENT");
        assertThat(DocumentChecks.compare(dob, "1 April", person).getMatch()).isNull();
    }

    @Test
    void configNeedsDocumentsWithDistinctKeys() {
        assertThatThrownBy(() -> DocumentsStepConfig.requireValid(Map.of())).isInstanceOf(InvalidRequestException.class);
        Map<String, Object> doc = Map.of("key", "a", "name", "ID");
        DocumentsStepConfig.requireValid(Map.of("documents", List.of(doc)));
        assertThatThrownBy(() -> DocumentsStepConfig.requireValid(Map.of("documents", List.of(doc, doc))))
                .isInstanceOf(InvalidRequestException.class);
    }
}
