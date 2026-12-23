package vacademy.io.assessment_service.features.assessment.service;

import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfReader;
import com.itextpdf.kernel.pdf.canvas.parser.PdfTextExtractor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.repository.AssessmentRepository;
import vacademy.io.assessment_service.features.assessment.repository.StudentAttemptRepository;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportOptions;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;
import vacademy.io.assessment_service.features.client.AdminCoreServiceClient;
import vacademy.io.assessment_service.features.learner_assessment.dto.ReportClassContext;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.EXPLAINED;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.QUESTION;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.RIGHT;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.SHARES;
import static vacademy.io.assessment_service.features.assessment.service.OlderReportSample.YOURS;

/**
 * The normal report PDF with and without the caller's report options, in the newer layout and in
 * the older one that takes over when the newer one fails. Without them the PDF is what it is for
 * every other caller: the newer layout reads the options, the older one prints everything.
 */
class ReportPdfRenderServiceOptionsTest {

    private static final ReportOptions NO_ANSWERS = new ReportOptions(true, true, false, false);

    private final StudentReportHtmlV2Builder newer = mock(StudentReportHtmlV2Builder.class);
    private final ReportProfileService profiles = mock(ReportProfileService.class);
    private final ReportPdfRenderService service = new ReportPdfRenderService();
    private final ReportClassContext context = ReportClassContext.builder().assessmentId("as-1").instituteId("inst-a")
            .assessmentName("Unit Test 3").optionDistribution(OlderReportSample.optionDistribution()).build();

    @BeforeEach
    void setUp() {
        AssessmentRepository assessments = mock(AssessmentRepository.class);
        when(assessments.findById(anyString())).thenReturn(Optional.empty());
        ReflectionTestUtils.setField(service, "htmlBuilderService", OlderReportSample.builder());
        ReflectionTestUtils.setField(service, "studentReportHtmlV2Builder", newer);
        ReflectionTestUtils.setField(service, "reportProfileService", profiles);
        ReflectionTestUtils.setField(service, "studentReportAnalyticsService", mock(StudentReportAnalyticsService.class));
        ReflectionTestUtils.setField(service, "assessmentRepository", assessments);
        ReflectionTestUtils.setField(service, "studentAttemptRepository", mock(StudentAttemptRepository.class));
        ReflectionTestUtils.setField(service, "adminCoreServiceClient", mock(AdminCoreServiceClient.class));
        ReflectionTestUtils.setField(service, "reportV2Enabled", true);
        when(profiles.reportOptions("as-1", "inst-a")).thenReturn(NO_ANSWERS);
    }

    private static String text(byte[] pdf) throws IOException {
        StringBuilder text = new StringBuilder();
        try (PdfDocument document = new PdfDocument(new PdfReader(new ByteArrayInputStream(pdf)))) {
            for (int i = 1; i <= document.getNumberOfPages(); i++) {
                text.append(PdfTextExtractor.getTextFromPage(document.getPage(i))).append('\n');
            }
        }
        return text.toString();
    }

    @Test
    void theOlderLayoutFollowsTheOptionsItIsGiven() throws Exception {
        when(newer.build(any())).thenThrow(new IllegalStateException("cannot be laid out"));

        // Every other caller: everything is printed.
        assertThat(text(service.render(OlderReportSample.detail(), null, context)))
                .contains(QUESTION, YOURS, RIGHT, EXPLAINED, SHARES);
        assertThat(text(service.render(OlderReportSample.detail(), null, context, null)))
                .contains(QUESTION, YOURS, RIGHT, EXPLAINED, SHARES);
        // The learner's download with its options.
        assertThat(text(service.renderWithOptions(OlderReportSample.detail(), null, context, NO_ANSWERS)))
                .contains(QUESTION, YOURS).doesNotContain(RIGHT, EXPLAINED, SHARES);
        assertThat(text(service.renderWithOptions(OlderReportSample.detail(), null, context, ReportOptions.HELD)))
                .contains("Unit Test 3").doesNotContain(QUESTION, YOURS, RIGHT, EXPLAINED, SHARES);
        assertThat(text(service.renderWithOptions(OlderReportSample.detail(), null, context, ReportOptions.ALL)))
                .contains(QUESTION, YOURS, RIGHT, EXPLAINED, SHARES);
    }

    @Test
    void theOlderLayoutFollowsTheOptionsAlsoWhenTheNewerOneIsSwitchedOff() throws Exception {
        ReflectionTestUtils.setField(service, "reportV2Enabled", false);
        assertThat(text(service.render(OlderReportSample.detail(), null, context))).contains(RIGHT, EXPLAINED, SHARES);
        assertThat(text(service.renderWithOptions(OlderReportSample.detail(), null, context, NO_ANSWERS)))
                .contains(QUESTION).doesNotContain(RIGHT, EXPLAINED, SHARES);
        verify(newer, never()).build(any());
    }

    @Test
    void theNewerLayoutTakesTheOptionsGivenAndReadsThemOtherwise() {
        when(newer.build(any())).thenReturn("<html><body><p>report</p></body></html>");
        ArgumentCaptor<StudentReportHtmlV2Builder.Input> made = ArgumentCaptor.forClass(StudentReportHtmlV2Builder.Input.class);

        service.renderWithOptions(OlderReportSample.detail(), null, context, new ReportOptions(false, true, true, false));
        verify(profiles, never()).reportOptions(anyString(), anyString());

        service.render(OlderReportSample.detail(), null, context);
        verify(profiles, times(1)).reportOptions("as-1", "inst-a");
        verify(newer, times(2)).build(made.capture());
        assertThat(made.getAllValues()).extracting(StudentReportHtmlV2Builder.Input::isHideQuestionWise,
                        StudentReportHtmlV2Builder.Input::isHideYourAnswer, StudentReportHtmlV2Builder.Input::isHideCorrectAnswer,
                        StudentReportHtmlV2Builder.Input::isHideExplanation)
                .containsExactly(org.assertj.core.api.Assertions.tuple(true, false, false, true),
                        org.assertj.core.api.Assertions.tuple(false, false, true, true));
    }

    @Test
    void aContextWithoutAnInstituteStillFollowsTheOptionsGiven() {
        when(newer.build(any())).thenReturn("<html><body><p>report</p></body></html>");
        ArgumentCaptor<StudentReportHtmlV2Builder.Input> made = ArgumentCaptor.forClass(StudentReportHtmlV2Builder.Input.class);
        ReportClassContext noInstitute = ReportClassContext.builder().assessmentId("as-1").assessmentName("Unit Test 3").build();
        service.render(OlderReportSample.detail(), null, noInstitute);
        service.renderWithOptions(OlderReportSample.detail(), null, noInstitute, ReportOptions.HELD);
        verify(newer, times(2)).build(made.capture());
        assertThat(made.getAllValues()).extracting(StudentReportHtmlV2Builder.Input::isHideCorrectAnswer)
                .isEqualTo(List.of(false, true));
    }
}
