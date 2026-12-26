package vacademy.io.assessment_service.features.learner_assessment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfReader;
import com.itextpdf.kernel.pdf.canvas.parser.PdfTextExtractor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.assessment_service.features.assessment.service.AiReportChartGenerator;
import vacademy.io.assessment_service.features.assessment.service.AiReportHtmlBuilder;
import vacademy.io.assessment_service.features.assessment.service.HtmlBuilderService;
import vacademy.io.assessment_service.features.assessment.service.OlderReportSample;
import vacademy.io.assessment_service.features.assessment.service.ReportBrandingHelper;
import vacademy.io.assessment_service.features.assessment.service.ReportPdfRenderService;
import vacademy.io.assessment_service.features.assessment.service.StudentReportAnalyticsService;
import vacademy.io.assessment_service.features.assessment.service.StudentReportHtmlV2Builder;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportDataService;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportFonts;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportHtmlBuilderV2;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportPdfService;
import vacademy.io.assessment_service.features.assessment.service.aireport.AiReportSample;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportComposer;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportProfileService;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportSettingsRows;
import vacademy.io.assessment_service.features.assessment.service.aireport.ReportSettingsRows.Read;
import vacademy.io.assessment_service.features.learner_assessment.controller.LearnerReportController;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static vacademy.io.assessment_service.features.learner_assessment.service.LearnerReportSettingsRoutesTest.Part.CARDS;
import static vacademy.io.assessment_service.features.learner_assessment.service.LearnerReportSettingsRoutesTest.Part.EXPLAINED;
import static vacademy.io.assessment_service.features.learner_assessment.service.LearnerReportSettingsRoutesTest.Part.QUESTION;
import static vacademy.io.assessment_service.features.learner_assessment.service.LearnerReportSettingsRoutesTest.Part.RIGHT;
import static vacademy.io.assessment_service.features.learner_assessment.service.LearnerReportSettingsRoutesTest.Part.SHARES;
import static vacademy.io.assessment_service.features.learner_assessment.service.LearnerReportSettingsRoutesTest.Part.YOURS;

/**
 * What a learner reads about each question, over the real report settings, report builders and
 * layouts: the stored settings are behind a stub that, like the database, refuses a text with a
 * zero byte, and any one of whose reads can fail. Off and in log mode a setting that cannot be
 * read hides nothing, as today; in enforce mode it hides.
 */
class LearnerReportSettingsRoutesTest extends LearnerReportRoutesSupport {

    /** What can be told about a question, with the texts it is known by in the samples. */
    enum Part {
        QUESTION(OlderReportSample.QUESTION, "Sample question", "Lens formula sign"),
        YOURS(OlderReportSample.YOURS, "opt-picked", "Option A", "+10 cm"),
        RIGHT(OlderReportSample.RIGHT, "opt-right", "Option B", "-10 cm"),
        EXPLAINED(OlderReportSample.EXPLAINED, "doubles the angle"),
        CARDS("1/f = 1/v"),
        SHARES(OlderReportSample.SHARES, "\"o-1\"");

        private final List<String> texts;

        Part(String... texts) {
            this.texts = List.of(texts);
        }

        private static Set<Part> in(String answer) {
            Set<Part> found = EnumSet.noneOf(Part.class);
            for (Part part : values()) {
                if (part.texts.stream().anyMatch(answer::contains)) {
                    found.add(part);
                }
            }
            return found;
        }
    }

    /**
     * A report as a route gives it. {@code whole}: what it tells when nothing is hidden;
     * {@code olderLayout}: made by the layout that takes over when the newer one fails.
     */
    private enum View {
        IN_THE_APP(DETAIL, false, EnumSet.of(QUESTION, YOURS, RIGHT, EXPLAINED)),
        AI_ON_SCREEN(AI_DATA, false, EnumSet.of(QUESTION, YOURS, RIGHT, EXPLAINED, CARDS)),
        AI_AS_A_PAGE(AI_HTML, false, EnumSet.of(QUESTION, YOURS, RIGHT, EXPLAINED, CARDS)),
        AI_DOWNLOAD(AI_PDF, false, EnumSet.of(QUESTION, YOURS, RIGHT, EXPLAINED, CARDS)),
        AI_DOWNLOAD_OLDER(AI_PDF, true, EnumSet.of(QUESTION, YOURS, RIGHT, CARDS)),
        DOWNLOAD_WITH_AI(PDF, false, EnumSet.of(QUESTION, YOURS, RIGHT, EXPLAINED, CARDS)),
        DOWNLOAD(PDF, false, EnumSet.of(QUESTION, YOURS, RIGHT, EXPLAINED)),
        DOWNLOAD_OLDER(PDF, true, EnumSet.of(QUESTION, YOURS, RIGHT, EXPLAINED, SHARES));

        private final Route route;
        private final boolean olderLayout;
        private final Set<Part> whole;

        View(Route route, boolean olderLayout, Set<Part> whole) {
            this.route = route;
            this.olderLayout = olderLayout;
            this.whole = whole;
        }

        private Set<Part> without(Part... left) {
            Set<Part> parts = EnumSet.copyOf(whole);
            parts.removeAll(List.of(left));
            return parts;
        }
    }

    private static final String HIDES_ANSWERS =
            "{\"report_options\": {\"show_correct_answer\": false, \"show_explanation\": false}}";
    private static final String HIDES_QUESTIONS = "{\"report_options\": {\"question_wise\": \"HIDE\"}}";
    /** Names the institute of the test, in a form the database refuses. */
    private static final String REFUSED = A + "\0";

    private final ReportSettingsRows rows = new ReportSettingsRows();
    private final AiReportFonts fonts = new AiReportFonts();

    @BeforeEach
    void reports() {
        classFigures();
        ownAttempt(exam(), A, "ENDED", null);
        when(participants.createStudentReportDetailResponse(anyString(), anyString(), nullable(String.class)))
                .thenAnswer(call -> OlderReportSample.detail());
        when(released.findOptionResponsesByAssessmentId(TEST, false)).thenReturn(chosen());
        when(marks.findOptionResponsesByAssessmentId(TEST)).thenReturn(chosen());
    }

    /** Two learners answered the first question, one of them with the option of the sample. */
    private static List<Object[]> chosen() {
        return List.of(new Object[] {"q-1", "{\"responseData\":{\"optionIds\":[\"o-1\"]}}"},
                new Object[] {"q-1", "{\"responseData\":{\"optionIds\":[\"opt-other\"]}}"});
    }

    @Override
    protected void questionWise(ResultSet row, SqlParameterSource given) throws SQLException {
        when(row.getBoolean("held")).thenReturn(rows.held);
        when(row.getString("own_options")).thenReturn(rows.ownOptions);
        String institute = ReportInstituteTest.row(testOf, given).getString("institute_id");
        String profile = rows.linked != null ? rows.linked : rows.defaultOf(institute);
        when(row.getString("profile_id")).thenReturn(profile);
        when(row.getString("profile_institute")).thenReturn(institute);
        when(row.getString("profile_version")).thenReturn("v1");
    }

    /** The routes over the real reader, builders and layouts, with the two rules in the given modes. */
    private LearnerReportController reports(String institute, String figures, View view) {
        ReportProfileService reader = new ReportProfileService(rows.jdbc);
        LearnerReportService service = service("off", institute, figures);
        ReflectionTestUtils.setField(service, "reportProfileService", reader);
        ReflectionTestUtils.setField(service, "reportInstitute", new ReportInstitute(institute, jdbc, reader));
        ReflectionTestUtils.setField(service, "leaderboardRelease", new LeaderboardRelease(figures, 30, jdbc, reader));

        AiReportDataService aiData = mock(AiReportDataService.class);
        AiReportPdfService ai = new AiReportPdfService(aiData, new AiReportHtmlBuilderV2(), fonts, adminCore, reader,
                mock(ReportComposer.class));
        ReflectionTestUtils.setField(ai, "enabled", true);
        ReflectionTestUtils.setField(service, "aiReportPdfService", ai);
        ReportBrandingHelper branding = mock(ReportBrandingHelper.class);
        when(branding.buildHeaderHtml(any(), any(), any(), any(), any())).thenReturn("");
        when(branding.buildFooterHtml(any(), any())).thenReturn("");
        HtmlBuilderService older = OlderReportSample.builder();
        ReflectionTestUtils.setField(service, "aiReportHtmlBuilder", new AiReportHtmlBuilder(new ObjectMapper(),
                mock(AiReportChartGenerator.class), branding, older));

        StudentReportHtmlV2Builder newer = new StudentReportHtmlV2Builder();
        ReflectionTestUtils.setField(newer, "htmlBuilderService", older);
        ReflectionTestUtils.setField(newer, "reportBrandingHelper", branding);
        if (view.olderLayout) {
            newer = mock(StudentReportHtmlV2Builder.class);
            when(newer.build(any())).thenThrow(new IllegalStateException("cannot be laid out"));
            when(aiData.load(any(), any(), any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("no data"));
        } else {
            when(aiData.load(any(), any(), any(), any(), any(), any(), any())).thenReturn(AiReportSample.model());
        }
        ReportPdfRenderService pdf = new ReportPdfRenderService();
        ReflectionTestUtils.setField(pdf, "htmlBuilderService", older);
        ReflectionTestUtils.setField(pdf, "studentReportHtmlV2Builder", newer);
        ReflectionTestUtils.setField(pdf, "reportProfileService", reader);
        ReflectionTestUtils.setField(pdf, "studentReportAnalyticsService", mock(StudentReportAnalyticsService.class));
        ReflectionTestUtils.setField(pdf, "assessmentRepository", assessments);
        ReflectionTestUtils.setField(pdf, "studentAttemptRepository", attempts);
        ReflectionTestUtils.setField(pdf, "adminCoreServiceClient", adminCore);
        ReflectionTestUtils.setField(pdf, "reportV2Enabled", true);
        ReflectionTestUtils.setField(service, "reportPdfRenderService", pdf);

        when(adminCore.getProcessedAIReport(anyString(), anyString(), nullable(String.class)))
                .thenReturn(view == View.DOWNLOAD || view == View.DOWNLOAD_OLDER ? null : AiReportSample.processedJson());
        return routes(service);
    }

    /** What the answer tells about the questions, in the given mode of the institute rule. */
    private Set<Part> told(View view, String mode, String named) {
        LearnerReportController routes = reports(mode, "off", view);
        forget();
        rows.takeReads();
        Object body = view.route.call().on(routes, learner, ATTEMPT, named).getBody();
        try {
            return Part.in(body instanceof byte[] pdf ? text(pdf) : new ObjectMapper().writeValueAsString(body));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String text(byte[] pdf) throws IOException {
        StringBuilder text = new StringBuilder();
        try (PdfDocument document = new PdfDocument(new PdfReader(new ByteArrayInputStream(pdf)))) {
            for (int i = 1; i <= document.getNumberOfPages(); i++) {
                text.append(PdfTextExtractor.getTextFromPage(document.getPage(i))).append(' ');
            }
        }
        return text.toString().replaceAll("\\s+", " ");
    }

    private static String line(View view, String named, String mode, String reason) {
        return "REPORT_INSTITUTE_MISMATCH route=" + view.route + " user=" + USER + " assessment=" + TEST
                + " named_institute=" + named + " report_institute=" + A + " mode=" + mode + " reason=" + reason;
    }

    @Test
    void withSettingsThatHideNothingEveryReportIsWholeInEveryMode() {
        rows.profile("p-a", A, "{}", true);
        for (View view : View.values()) {
            for (String mode : MODES) {
                assertThat(told(view, mode, A)).as(mode + " " + view).isEqualTo(view.whole);
                assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).as(mode + " " + view).isEmpty();
            }
        }
    }

    @Test
    void whatTheTestsInstituteHidesIsHiddenInTheOlderLayoutsTooOnceEnforced() {
        rows.profile("p-a", A, HIDES_ANSWERS, true);
        for (View view : View.values()) {
            Set<Part> hidden = view.without(RIGHT, EXPLAINED, SHARES);
            for (String mode : new String[] {"off", "log"}) {
                assertThat(told(view, mode, A)).as(mode + " " + view)
                        .isEqualTo(view == View.DOWNLOAD_OLDER ? view.whole : hidden);
            }
            assertThat(told(view, "enforce", A)).as("enforce " + view).isEqualTo(hidden);
        }
    }

    @Test
    void whileSolutionsAreHeldNoReportTellsAnythingAboutAQuestionOnceEnforced() {
        rows.held = true;
        for (View view : View.values()) {
            for (String mode : new String[] {"off", "log"}) {
                Set<Part> today = switch (view) {
                    case DOWNLOAD_OLDER -> view.whole;
                    case AI_DOWNLOAD_OLDER -> EnumSet.of(QUESTION, CARDS);
                    default -> EnumSet.noneOf(Part.class);
                };
                assertThat(told(view, mode, A)).as(mode + " " + view).isEqualTo(today);
            }
            assertThat(told(view, "enforce", A)).as("enforce " + view).isEmpty();
            assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).as(view.toString()).isEmpty();
        }
    }

    @Test
    void anInstituteTheDatabaseRefusesDoesNotOpenWhatTheTestsOwnHides() {
        rows.profile("p-a", A, HIDES_ANSWERS, true);
        for (View view : View.values()) {
            for (String mode : new String[] {"off", "log"}) {
                assertThat(told(view, mode, REFUSED)).as(mode + " " + view).isEqualTo(view.whole);
            }
            assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).as(view.toString())
                    .containsExactly(line(view, "invalid", "log", "registration"));
            assertThat(told(view, "enforce", REFUSED)).as("enforce " + view)
                    .isEqualTo(view.without(RIGHT, EXPLAINED, SHARES));
            assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).as(view.toString())
                    .containsExactly(line(view, "invalid", "enforce", "registration"));
        }
    }

    @Test
    void settingsThatCannotBeReadHideEveryQuestionOnceEnforced() {
        rows.profile("p-a", A, "{}", true);
        for (Read read : List.of(Read.HOLD, Read.OWN_OPTIONS, Read.DEFAULT_PROFILE)) {
            rows.fails = read;
            for (View view : View.values()) {
                String what = view + " without " + read;
                for (String mode : new String[] {"off", "log"}) {
                    assertThat(told(view, mode, A)).as(mode + " " + what).isEqualTo(view.whole);
                    assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).as(mode + " " + what).isEmpty();
                }
                // The flashcards belong to no single question: they wait only for the hold.
                Set<Part> left = view.whole.contains(CARDS) && read != Read.HOLD ? EnumSet.of(CARDS) : EnumSet.noneOf(Part.class);
                assertThat(told(view, "enforce", A)).as("enforce " + what).isEqualTo(left);
                assertThat(lines.of("REPORT_INSTITUTE_MISMATCH")).as("enforce " + what)
                        .containsExactly(line(view, A, "enforce", "settings_unknown"));
            }
        }
    }

    @Test
    void theComparisonSaysThatTheQuestionsAreHiddenWhenItCannotTell() {
        rows.profile("p-a", A, "{}", true);
        for (Read read : Read.values()) {
            rows.fails = read;
            for (String mode : MODES) {
                assertThat(answer(COMPARISON, reports(mode, "off", View.IN_THE_APP), learner, ATTEMPT, A)).as(mode + " " + read)
                        .contains("\"question_wise_hidden\":" + "enforce".equals(mode));
            }
        }
        rows.fails = null;
        assertThat(answer(COMPARISON, reports("enforce", "off", View.IN_THE_APP), learner, ATTEMPT, A))
                .contains("\"question_wise_hidden\":false");
    }

    // ---- the option distribution, which follows the class-figures rule ----

    private String shares(String mode, String named) {
        LearnerReportController routes = reports("off", mode, View.IN_THE_APP);
        forget();
        return answer(OPTIONS, routes, learner, ATTEMPT, named);
    }

    @Test
    void theOptionDistributionShowsNothingWhereTheSettingsHideOrCannotBeRead() {
        String shares = "200 {\"q-1\":{\"o-1\":50.0,\"opt-other\":50.0}}";
        // Nothing hidden: the shares, in every mode.
        rows.profile("p-a", A, "{}", true);
        for (String mode : MODES) {
            assertThat(shares(mode, A)).as(mode).isEqualTo(shares);
        }
        // The test's own institute decides, also when the request names one the database refuses.
        rows.profile("p-a", A, HIDES_QUESTIONS, true);
        for (String named : new String[] {A, REFUSED, "", B}) {
            assertThat(shares("off", named)).isEqualTo(shares);
            assertThat(shares("log", named)).isEqualTo(shares);
            assertThat(shares("enforce", named)).as(named).isEqualTo("200 {}");
            assertThat(lines.of("LEADERBOARD_BEFORE_RELEASE")).as(named).isEmpty();
        }
        // A profile that cannot be read: no shares, and the line says so.
        rows.profile("p-a", A, "{}", true);
        for (Read read : List.of(Read.PROFILE_VERSION, Read.PROFILE)) {
            rows.fails = read;
            assertThat(shares("log", A)).as(read.toString()).isEqualTo(shares);
            assertThat(shares("enforce", A)).as(read.toString()).isEqualTo("200 {}");
            assertThat(lines.of("LEADERBOARD_BEFORE_RELEASE")).as(read.toString()).containsExactly(
                    "LEADERBOARD_BEFORE_RELEASE route=option-distribution user=" + USER + " assessment=" + TEST
                            + " caller_attempt_status=ENDED caller_release_status=- result_type=AUTO_AFTER_SUBMISSION"
                            + " mode=enforce reason=unknown");
        }
    }

    // ---- what it costs ----

    @Test
    void enforcedARequestReadsTheSettingsNoMoreOftenThanToday() {
        rows.profile("p-a", A, "{\"before\": []}", true);
        for (View view : View.values()) {
            told(view, "off", A);
            List<Read> today = rows.takeReads();
            assertThat(reads()).as(view.toString()).isZero();
            assertThat(today).as(view.toString()).isNotEmpty();

            told(view, "log", A);
            assertThat(rows.takeReads()).as("log " + view).isEqualTo(today);
            assertThat(reads()).as("log " + view).isEqualTo(1);

            told(view, "enforce", A);
            assertThat(rows.takeReads().size()).as("enforce " + view).isLessThanOrEqualTo(today.size());
            assertThat(reads()).as("enforce " + view).isEqualTo(1);
        }
    }
}
