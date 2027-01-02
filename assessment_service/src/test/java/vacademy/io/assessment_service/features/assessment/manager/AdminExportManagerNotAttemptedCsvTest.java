package vacademy.io.assessment_service.features.assessment.manager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import vacademy.io.assessment_service.features.assessment.dto.AssessmentUserFilter;
import vacademy.io.assessment_service.features.assessment.dto.batch_pending.EnrolledLearnerDto;
import vacademy.io.assessment_service.features.assessment.dto.export.ExportProfileColumn;
import vacademy.io.assessment_service.features.assessment.dto.export.ResultExportColumnsDto;
import vacademy.io.assessment_service.features.assessment.enums.UserRegistrationSources;
import vacademy.io.assessment_service.features.assessment.dto.ParticipantsDetailsDto;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentInstituteMappingRepository;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentUserRegistrationRepository;
import vacademy.io.assessment_service.features.assessment.service.batch_pending.NotAttemptedLearnerService;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The "not attempted" CSV — the sheet an admin uses to chase learners who never sat the
 * test, so the contact columns are the whole point of it.
 */
class AdminExportManagerNotAttemptedCsvTest {

    private static final String ASSESSMENT_ID = "assessment-1";
    private static final String INSTITUTE_ID = "institute-1";
    private static final String HEADER = "Name,Email,Phone Number,Username,Batch";

    private AdminExportManager manager;
    private NotAttemptedLearnerService notAttemptedLearnerService;
    private AdminCoreServiceClient adminCoreServiceClient;

    @BeforeEach
    void setUp() {
        manager = new AdminExportManager();
        notAttemptedLearnerService = mock(NotAttemptedLearnerService.class);
        adminCoreServiceClient = mock(AdminCoreServiceClient.class);
        AssessmentInstituteMappingRepository instituteMappingRepository =
                mock(AssessmentInstituteMappingRepository.class);

        manager.notAttemptedLearnerService = notAttemptedLearnerService;
        manager.adminCoreServiceClient = adminCoreServiceClient;
        manager.assessmentInstituteMappingRepository = instituteMappingRepository;
        registrationRepository = mock(AssessmentUserRegistrationRepository.class);
        manager.assessmentUserRegistrationRepository = registrationRepository;
    }

    private AssessmentUserRegistrationRepository registrationRepository;

    @Test
    void pendingOnTheIndividualTabIsThePreRegisteredListWithTickedProfileColumns() {
        ParticipantsDetailsDto pending = mock(ParticipantsDetailsDto.class);
        when(pending.getStudentName()).thenReturn("Riya Das");
        when(pending.getUserEmail()).thenReturn("riya@example.com");
        when(pending.getPhoneNumber()).thenReturn("+917777777777");
        when(pending.getUsername()).thenReturn("riya01");
        when(pending.getUserId()).thenReturn("u9");
        when(registrationRepository.findUserRegistrationWithFilterAdminPreRegistrationAndPendingExport(
                eq(ASSESSMENT_ID), eq(INSTITUTE_ID), any(), eq("ADMIN_PRE_REGISTRATION")))
                .thenReturn(List.of(pending));
        when(adminCoreServiceClient.getLearnerExportFields(eq(INSTITUTE_ID), eq(List.of("u9")),
                eq(List.of("CITY")), eq(List.of())))
                .thenReturn(new AdminCoreServiceClient.LearnerExportFields(
                        Map.of("u9", Map.of("CITY", "Pune")), Map.of()));

        AssessmentUserFilter filter = new AssessmentUserFilter();
        filter.setAttemptType(List.of("PENDING"));
        filter.setRegistrationSource(UserRegistrationSources.ADMIN_PRE_REGISTRATION.name());
        filter.setSystemFieldColumns(List.of(new ExportProfileColumn("CITY", "City")));

        String[] lines = exportLines(filter);

        assertThat(lines[0]).isEqualTo(HEADER + ",City");
        assertThat(lines[1]).isEqualTo("Riya Das,riya@example.com,+917777777777,riya01,,Pune");
    }

    /** The filter the Pending tab sends: batch source, PENDING attempt type. */
    private static AssessmentUserFilter pendingBatchFilter() {
        AssessmentUserFilter filter = new AssessmentUserFilter();
        filter.setAttemptType(List.of("PENDING"));
        filter.setRegistrationSource(UserRegistrationSources.BATCH_PREVIEW_REGISTRATION.name());
        return filter;
    }

    private String[] exportLines(AssessmentUserFilter filter) {
        ResponseEntity<byte[]> response =
                manager.getRegisteredCsvExport(null, INSTITUTE_ID, ASSESSMENT_ID, filter);
        assertThat(response.getBody()).isNotNull();
        return new String(response.getBody(), StandardCharsets.UTF_8).split("\n");
    }

    @Test
    void carriesTheContactDetailsNeededToChaseALearner() {
        when(notAttemptedLearnerService.findNotAttempted(eq(ASSESSMENT_ID), eq(INSTITUTE_ID), any()))
                .thenReturn(List.of(new EnrolledLearnerDto(
                        "u1", "Aadya Saxena", "batch-1", "aadya@example.com", "+919999999999", "aadya01")));
        when(adminCoreServiceClient.getBatchNames(anyList())).thenReturn(Map.of("batch-1", "Class 10 A"));

        String[] lines = exportLines(pendingBatchFilter());

        assertThat(lines[0]).isEqualTo(HEADER);
        assertThat(lines[1]).isEqualTo("Aadya Saxena,aadya@example.com,+919999999999,aadya01,Class 10 A");
    }

    @Test
    void addsTheTickedProfileColumnsSoAParentCanBeReached() {
        when(notAttemptedLearnerService.findNotAttempted(eq(ASSESSMENT_ID), eq(INSTITUTE_ID), any()))
                .thenReturn(List.of(new EnrolledLearnerDto(
                        "u1", "Aadya Saxena", "batch-1", "aadya@example.com", "+919999999999", "aadya01")));
        when(adminCoreServiceClient.getBatchNames(anyList())).thenReturn(Map.of("batch-1", "Class 10 A"));
        when(adminCoreServiceClient.getLearnerExportFields(eq(INSTITUTE_ID), eq(List.of("u1")),
                eq(List.of("PARENTS_MOBILE_NUMBER")), eq(List.of("cf-roll"))))
                .thenReturn(new AdminCoreServiceClient.LearnerExportFields(
                        Map.of("u1", Map.of("PARENTS_MOBILE_NUMBER", "+918888888888")),
                        Map.of("u1", Map.of("cf-roll", "42"))));

        AssessmentUserFilter filter = pendingBatchFilter();
        filter.setSystemFieldColumns(List.of(new ExportProfileColumn("PARENTS_MOBILE_NUMBER", "Parent Mobile")));
        filter.setLearnerCustomFieldColumns(List.of(new ExportProfileColumn("cf-roll", "Roll No")));

        String[] lines = exportLines(filter);

        assertThat(lines[0]).isEqualTo(HEADER + ",Parent Mobile,Roll No");
        assertThat(lines[1]).isEqualTo(
                "Aadya Saxena,aadya@example.com,+919999999999,aadya01,Class 10 A,+918888888888,42");
    }

    @Test
    void omitsMarksAndRankBecauseTheseLearnersNeverStarted() {
        when(notAttemptedLearnerService.findNotAttempted(eq(ASSESSMENT_ID), eq(INSTITUTE_ID), any()))
                .thenReturn(List.of());
        when(adminCoreServiceClient.getBatchNames(anyList())).thenReturn(Map.of());

        // A zero in a Marks column would read as "sat the test and scored nothing".
        assertThat(exportLines(pendingBatchFilter())[0])
                .doesNotContain("Marks Obtained")
                .doesNotContain("Rank")
                .doesNotContain("Percentage");
    }

    @Test
    void stillReturnsTheHeaderWhenEveryoneAttempted() {
        when(notAttemptedLearnerService.findNotAttempted(eq(ASSESSMENT_ID), eq(INSTITUTE_ID), any()))
                .thenReturn(List.of());
        when(adminCoreServiceClient.getBatchNames(anyList())).thenReturn(Map.of());

        // Headers alone say "nobody is pending"; an empty file looks like a failed export.
        String[] lines = exportLines(pendingBatchFilter());

        assertThat(lines).hasSize(1);
        assertThat(lines[0]).isEqualTo(HEADER);
    }

    @Test
    void rendersMissingContactDetailsAsEmptyCellsRatherThanDroppingTheLearner() {
        // A learner imported without an email or phone still has to appear — they are
        // precisely the one the admin needs to notice they cannot reach.
        when(notAttemptedLearnerService.findNotAttempted(eq(ASSESSMENT_ID), eq(INSTITUTE_ID), any()))
                .thenReturn(List.of(new EnrolledLearnerDto("u1", "Aadya Saxena", null)));
        when(adminCoreServiceClient.getBatchNames(anyList())).thenReturn(Map.of());

        String[] lines = exportLines(pendingBatchFilter());

        assertThat(lines).hasSize(2);
        assertThat(lines[1]).isEqualTo("Aadya Saxena,,,,");
    }

    @Test
    void fallsBackToTheBatchIdWhenItsNameCannotBeResolved() {
        // admin_core unreachable returns an empty map; an id beats a blank cell.
        when(notAttemptedLearnerService.findNotAttempted(eq(ASSESSMENT_ID), eq(INSTITUTE_ID), any()))
                .thenReturn(List.of(new EnrolledLearnerDto("u1", "Aadya Saxena", "batch-1")));
        when(adminCoreServiceClient.getBatchNames(anyList())).thenReturn(Map.of());

        assertThat(exportLines(pendingBatchFilter())[1]).endsWith(",batch-1");
    }

    @Test
    void escapesACommaInALearnerNameSoTheRowKeepsItsColumns() {
        when(notAttemptedLearnerService.findNotAttempted(eq(ASSESSMENT_ID), eq(INSTITUTE_ID), any()))
                .thenReturn(List.of(new EnrolledLearnerDto(
                        "u1", "Saxena, Aadya", "batch-1", "a@b.c", "+91", "aadya01")));
        when(adminCoreServiceClient.getBatchNames(anyList())).thenReturn(Map.of("batch-1", "Class 10, A"));

        String[] lines = exportLines(pendingBatchFilter());

        assertThat(lines[1]).isEqualTo("\"Saxena, Aadya\",a@b.c,+91,aadya01,\"Class 10, A\"");
    }

    @Test
    void theColumnPickerOffersTheContactColumnsAndNoRegistrationFields() {
        ResultExportColumnsDto columns =
                manager.getResultExportColumns(null, INSTITUTE_ID, ASSESSMENT_ID, true).getBody();

        assertThat(columns).isNotNull();
        assertThat(columns.getBaseColumns())
                .containsExactly("Name", "Email", "Phone Number", "Username", "Batch");
        // A never-attempted learner has no registration row, so every form answer would be
        // blank — offering them would be a tick-list of empty columns.
        assertThat(columns.getCustomFields()).isEmpty();
    }
}
