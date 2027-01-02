package vacademy.io.admin_core_service.features.learner_reports.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.itextpdf.html2pdf.ConverterProperties;
import com.itextpdf.html2pdf.HtmlConverter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.faculty.entity.FacultySubjectPackageSessionMapping;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.admin_core_service.features.institute.entity.Template;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.institute.repository.TemplateRepository;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.admin_core_service.features.institute.service.setting.InstituteSettingService;
import vacademy.io.admin_core_service.features.institute_learner.entity.Student;
import vacademy.io.admin_core_service.features.institute_learner.repository.InstituteStudentRepository;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.learner_reports.dto.AutoReportSettingConfig;
import vacademy.io.admin_core_service.features.learner_reports.dto.BatchReportAiContent;
import vacademy.io.admin_core_service.features.learner_reports.dto.BatchReportSettingConfig;
import vacademy.io.admin_core_service.features.learner_reports.dto.BatchReportSettingConfig.BatchReportSection;
import vacademy.io.admin_core_service.features.learner_reports.dto.BatchSummaryReportDTO;
import vacademy.io.admin_core_service.features.learner_reports.dto.BatchSummaryReportRequest;
import vacademy.io.admin_core_service.features.learner_reports.dto.LearnerActivityDataProjection;
import vacademy.io.admin_core_service.features.learner_reports.dto.ProgressReportDTO;
import vacademy.io.admin_core_service.features.learner_reports.dto.ReportFilterDTO;
import vacademy.io.admin_core_service.features.learner_badge.repository.LearnerBadgeRepository;
import vacademy.io.admin_core_service.features.learner_reports.dto.SubjectProgressDTO;
import vacademy.io.admin_core_service.features.live_session.repository.LiveSessionLogsRepository;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendRequest;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendResponse;
import vacademy.io.admin_core_service.features.notification.util.PhoneCountryUtil;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.points_ledger.repository.PointsLedgerRepository;
import vacademy.io.admin_core_service.features.student_analysis.client.AssessmentServiceClient;
import vacademy.io.admin_core_service.features.student_analysis.dto.comprehensive.LearningInsightsSection;
import vacademy.io.admin_core_service.features.student_analysis.service.aggregation.SubjectResolver;
import vacademy.io.admin_core_service.features.student_analysis.service.aggregation.ThemeColorResolver;
import vacademy.io.admin_core_service.features.student_analysis.service.aggregation.collectors.LearningInsightsCollector;
import vacademy.io.admin_core_service.features.student_analysis.service.aggregation.collectors.SubjectMarksCollector;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.notification.dto.AttachmentNotificationDTO;
import vacademy.io.common.notification.dto.AttachmentUsersDTO;
import vacademy.io.common.media.dto.FileDetailsDTO;
import vacademy.io.common.media.dto.InMemoryMultipartFile;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.sql.Timestamp;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Learning Reports → Batch → Overview: the basic report for one batch or for every batch of the
 * institute, the template-driven document generated from it (HTML for preview, PDF for download
 * and email) and sending it to a batch's teachers or to parents.
 *
 * <p>Scores come from assessment attempts in the window (assessment_service cohort endpoint):
 * each learner's average, score bands, per assessment and per subject. Strengths and weaknesses
 * are the topic accuracy of analysed attempts rolled up across the cohort. A single batch adds
 * its course completion, time, concentration, subject progress and most active learners. Each
 * source is fetched independently, so one failure leaves only its own figures empty.
 *
 * <p>A parent only ever receives their own child's results: their copy drops every section that
 * names other learners and is framed around the child. Teachers receive the batch report.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BatchSummaryReportService {

    private static final long MAX_RANGE_DAYS = 366;
    /** Roster cap for one batch; the all-batches report has no cap. */
    private static final int MAX_LEARNERS = 10000;
    private static final int ACTIVITY_ROWS = 10;
    private static final int HIGHLIGHT_ROWS = 10;
    private static final double STRONG_FROM = 60;
    private static final double AVERAGE_FROM = 40;
    private static final List<String> ACTIVE = List.of("ACTIVE");
    private static final String DEFAULT_BRAND = "#4f46e5";
    private static final String ALL_BATCHES_LABEL = "All batches";
    private static final DateTimeFormatter DATE_LABEL = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    public static final String CHANNEL_EMAIL = "EMAIL";
    public static final String CHANNEL_WHATSAPP = "WHATSAPP";
    /** Above this many recipients the WhatsApp send is queued as a batch (inline sends time out). */
    private static final int ASYNC_SEND_THRESHOLD = 10;
    private static final String STILL_SENDING = "The batch is large, so messages go out over the next few minutes.";

    public static final String AUDIENCE_TEACHERS = "TEACHERS";
    public static final String AUDIENCE_PARENTS = "PARENTS";

    public static final String BAND_STRONG = "STRONG";
    public static final String BAND_AVERAGE = "AVERAGE";
    public static final String BAND_WEAK = "WEAK";
    public static final String BAND_NOT_ASSESSED = "NOT_ASSESSED";

    private final BatchReportService batchReportService;
    private final AssessmentServiceClient assessmentServiceClient;
    private final LearningInsightsCollector learningInsightsCollector;
    private final SubjectMarksCollector subjectMarksCollector;
    private final BatchReportAiService batchReportAiService;
    private final BatchReportSendRunner batchReportSendRunner;
    private final SubjectResolver subjectResolver;
    private final StudentSessionInstituteGroupMappingRepository mappingRepository;
    private final PackageSessionRepository packageSessionRepository;
    private final InstituteRepository instituteRepository;
    private final TemplateRepository templateRepository;
    private final InstituteSettingService instituteSettingService;
    private final InstituteStudentRepository studentRepository;
    private final FacultySubjectPackageSessionMappingRepository facultyMappingRepository;
    private final AuthService authService;
    private final NotificationService notificationService;
    private final vacademy.io.admin_core_service.features.learner_tracking.repository.ActivityLogRepository activityLogRepository;
    private final PointsLedgerRepository pointsLedgerRepository;
    private final LearnerBadgeRepository learnerBadgeRepository;
    private final LiveSessionLogsRepository liveSessionLogsRepository;
    private final MediaService mediaService;
    private final ObjectMapper objectMapper;

    // ── summary ─────────────────────────────────────────────────────────────────

    public BatchSummaryReportDTO summarize(String instituteId, BatchSummaryReportRequest request,
                                           CustomUserDetails user) {
        validate(instituteId, request);
        BatchReportSettingConfig setting = loadSetting(instituteId);
        String batchId = StringUtils.hasText(request.getPackageSessionId()) ? request.getPackageSessionId() : null;
        // Several batches: their learners together. One picked batch is the single-batch report.
        List<String> several = batchId != null ? List.of() : pickedBatches(request);
        if (several.size() == 1) {
            batchId = several.get(0);
            several = List.of();
        }
        Institute institute = institute(instituteId);

        BatchSummaryReportDTO.BatchSummaryReportDTOBuilder out = BatchSummaryReportDTO.builder()
                .packageSessionId(batchId)
                .packageSessionIds(several)
                .batchName(batchId != null ? request.getBatchName()
                        : !several.isEmpty() ? (StringUtils.hasText(request.getBatchName())
                        ? request.getBatchName() : several.size() + " batches")
                        : ALL_BATCHES_LABEL)
                .instituteName(institute == null ? null : institute.getInstituteName())
                .brandColor(institute == null ? null : ThemeColorResolver.resolve(institute.getInstituteThemeCode()))
                .logoUrl(logoUrl(institute))
                .startDate(request.getStartDate())
                .endDate(request.getEndDate())
                .sections(sectionsFor(request, setting));

        // Roster and assessment attempts. One batch: every enrolled learner gets a row. All
        // batches: the institute-wide attempts are fetched in one call and only learners who
        // were assessed get a row (the rest are counted as not assessed), so a large institute
        // is covered in full.
        String start = request.getStartDate().toString();
        String end = request.getEndDate().toString();
        List<String> roster;
        long enrolled;
        boolean truncated = false;
        Set<String> picked = request.getAssessmentIds() == null ? Set.of()
                : request.getAssessmentIds().stream().filter(StringUtils::hasText)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        out.assessmentIds(new ArrayList<>(picked));
        List<AssessmentServiceClient.CohortAttempt> attempts;
        if (batchId == null && several.isEmpty()) {
            Set<String> active = new HashSet<>(mappingRepository.findDistinctUserIdsByInstituteAndStatus(instituteId, ACTIVE));
            active.remove(null);
            enrolled = active.size();
            attempts = pickAssessments(assessmentServiceClient.fetchInstituteAttempts(instituteId, start, end).stream()
                    .filter(a -> a.percentage() != null && a.userId() != null && a.assessmentId() != null)
                    .filter(a -> active.contains(a.userId()))
                    .toList(), picked, out);
            roster = new ArrayList<>(new LinkedHashSet<>(attempts.stream()
                    .map(AssessmentServiceClient.CohortAttempt::userId).toList()));
        } else {
            LinkedHashSet<String> members = new LinkedHashSet<>();
            List<String> scopeBatches = batchId != null ? List.of(batchId) : several;
            for (String b : scopeBatches) {
                members.addAll(mappingRepository.findDistinctUserIdsByPackageSessionAndStatus(b, ACTIVE));
            }
            roster = new ArrayList<>(members);
            roster.removeIf(id -> !StringUtils.hasText(id));
            truncated = roster.size() > MAX_LEARNERS;
            if (truncated) roster = new ArrayList<>(roster.subList(0, MAX_LEARNERS));
            enrolled = roster.size();
            attempts = pickAssessments(roster.isEmpty() ? List.of()
                    : assessmentServiceClient.fetchCohortAttempts(instituteId, roster, start, end, scopeBatches).stream()
                    .filter(a -> a.percentage() != null && a.userId() != null && a.assessmentId() != null)
                    .toList(), picked, out);
        }
        out.enrolledLearners(enrolled).learnersTruncated(truncated);
        Map<String, String> names = learnerNames(roster);

        Map<String, double[]> byUser = new HashMap<>(); // userId -> [sum, count]
        Map<String, List<AssessmentServiceClient.CohortAttempt>> byAssessment = new LinkedHashMap<>();
        for (AssessmentServiceClient.CohortAttempt a : attempts) {
            double[] acc = byUser.computeIfAbsent(a.userId(), k -> new double[2]);
            acc[0] += a.percentage();
            acc[1]++;
            byAssessment.computeIfAbsent(a.assessmentId(), k -> new ArrayList<>()).add(a);
        }
        Map<String, Double> userAvg = new HashMap<>();
        byUser.forEach((id, acc) -> userAvg.put(id, acc[0] / acc[1]));

        // Latest score and its change against the earlier assessments, per learner
        Map<String, List<AssessmentServiceClient.CohortAttempt>> timeline = new HashMap<>();
        for (AssessmentServiceClient.CohortAttempt a : attempts) {
            timeline.computeIfAbsent(a.userId(), k -> new ArrayList<>()).add(a);
        }
        Map<String, Double> latest = new HashMap<>();
        Map<String, Double> change = new HashMap<>();
        timeline.forEach((id, list) -> {
            list.sort(Comparator.comparing(AssessmentServiceClient.CohortAttempt::attemptAt,
                    Comparator.nullsFirst(Comparator.naturalOrder())));
            double last = list.get(list.size() - 1).percentage();
            latest.put(id, last);
            if (list.size() >= 2) {
                double earlier = list.subList(0, list.size() - 1).stream()
                        .mapToDouble(AssessmentServiceClient.CohortAttempt::percentage).average().orElse(last);
                change.put(id, last - earlier);
            }
        });

        List<BatchSummaryReportDTO.LearnerRow> learners = new ArrayList<>();
        long strong = 0, average = 0, weak = 0, none = Math.max(0, enrolled - roster.size());
        for (String id : roster) {
            Double avg = userAvg.get(id);
            String band = band(avg);
            switch (band) {
                case BAND_STRONG -> strong++;
                case BAND_AVERAGE -> average++;
                case BAND_WEAK -> weak++;
                default -> none++;
            }
            learners.add(BatchSummaryReportDTO.LearnerRow.builder()
                    .userId(id)
                    .fullName(names.getOrDefault(id, "Learner"))
                    .avgScore(round1(avg))
                    .assessmentsTaken(byUser.containsKey(id) ? (int) byUser.get(id)[1] : 0)
                    .band(band)
                    .latestScore(round1(latest.get(id)))
                    .scoreChange(round1(change.get(id)))
                    .build());
        }
        learners.sort(Comparator.comparing(BatchSummaryReportDTO.LearnerRow::getAvgScore,
                Comparator.nullsLast(Comparator.reverseOrder())));

        List<BatchSummaryReportDTO.AssessmentRow> assessmentRows = new ArrayList<>();
        for (List<AssessmentServiceClient.CohortAttempt> rows : byAssessment.values()) {
            AssessmentServiceClient.CohortAttempt first = rows.get(0);
            String date = rows.stream().map(AssessmentServiceClient.CohortAttempt::attemptAt)
                    .filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
            assessmentRows.add(BatchSummaryReportDTO.AssessmentRow.builder()
                    .assessmentId(first.assessmentId())
                    .name(first.assessmentName())
                    .date(date == null || date.length() < 10 ? date : date.substring(0, 10))
                    .subject(subject(first.assessmentName()))
                    .attempts(rows.size())
                    .avgScore(round1(rows.stream().mapToDouble(AssessmentServiceClient.CohortAttempt::percentage).average().orElse(0)))
                    .build());
        }
        assessmentRows.sort(Comparator.comparing(BatchSummaryReportDTO.AssessmentRow::getDate,
                Comparator.nullsLast(Comparator.naturalOrder())));

        Map<String, double[]> bySubject = new LinkedHashMap<>(); // subject -> [weighted sum, attempts, assessments]
        for (BatchSummaryReportDTO.AssessmentRow a : assessmentRows) {
            if (a.getSubject() == null || a.getAvgScore() == null) continue;
            double[] acc = bySubject.computeIfAbsent(a.getSubject(), k -> new double[3]);
            acc[0] += a.getAvgScore() * a.getAttempts();
            acc[1] += a.getAttempts();
            acc[2]++;
        }
        List<BatchSummaryReportDTO.SubjectScoreRow> subjectScores = new ArrayList<>();
        bySubject.forEach((name, acc) -> subjectScores.add(BatchSummaryReportDTO.SubjectScoreRow.builder()
                .subject(name)
                .avgScore(acc[1] > 0 ? round1(acc[0] / acc[1]) : null)
                .attempts((int) acc[1])
                .assessments((int) acc[2])
                .build()));
        subjectScores.sort(Comparator.comparing(BatchSummaryReportDTO.SubjectScoreRow::getAvgScore,
                Comparator.nullsLast(Comparator.reverseOrder())));

        out.learners(learners)
                .learnersAssessed(byUser.size())
                .assessmentsHeld(byAssessment.size())
                .totalAttempts(attempts.size())
                .avgScore(userAvg.isEmpty() ? null
                        : round1(userAvg.values().stream().mapToDouble(Double::doubleValue).average().orElse(0)))
                .participationRate(enrolled == 0 ? null : round1(byUser.size() * 100.0 / enrolled))
                .strongLearners(strong)
                .averageLearners(average)
                .weakLearners(weak)
                .notAssessedLearners(none)
                .assessments(assessmentRows)
                .subjectScores(subjectScores);

        // Strengths and weaknesses
        try {
            LearningInsightsSection insights =
                    learningInsightsCollector.collectForUsers(roster, request.getStartDate(), request.getEndDate(),
                            !picked.isEmpty() ? picked
                                    : topicSources(batchId != null ? List.of(batchId) : several, byAssessment.keySet()));
            List<BatchSummaryReportDTO.TopicRow> topics = new ArrayList<>();
            if (insights != null && insights.getTopicMastery() != null) {
                for (LearningInsightsSection.TopicMastery t : insights.getTopicMastery()) {
                    topics.add(BatchSummaryReportDTO.TopicRow.builder()
                            .topic(t.getTopic())
                            .questions(t.getQuestions() == null ? 0 : t.getQuestions())
                            .correct(t.getCorrect() == null ? 0 : t.getCorrect())
                            .accuracy(t.getAccuracy())
                            .masteryLevel(t.getMasteryLevel())
                            .learners(t.getLearners())
                            .learnersStruggling(t.getLearnersStruggling())
                            .build());
                }
            }
            out.topics(topics).attemptsAnalyzed(insights == null ? null : insights.getAttemptsAnalyzed());
        } catch (Exception e) {
            log.warn("[batch-summary] topic roll-up failed for {}: {}", batchId, e.getMessage());
            out.topics(List.of());
        }

        List<String> scope = batchId != null ? List.of(batchId) : several;
        if (scope.isEmpty()) {
            try {
                scope = mappingRepository.findDistinctPackageSessionIdsByInstituteAndStatus(instituteId, ACTIVE, MAX_SCOPE_BATCHES);
            } catch (Exception e) {
                log.warn("[batch-summary] batches of institute {} failed: {}", instituteId, e.getMessage());
            }
        }
        out.timeline(timeline(instituteId, scope, attempts, request.getStartDate(), request.getEndDate()));
        out.gamification(gamification(instituteId, scope, request.getStartDate(), request.getEndDate()));

        if (batchId == null) {
            out.batches(compareBatches(instituteId, userAvg, several.isEmpty() ? null : new HashSet<>(several)));
            out.subjects(List.of()).activity(List.of());
        } else {
            addBatchProgress(out, batchId, request, user);
        }
        return out.build();
    }

    /** More ids than this do not fit one query, so topics then cover everything the learners did. */
    private static final int MAX_TOPIC_SOURCES = 20_000;

    /**
     * What topics may come from when batches are picked: the assessments counted above and the
     * batches' own slides. Null (no limit) for the all-batches report.
     */
    private Set<String> topicSources(List<String> batches, Set<String> assessments) {
        if (batches.isEmpty()) return null;
        Set<String> sources = new HashSet<>(assessments);
        for (String b : batches) sources.addAll(subjectMarksCollector.batchSlideIds(b));
        return sources.size() > MAX_TOPIC_SOURCES ? null : sources;
    }

    private static final int MAX_SCOPE_BATCHES = 5000;
    private static final int TIMELINE_DAILY_UP_TO_DAYS = 14;
    private static final int TIMELINE_WEEKLY_UP_TO_DAYS = 120;
    private static final int TIMELINE_MAX_CLASSES = 500;
    private static final int TIMELINE_MAX_EVENTS = 60;
    private static final int TOP_EARNERS = 10;
    private static final int TOP_BADGES = 8;

    /**
     * The window cut into days (up to two weeks), weeks (up to four months) or months, with
     * learning, assessments, classes, points and badges for each period. Each source is read on
     * its own, so one failure leaves only its own figures empty.
     */
    private BatchSummaryReportDTO.Timeline timeline(String instituteId, List<String> batches,
                                                    List<AssessmentServiceClient.CohortAttempt> attempts,
                                                    LocalDate start, LocalDate end) {
        long days = java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1;
        String unit = days <= TIMELINE_DAILY_UP_TO_DAYS ? "day" : days <= TIMELINE_WEEKLY_UP_TO_DAYS ? "week" : "month";

        Map<LocalDate, BatchSummaryReportDTO.TimelinePeriod> periods = new java.util.TreeMap<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            LocalDate key = periodStart(d, unit);
            BatchSummaryReportDTO.TimelinePeriod period = periods.computeIfAbsent(key,
                    k -> BatchSummaryReportDTO.TimelinePeriod.builder().totalMinutes(0.0).build());
            if (period.getStart() == null) period.setStart(d.toString());
            period.setEnd(d.toString());
        }

        List<BatchSummaryReportDTO.TimelineEvent> events = new ArrayList<>();
        Timestamp from = Timestamp.valueOf(start.atStartOfDay());
        Timestamp to = Timestamp.valueOf(end.atTime(23, 59, 59));
        if (!batches.isEmpty()) {
            try {
                for (Object[] r : activityLogRepository.findLearningByPeriodForBatches(unit, batches, from, to)) {
                    BatchSummaryReportDTO.TimelinePeriod period = periods.get(rowDate(r[0]));
                    if (period == null) continue;
                    long learners = longOf(r[2]);
                    double minutes = doubleOf(r[1]) / 60000.0;
                    period.setTotalMinutes(round1(minutes));
                    period.setActiveLearners(learners);
                    period.setAvgMinutes(learners == 0 ? null : round1(minutes / learners));
                    period.setSlidesOpened(longOf(r[3]));
                }
            } catch (Exception e) {
                log.warn("[batch-summary] timeline learning failed for institute {}: {}", instituteId, e.getMessage());
            }
            try {
                addClasses(periods, events, liveSessionLogsRepository.findClassAttendanceForBatches(
                        batches, start, end.isAfter(LocalDate.now()) ? LocalDate.now() : end, TIMELINE_MAX_CLASSES), unit);
            } catch (Exception e) {
                log.warn("[batch-summary] timeline classes failed for institute {}: {}", instituteId, e.getMessage());
            }
            try {
                for (Object[] r : pointsLedgerRepository.pointsByPeriodForBatches(unit, instituteId, batches, from, to)) {
                    BatchSummaryReportDTO.TimelinePeriod period = periods.get(rowDate(r[0]));
                    if (period != null) period.setPoints(longOf(r[1]));
                }
                for (Object[] r : learnerBadgeRepository.badgesByPeriodForBatches(unit, instituteId, batches, from, to)) {
                    BatchSummaryReportDTO.TimelinePeriod period = periods.get(rowDate(r[0]));
                    if (period != null) period.setBadges(longOf(r[1]));
                }
            } catch (Exception e) {
                log.warn("[batch-summary] timeline points failed for institute {}: {}", instituteId, e.getMessage());
            }
        }
        addAttempts(periods, events, attempts, unit);

        events.sort(Comparator.comparing(BatchSummaryReportDTO.TimelineEvent::getDate));
        return BatchSummaryReportDTO.Timeline.builder()
                .granularity(unit.toUpperCase(Locale.ROOT))
                .periods(new ArrayList<>(periods.values()))
                .events(events.size() > TIMELINE_MAX_EVENTS
                        ? new ArrayList<>(events.subList(events.size() - TIMELINE_MAX_EVENTS, events.size())) : events)
                .build();
    }

    private static void addClasses(Map<LocalDate, BatchSummaryReportDTO.TimelinePeriod> periods,
                                   List<BatchSummaryReportDTO.TimelineEvent> events, List<Object[]> classes, String unit) {
        Map<LocalDate, long[]> byPeriod = new HashMap<>(); // period -> [classes, expected, present]
        for (Object[] r : classes) {
            LocalDate date = rowDate(r[0]);
            if (date == null) continue;
            long expected = longOf(r[3]);
            long present = longOf(r[4]);
            long[] acc = byPeriod.computeIfAbsent(periodStart(date, unit), k -> new long[3]);
            acc[0]++;
            acc[1] += expected;
            acc[2] += present;
            events.add(BatchSummaryReportDTO.TimelineEvent.builder()
                    .date(date.toString())
                    .type("LIVE_CLASS")
                    .title(r[2] == null ? "Live class" : r[2].toString())
                    .value(expected == 0 ? null : round1(Math.min(100.0, present * 100.0 / expected)))
                    .detail(present + " of " + expected + " attended")
                    .build());
        }
        byPeriod.forEach((key, acc) -> {
            BatchSummaryReportDTO.TimelinePeriod period = periods.get(key);
            if (period == null) return;
            period.setClassesHeld((int) acc[0]);
            period.setAttendancePct(acc[1] == 0 ? null : round1(Math.min(100.0, acc[2] * 100.0 / acc[1])));
        });
    }

    private static void addAttempts(Map<LocalDate, BatchSummaryReportDTO.TimelinePeriod> periods,
                                    List<BatchSummaryReportDTO.TimelineEvent> events,
                                    List<AssessmentServiceClient.CohortAttempt> attempts, String unit) {
        Map<LocalDate, List<AssessmentServiceClient.CohortAttempt>> byPeriod = new HashMap<>();
        Map<String, List<AssessmentServiceClient.CohortAttempt>> byAssessment = new LinkedHashMap<>();
        for (AssessmentServiceClient.CohortAttempt a : attempts) {
            byAssessment.computeIfAbsent(a.assessmentId(), k -> new ArrayList<>()).add(a);
            LocalDate date = rowDate(a.attemptAt());
            if (date != null) byPeriod.computeIfAbsent(periodStart(date, unit), k -> new ArrayList<>()).add(a);
        }
        byPeriod.forEach((key, rows) -> {
            BatchSummaryReportDTO.TimelinePeriod period = periods.get(key);
            if (period == null) return;
            period.setAttempts(rows.size());
            period.setAssessments((int) rows.stream().map(AssessmentServiceClient.CohortAttempt::assessmentId).distinct().count());
            period.setAvgScore(round1(rows.stream().mapToDouble(AssessmentServiceClient.CohortAttempt::percentage).average().orElse(0)));
        });
        byAssessment.values().forEach(rows -> {
            LocalDate first = rows.stream().map(a -> rowDate(a.attemptAt())).filter(Objects::nonNull)
                    .min(Comparator.naturalOrder()).orElse(null);
            if (first == null) return;
            events.add(BatchSummaryReportDTO.TimelineEvent.builder()
                    .date(first.toString())
                    .type("ASSESSMENT")
                    .title(rows.get(0).assessmentName() == null ? "Assessment" : rows.get(0).assessmentName())
                    .value(round1(rows.stream().mapToDouble(AssessmentServiceClient.CohortAttempt::percentage).average().orElse(0)))
                    .detail(rows.size() + (rows.size() == 1 ? " attempt" : " attempts"))
                    .build());
        });
    }

    /** Points and badges earned by the scope in the window; zeros when the source fails. */
    private BatchSummaryReportDTO.Gamification gamification(String instituteId, List<String> batches,
                                                            LocalDate start, LocalDate end) {
        BatchSummaryReportDTO.Gamification.GamificationBuilder out = BatchSummaryReportDTO.Gamification.builder()
                .topEarners(List.of()).topBadges(List.of());
        if (batches.isEmpty()) return out.build();
        Timestamp from = Timestamp.valueOf(start.atStartOfDay());
        Timestamp to = Timestamp.valueOf(end.atTime(23, 59, 59));
        try {
            List<Object[]> earners = pointsLedgerRepository.earnersForBatches(instituteId, batches, from, to);
            out.learnersEarning(earners.size())
                    .totalPoints(earners.stream().mapToLong(r -> longOf(r[1])).sum());
            List<Object[]> top = earners.subList(0, Math.min(TOP_EARNERS, earners.size()));
            Map<String, String> names = learnerNames(top.stream().map(r -> r[0].toString()).toList());
            out.topEarners(top.stream().map(r -> BatchSummaryReportDTO.EarnerRow.builder()
                    .userId(r[0].toString())
                    .fullName(names.getOrDefault(r[0].toString(), "Learner"))
                    .points(longOf(r[1]))
                    .build()).toList());
        } catch (Exception e) {
            log.warn("[batch-summary] points failed for institute {}: {}", instituteId, e.getMessage());
        }
        try {
            List<Object[]> badges = learnerBadgeRepository.topBadgesForBatches(instituteId, batches, from, to);
            out.badgesAwarded(badges.stream().mapToLong(r -> longOf(r[2])).sum());
            out.topBadges(badges.stream().limit(TOP_BADGES).map(r -> BatchSummaryReportDTO.BadgeRow.builder()
                    .name(r[0] == null ? "Badge" : r[0].toString())
                    .icon(r[1] == null ? null : r[1].toString())
                    .awards(longOf(r[2]))
                    .learners(longOf(r[3]))
                    .build()).toList());
        } catch (Exception e) {
            log.warn("[batch-summary] badges failed for institute {}: {}", instituteId, e.getMessage());
        }
        return out.build();
    }

    /** The day, the Monday of its week or the first of its month, matching Postgres date_trunc. */
    private static LocalDate periodStart(LocalDate date, String unit) {
        return switch (unit) {
            case "week" -> date.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
            case "month" -> date.withDayOfMonth(1);
            default -> date;
        };
    }

    private static LocalDate rowDate(Object value) {
        if (value == null) return null;
        String s = value.toString();
        if (s.length() < 10) return null;
        try {
            return LocalDate.parse(s.substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }

    private static long longOf(Object value) {
        return value == null ? 0 : ((Number) value).longValue();
    }

    private static double doubleOf(Object value) {
        return value == null ? 0 : ((Number) value).doubleValue();
    }

    /**
     * Records every assessment in the window for the picker, newest first, then keeps only the
     * picked assessments (all of them when none is picked).
     */
    private static List<AssessmentServiceClient.CohortAttempt> pickAssessments(
            List<AssessmentServiceClient.CohortAttempt> attempts, Set<String> picked,
            BatchSummaryReportDTO.BatchSummaryReportDTOBuilder out) {
        Map<String, BatchSummaryReportDTO.AssessmentOption> options = new LinkedHashMap<>();
        for (AssessmentServiceClient.CohortAttempt a : attempts) {
            String date = a.attemptAt() == null || a.attemptAt().length() < 10 ? a.attemptAt() : a.attemptAt().substring(0, 10);
            BatchSummaryReportDTO.AssessmentOption o = options.get(a.assessmentId());
            if (o == null) {
                options.put(a.assessmentId(), BatchSummaryReportDTO.AssessmentOption.builder()
                        .assessmentId(a.assessmentId()).name(a.assessmentName()).date(date).build());
            } else if (date != null && (o.getDate() == null || date.compareTo(o.getDate()) < 0)) {
                o.setDate(date);
            }
        }
        List<BatchSummaryReportDTO.AssessmentOption> list = new ArrayList<>(options.values());
        list.sort(Comparator.comparing(BatchSummaryReportDTO.AssessmentOption::getDate,
                Comparator.nullsLast(Comparator.reverseOrder())));
        out.availableAssessments(list);
        if (picked.isEmpty()) return attempts;
        return attempts.stream().filter(a -> picked.contains(a.assessmentId())).toList();
    }

    /** Average score and participation of every batch for the all-batches report, best first. */
    /** @param only when not null, compare just these batches (a several-batches report). */
    private List<BatchSummaryReportDTO.BatchRow> compareBatches(String instituteId, Map<String, Double> userAvg,
                                                                Set<String> only) {
        List<BatchSummaryReportDTO.BatchRow> rows = new ArrayList<>();
        try {
            Map<String, List<String>> byBatch = new LinkedHashMap<>();
            for (Object[] pair : mappingRepository.findPackageSessionUserPairsByInstituteAndStatus(instituteId, ACTIVE)) {
                if (pair == null || pair.length < 2 || pair[0] == null || pair[1] == null) continue;
                if (only != null && !only.contains(pair[0].toString())) continue;
                byBatch.computeIfAbsent(pair[0].toString(), k -> new ArrayList<>()).add(pair[1].toString());
            }
            byBatch.forEach((ps, ids) -> {
                double sum = 0;
                int n = 0;
                for (String id : ids) {
                    Double avg = userAvg.get(id);
                    if (avg != null) {
                        sum += avg;
                        n++;
                    }
                }
                rows.add(BatchSummaryReportDTO.BatchRow.builder()
                        .packageSessionId(ps)
                        .learners(ids.size())
                        .learnersAssessed(n)
                        .avgScore(n == 0 ? null : round1(sum / n))
                        .build());
            });
        } catch (Exception e) {
            log.warn("[batch-summary] batch comparison failed for institute {}: {}", instituteId, e.getMessage());
        }
        rows.sort(Comparator.comparing(BatchSummaryReportDTO.BatchRow::getAvgScore,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return rows;
    }

    private void addBatchProgress(BatchSummaryReportDTO.BatchSummaryReportDTOBuilder out, String batchId,
                                  BatchSummaryReportRequest request, CustomUserDetails user) {
        ReportFilterDTO filter = new ReportFilterDTO();
        filter.setPackageSessionId(batchId);
        filter.setStartDate(Date.valueOf(request.getStartDate()));
        filter.setEndDate(Date.valueOf(request.getEndDate()));

        try {
            ProgressReportDTO progress = batchReportService.getBatchReport(filter, user);
            out.avgCourseCompletion(round1(progress.getPercentageCourseCompleted()))
                    .avgTimeSpentMinutes(round1(progress.getAvgTimeSpentInMinutes()))
                    .avgConcentration(round1(progress.getPercentageConcentrationScore()));
        } catch (Exception e) {
            log.warn("[batch-summary] batch progress failed for batch {}: {}", batchId, e.getMessage());
        }

        try {
            List<BatchSummaryReportDTO.SubjectRow> subjects = new ArrayList<>();
            for (SubjectProgressDTO s : nonNull(batchReportService.getSubjectProgressReport(batchId, user))) {
                List<SubjectProgressDTO.ModuleProgressDTO> modules = nonNull(s.getModules());
                subjects.add(BatchSummaryReportDTO.SubjectRow.builder()
                        .subjectName(s.getSubjectName())
                        .avgCompletion(round1(average(modules.stream()
                                .map(SubjectProgressDTO.ModuleProgressDTO::getCompletionPercentage).toList())))
                        .avgTimeMinutes(round1(average(modules.stream()
                                .map(SubjectProgressDTO.ModuleProgressDTO::getAvgTimeSpentMinutes).toList())))
                        .modules(modules.size())
                        .build());
            }
            out.subjects(subjects);
        } catch (Exception e) {
            log.warn("[batch-summary] subject progress failed for batch {}: {}", batchId, e.getMessage());
            out.subjects(List.of());
        }

        try {
            List<BatchSummaryReportDTO.ActivityRow> activity = new ArrayList<>();
            for (LearnerActivityDataProjection p :
                    batchReportService.getBatchActivityData(filter, 0, ACTIVITY_ROWS, user).getContent()) {
                activity.add(BatchSummaryReportDTO.ActivityRow.builder()
                        .rank(p.getRank())
                        .userId(p.getUserId())
                        .fullName(p.getFullName())
                        .totalTimeMinutes(round1(p.getTotalTime()))
                        .dailyAvgMinutes(round1(p.getDailyAvgTime()))
                        .avgConcentration(round1(p.getAvgConcentration()))
                        .build());
            }
            out.activity(activity);
        } catch (Exception e) {
            log.warn("[batch-summary] activity leaderboard failed for batch {}: {}", batchId, e.getMessage());
            out.activity(List.of());
        }
    }

    private Map<String, String> learnerNames(List<String> ids) {
        Map<String, String> names = new HashMap<>();
        for (int i = 0; i < ids.size(); i += 1000) {
            try {
                for (Student s : studentRepository.findByUserIdIn(ids.subList(i, Math.min(ids.size(), i + 1000)))) {
                    if (StringUtils.hasText(s.getFullName())) names.putIfAbsent(s.getUserId(), s.getFullName());
                }
            } catch (Exception e) {
                log.warn("[batch-summary] learner names failed: {}", e.getMessage());
            }
        }
        return names;
    }

    private String subject(String assessmentName) {
        try {
            String s = subjectResolver.resolve(null, assessmentName);
            return StringUtils.hasText(s) && !subjectResolver.isPlaceholder(s) ? s : null;
        } catch (Exception e) {
            return null;
        }
    }

    static String band(Double avg) {
        if (avg == null) return BAND_NOT_ASSESSED;
        if (avg >= STRONG_FROM) return BAND_STRONG;
        if (avg >= AVERAGE_FROM) return BAND_AVERAGE;
        return BAND_WEAK;
    }

    // ── document ────────────────────────────────────────────────────────────────

    public String renderHtml(String instituteId, BatchSummaryReportRequest request, CustomUserDetails user) {
        return renderHtml(summarize(instituteId, request, user), null, batchAi(instituteId, request), request.getAiSections());
    }

    public byte[] renderPdf(String instituteId, BatchSummaryReportRequest request, CustomUserDetails user) {
        return toPdf(renderHtml(instituteId, request, user), request.getPackageSessionId());
    }

    /** The finished AI analysis of this report when AI sections were asked for, else null. */
    private BatchReportAiContent batchAi(String instituteId, BatchSummaryReportRequest request) {
        return nonNull(request.getAiSections()).isEmpty() ? null : batchReportAiService.content(instituteId, request);
    }

    private byte[] toPdf(String html, String batchId) {
        try (ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            HtmlConverter.convertToPdf(html, outputStream, new ConverterProperties());
            return outputStream.toByteArray();
        } catch (Exception e) {
            log.error("[batch-summary] PDF render failed for batch {}", batchId, e);
            throw new VacademyException("Could not create the PDF for this report");
        }
    }

    /**
     * The report document: an institute band, a hero result, stat tiles and one block per
     * enabled section, with inline SVG charts.
     *
     * @param child non-null for a parent copy: sections naming other learners are dropped and
     *              the hero, tiles and score histogram are about this learner.
     * @param ai    the AI analysis of the batch, or of this child on a parent copy; null for none
     */
    String renderHtml(BatchSummaryReportDTO r, BatchSummaryReportDTO.LearnerRow child,
                      BatchReportAiContent ai, List<String> aiSections) {
        String brand = brand(r);
        StringBuilder h = new StringBuilder(16_000);
        h.append("<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><style>").append(css(brand)).append("</style></head><body>");

        h.append("<table class=\"band\"><tr><td class=\"band-logo\">");
        if (StringUtils.hasText(r.getLogoUrl())) {
            h.append("<div class=\"logo-img\"><img src=\"").append(esc(r.getLogoUrl())).append("\" alt=\"\"/></div>");
        } else {
            h.append("<div class=\"logo\">").append(esc(initials(r.getInstituteName()))).append("</div>");
        }
        h.append("</td><td><div class=\"band-i1\">")
                .append(esc(r.getInstituteName())).append("</div><div class=\"band-i2\">")
                .append(child != null ? "Progress report" : "Batch report").append("</div></td><td class=\"band-r\"><div class=\"band-r1\">")
                .append(esc(child != null ? child.getFullName() : r.getBatchName())).append("</div><div class=\"band-r2\">")
                .append(esc(child != null ? joinNonBlank(" · ", r.getBatchName(), dateLabel(r)) : dateLabel(r)))
                .append("</div></td></tr></table><div class=\"body\">");

        if (child != null) appendChildHero(h, r, child);
        else appendBatchHero(h, r);

        List<String> sections = r.getSections() == null ? BatchReportSettingConfig.ALL_SECTIONS : r.getSections();
        for (String section : sections) {
            if (child != null && BatchReportSection.NAMES_LEARNERS.contains(section)) continue;
            switch (section) {
                case BatchReportSection.OVERVIEW -> appendTiles(h, r, child);
                case BatchReportSection.RESULTS -> appendResults(h, r, child, brand);
                case BatchReportSection.ASSESSMENTS -> appendAssessments(h, r, brand);
                case BatchReportSection.STRENGTHS -> appendStrengths(h, r);
                case BatchReportSection.SUBJECT_PROGRESS -> appendSubjects(h, r, brand);
                case BatchReportSection.TOP_PERFORMERS -> appendTopPerformers(h, r);
                case BatchReportSection.NEEDS_ATTENTION -> appendLearnerTable(h, "Needs attention",
                        "Under 40% first, then learners with no assessment attempt.", needsAttention(r), r);
                case BatchReportSection.LEARNER_RESULTS -> appendLearnerTable(h, "All learners",
                        "Every learner with their average assessment score.", nonNull(r.getLearners()), r);
                case BatchReportSection.ACTIVITY -> appendActivity(h, r, brand);
                case BatchReportSection.TIMELINE -> appendTimeline(h, r);
                case BatchReportSection.POINTS_BADGES -> appendPointsBadges(h, r, brand);
                default -> {
                }
            }
        }
        if (ai != null) appendAi(h, ai, nonNull(aiSections));
        h.append("</div><div class=\"foot\">").append(esc(joinNonBlank(" · ", r.getInstituteName(), r.getBatchName(), dateLabel(r))))
                .append("</div></body></html>");
        return h.toString();
    }

    private void appendAi(StringBuilder h, BatchReportAiContent ai, List<String> sections) {
        if (ai.getCoversFrom() != null && ai.getCoversTo() != null) {
            h.append("<div class=\"cap\" style=\"margin-bottom:6px\">The AI analysis below covers ")
                    .append(esc(ai.getCoversFrom().format(DATE_LABEL))).append(" to ")
                    .append(esc(ai.getCoversTo().format(DATE_LABEL))).append(".</div>");
        }
        if (sections.contains(BatchReportAiContent.AI_SUMMARY)
                && (StringUtils.hasText(ai.getHeadline()) || StringUtils.hasText(ai.getSummary()))) {
            h.append(block("AI summary", esc(StringUtils.hasText(ai.getHeadline()) ? ai.getHeadline() : "How it is going"), null,
                    StringUtils.hasText(ai.getSummary()) ? "<div class=\"ai-p\">" + esc(ai.getSummary()) + "</div>" : ""));
        }
        List<String> insights = nonNull(ai.getInsights()).stream().filter(StringUtils::hasText).toList();
        if (sections.contains(BatchReportAiContent.AI_INSIGHTS) && !insights.isEmpty()) {
            StringBuilder b = new StringBuilder("<ul class=\"ai-ul\">");
            insights.forEach(i -> b.append("<li>").append(esc(i)).append("</li>"));
            h.append(block("AI insights", "What we noticed", null, b.append("</ul>").toString()));
        }
        if (sections.contains(BatchReportAiContent.AI_RETEACH)) {
            appendAiItems(h, "Topics to teach again", nonNull(ai.getReteach()));
        }
        if (sections.contains(BatchReportAiContent.AI_NEXT_STEPS)) {
            appendAiItems(h, "Recommended next steps", nonNull(ai.getNextSteps()));
        }
    }

    private static void appendAiItems(StringBuilder h, String title, List<BatchReportAiContent.Item> items) {
        StringBuilder b = new StringBuilder();
        for (BatchReportAiContent.Item item : items) {
            if (item == null || !StringUtils.hasText(item.getSuggestion())) continue;
            String p = item.getPriority() == null ? "" : item.getPriority().trim().toUpperCase(Locale.ROOT);
            String tag = "HIGH".equals(p) ? "<span class=\"weak\">High</span>"
                    : "MEDIUM".equals(p) ? "<span class=\"avg\">Medium</span>"
                    : "LOW".equals(p) ? "<span class=\"strong\">Low</span>" : "";
            b.append("<table class=\"brow\"><tr><td><b>").append(esc(item.getArea())).append("</b><div class=\"ai-p\">")
                    .append(esc(item.getSuggestion())).append("</div></td><td class=\"bmeta\">").append(tag)
                    .append("</td></tr></table>");
        }
        if (b.length() > 0) h.append(block("AI insights", title, null, b.toString()));
    }

    private void appendBatchHero(StringBuilder h, BatchSummaryReportDTO r) {
        String headline;
        if (r.getEnrolledLearners() == 0) headline = "No learners yet";
        else if (r.getAvgScore() == null) headline = "No assessment attempts in these dates";
        else if (r.getAvgScore() >= STRONG_FROM) headline = "Strong results across the board";
        else if (r.getAvgScore() >= AVERAGE_FROM) headline = "Steady, with room to grow";
        else headline = "Scores need attention";
        String sub = r.getAssessmentsHeld() == 0 ? ""
                : r.getAssessmentsHeld() + (r.getAssessmentsHeld() == 1 ? " assessment, " : " assessments, ")
                + r.getTotalAttempts() + " attempts.";
        hero(h, esc(r.getBatchName() == null ? ALL_BATCHES_LABEL : r.getBatchName()), headline, sub,
                r.getAvgScore() == null ? "—" : Math.round(r.getAvgScore()) + "%", "average score",
                r.getParticipationRate(), r.getLearnersAssessed() + " of " + r.getEnrolledLearners() + " learners assessed");
    }

    private void appendChildHero(StringBuilder h, BatchSummaryReportDTO r, BatchSummaryReportDTO.LearnerRow c) {
        String headline;
        if (c.getAvgScore() == null) headline = "No assessment attempts in these dates";
        else if (r.getAvgScore() != null && c.getAvgScore() >= r.getAvgScore()) headline = "Above the batch average";
        else if (c.getAvgScore() >= STRONG_FROM) headline = "Good work";
        else headline = "Let us build on this";
        String sub = c.getAssessmentsTaken() + (c.getAssessmentsTaken() == 1 ? " assessment taken" : " assessments taken")
                + (r.getAvgScore() != null ? " · batch average " + pct(r.getAvgScore()) : "") + ".";
        hero(h, esc(firstName(c.getFullName())) + "&#8217;s progress", headline, sub,
                c.getAvgScore() == null ? "—" : Math.round(c.getAvgScore()) + "%", "average score",
                null, null);
    }

    private void hero(StringBuilder h, String kickerHtml, String headline, String sub, String big, String bigLabel,
                      Double track, String trackLabel) {
        h.append("<div class=\"hero\"><table class=\"hero-t\"><tr><td><div class=\"kicker\">").append(kickerHtml)
                .append("</div><div class=\"h1\">").append(esc(headline)).append("</div>");
        if (StringUtils.hasText(sub)) h.append("<div class=\"hero-p\">").append(esc(sub)).append("</div>");
        h.append("</td><td class=\"hero-r\"><div class=\"big\">").append(esc(big)).append("</div><div class=\"big-sub\">")
                .append(esc(bigLabel)).append("</div></td></tr></table>");
        if (track != null) {
            h.append("<div class=\"track-l\">").append(esc(trackLabel)).append("</div><div class=\"track\"><div class=\"track-f\" style=\"width:")
                    .append(Math.max(2, Math.min(100, Math.round(track)))).append("%\"></div></div>");
        }
        h.append("</div>");
    }

    private void appendTiles(StringBuilder h, BatchSummaryReportDTO r, BatchSummaryReportDTO.LearnerRow child) {
        h.append("<table class=\"tiles\"><tr>");
        if (child != null) {
            h.append(tile(pct(child.getAvgScore()), "average score", scoreColor(child.getAvgScore())))
                    .append(tile(String.valueOf(child.getAssessmentsTaken()), "assessments taken", BatchReportCharts.INK))
                    .append(tile(pct(r.getAvgScore()), "batch average", BatchReportCharts.INK))
                    .append(tile(String.valueOf(r.getAssessmentsHeld()), "assessments held", BatchReportCharts.INK));
        } else {
            h.append(tile(String.valueOf(r.getEnrolledLearners()), "learners", BatchReportCharts.INK))
                    .append(tile(pct(r.getParticipationRate()), "took an assessment", BatchReportCharts.INK))
                    .append(tile(String.valueOf(r.getAssessmentsHeld()), "assessments held", BatchReportCharts.INK))
                    .append(r.getPackageSessionId() != null
                            ? tile(pct(r.getAvgCourseCompletion()), "course completion", BatchReportCharts.INK)
                            : tile(String.valueOf(r.getTotalAttempts()), "attempts", BatchReportCharts.INK));
        }
        h.append("</tr></table>");
    }

    private void appendResults(StringBuilder h, BatchSummaryReportDTO r, BatchSummaryReportDTO.LearnerRow child, String brand) {
        String donut = BatchReportCharts.donut(List.of(
                        new BatchReportCharts.Slice("60% and above", r.getStrongLearners(), BatchReportCharts.GOOD),
                        new BatchReportCharts.Slice("40 to 60%", r.getAverageLearners(), BatchReportCharts.WARN),
                        new BatchReportCharts.Slice("Under 40%", r.getWeakLearners(), BatchReportCharts.BAD),
                        new BatchReportCharts.Slice("Not assessed", r.getNotAssessedLearners(), BatchReportCharts.NEUTRAL)),
                pct(r.getAvgScore()), "average", 140);
        long enrolled = Math.max(r.getEnrolledLearners(), 1);
        String legend = "<table class=\"legend\">"
                + legendRow("60% and above", r.getStrongLearners(), enrolled, BatchReportCharts.GOOD)
                + legendRow("40 to 60%", r.getAverageLearners(), enrolled, BatchReportCharts.WARN)
                + legendRow("Under 40%", r.getWeakLearners(), enrolled, BatchReportCharts.BAD)
                + legendRow("Not assessed", r.getNotAssessedLearners(), enrolled, BatchReportCharts.NEUTRAL)
                + "</table>";

        int[] counts = new int[10];
        for (BatchSummaryReportDTO.LearnerRow l : nonNull(r.getLearners())) {
            if (l.getAvgScore() != null) counts[BatchReportCharts.bucketOf(l.getAvgScore())]++;
        }
        boolean placed = child != null && child.getAvgScore() != null;
        int mine = placed ? BatchReportCharts.bucketOf(child.getAvgScore()) : -1;
        String pill = placed ? firstName(child.getFullName()) + " · " + Math.round(child.getAvgScore()) + "%" : null;
        String histogram = BatchReportCharts.histogram(counts, mine, pill, brand, 330);

        h.append("<table class=\"cols\"><tr><td class=\"col\">")
                .append(block("Score bands", esc(r.getStrongLearners() + " of " + r.getEnrolledLearners() + " learners at 60% or more"),
                        "Learners by their average assessment score.",
                        "<table class=\"donut\"><tr><td class=\"donut-c\">" + donut + "</td><td>" + legend + "</td></tr></table>"))
                .append("</td><td class=\"col-gap\"></td><td class=\"col\">")
                .append(block("Where learners stand",
                        child != null ? "Where " + esc(firstName(child.getFullName())) + " stands" : "Spread of scores",
                        child != null ? "Learners in each score range. Other learners are counted, never named."
                                : "Learners in each score range.",
                        histogram))
                .append("</td></tr></table>");
    }

    private void appendAssessments(StringBuilder h, BatchSummaryReportDTO r, String brand) {
        List<BatchSummaryReportDTO.AssessmentRow> rows = nonNull(r.getAssessments());
        if (rows.isEmpty()) {
            h.append(block("Assessments", "No assessment attempts in these dates", null, ""));
            return;
        }
        List<BatchSummaryReportDTO.AssessmentRow> recent = rows.size() > 12 ? rows.subList(rows.size() - 12, rows.size()) : rows;
        List<BatchReportCharts.Point> points = new ArrayList<>();
        for (BatchSummaryReportDTO.AssessmentRow a : recent) {
            points.add(new BatchReportCharts.Point(shortDate(a.getDate()), a.getAvgScore() == null ? 0 : a.getAvgScore()));
        }
        StringBuilder body = new StringBuilder(BatchReportCharts.trend(points, brand, 660));
        List<BatchSummaryReportDTO.SubjectScoreRow> subjects = nonNull(r.getSubjectScores());
        if (!subjects.isEmpty()) {
            body.append("<div class=\"sub-h\">By subject</div>");
            for (BatchSummaryReportDTO.SubjectScoreRow s : subjects) {
                body.append(bar(s.getSubject(), s.getAssessments() + (s.getAssessments() == 1 ? " assessment" : " assessments")
                        + " · <b>" + pct(s.getAvgScore()) + "</b>", s.getAvgScore(), 100, scoreColor(s.getAvgScore())));
            }
        }
        body.append("<div class=\"sub-h\">Each assessment</div>");
        for (BatchSummaryReportDTO.AssessmentRow a : recent) {
            body.append(bar(a.getName(), esc(shortDate(a.getDate())) + " · " + a.getAttempts() + " attempts · <b>"
                    + pct(a.getAvgScore()) + "</b>", a.getAvgScore(), 100, scoreColor(a.getAvgScore())));
        }
        BatchSummaryReportDTO.AssessmentRow best = recent.stream()
                .max(Comparator.comparing(BatchSummaryReportDTO.AssessmentRow::getAvgScore, Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElse(recent.get(0));
        h.append(block("Assessments", "Best result: " + esc(best.getName()) + " at " + pct(best.getAvgScore()),
                "Average score in each assessment, in date order.", body.toString()));
    }

    private void appendStrengths(StringBuilder h, BatchSummaryReportDTO r) {
        List<BatchSummaryReportDTO.TopicRow> topics = nonNull(r.getTopics()).stream()
                .filter(t -> t.getAccuracy() != null && t.getQuestions() > 0).toList();
        if (topics.isEmpty()) {
            h.append(block("Strengths and weaknesses", "No analysed attempts in these dates",
                    "Topic accuracy appears once assessment attempts are analysed.", ""));
            return;
        }
        List<BatchSummaryReportDTO.TopicRow> strong = topics.stream().filter(t -> t.getAccuracy() >= STRONG_FROM)
                .sorted(Comparator.comparing(BatchSummaryReportDTO.TopicRow::getAccuracy).reversed()
                        .thenComparing(Comparator.comparingInt(BatchSummaryReportDTO.TopicRow::getQuestions).reversed()))
                .limit(6).toList();
        List<BatchSummaryReportDTO.TopicRow> weak = topics.stream().filter(t -> t.getAccuracy() < STRONG_FROM)
                .sorted(Comparator.comparing(BatchSummaryReportDTO.TopicRow::getAccuracy)
                        .thenComparing(Comparator.comparingInt(BatchSummaryReportDTO.TopicRow::getQuestions).reversed()))
                .limit(6).toList();
        String body = "<table class=\"cols\"><tr><td class=\"col\"><div class=\"sub-h\">Strengths</div>" + topicBars(strong, "None yet.")
                + "</td><td class=\"col-gap\"></td><td class=\"col\"><div class=\"sub-h\">Needs work</div>" + topicBars(weak, "None.")
                + "</td></tr></table>";
        long strongCount = topics.stream().filter(t -> t.getAccuracy() >= STRONG_FROM).count();
        h.append(block("Strengths and weaknesses", strongCount + " strong, " + (topics.size() - strongCount) + " to work on",
                "Questions answered correctly in each topic across the batch. 60% or above is a strength.", body));
    }

    private static String topicBars(List<BatchSummaryReportDTO.TopicRow> rows, String empty) {
        if (rows.isEmpty()) return "<div class=\"cap\">" + empty + "</div>";
        StringBuilder s = new StringBuilder();
        for (BatchSummaryReportDTO.TopicRow t : rows) {
            s.append(bar(t.getTopic(), t.getCorrect() + "/" + t.getQuestions() + " · <b>" + pct(t.getAccuracy()) + "</b>",
                    t.getAccuracy(), 100, scoreColor(t.getAccuracy())));
        }
        return s.toString();
    }

    private void appendSubjects(StringBuilder h, BatchSummaryReportDTO r, String brand) {
        if (r.getPackageSessionId() == null) return;
        List<BatchSummaryReportDTO.SubjectRow> subjects = nonNull(r.getSubjects());
        if (subjects.isEmpty()) {
            h.append(block("Course progress", "No course progress yet", null, ""));
            return;
        }
        BatchSummaryReportDTO.SubjectRow top = subjects.stream()
                .max(Comparator.comparing(BatchSummaryReportDTO.SubjectRow::getAvgCompletion,
                        Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElse(subjects.get(0));
        StringBuilder bars = new StringBuilder();
        for (BatchSummaryReportDTO.SubjectRow s : subjects) {
            bars.append(bar(s.getSubjectName(), esc(minutes(s.getAvgTimeMinutes())) + " · <b>" + pct(s.getAvgCompletion()) + "</b>",
                    s.getAvgCompletion(), 100, brand));
        }
        h.append(block("Course progress", "Furthest along in " + esc(top.getSubjectName()),
                "Average completion and time per learner in each subject.", bars.toString()));
    }

    private void appendTopPerformers(StringBuilder h, BatchSummaryReportDTO r) {
        List<BatchSummaryReportDTO.LearnerRow> top = nonNull(r.getLearners()).stream()
                .filter(l -> l.getAvgScore() != null).limit(HIGHLIGHT_ROWS).toList();
        if (top.isEmpty()) {
            h.append(block("Top performers", "No assessment scores yet", null, ""));
            return;
        }
        StringBuilder bars = new StringBuilder();
        for (BatchSummaryReportDTO.LearnerRow l : top) {
            bars.append(bar(l.getFullName(), "<b>" + pct(l.getAvgScore()) + "</b>", l.getAvgScore(), 100, scoreColor(l.getAvgScore())));
        }
        h.append(block("Top performers", esc(top.get(0).getFullName()) + " leads with " + pct(top.get(0).getAvgScore()),
                "Highest average assessment scores.", bars.toString()));
    }

    private void appendLearnerTable(StringBuilder h, String title, String lede, List<BatchSummaryReportDTO.LearnerRow> rows,
                                    BatchSummaryReportDTO r) {
        if (rows.isEmpty()) {
            h.append(block(title, "Nobody to show", null, ""));
            return;
        }
        StringBuilder t = new StringBuilder("<table class=\"grid\"><tr><th>Learner</th><th class=\"num\">Average score</th>")
                .append("<th class=\"num\">Assessments</th><th>Band</th></tr>");
        for (BatchSummaryReportDTO.LearnerRow l : rows) {
            t.append("<tr><td>").append(esc(l.getFullName())).append("</td><td class=\"num\">")
                    .append(pct(l.getAvgScore())).append("</td><td class=\"num\">")
                    .append(l.getAssessmentsTaken()).append("</td><td>").append(bandLabel(l.getBand())).append("</td></tr>");
        }
        t.append("</table>");
        if (r.isLearnersTruncated() && rows == r.getLearners()) {
            t.append("<div class=\"cap\">Only the first ").append(MAX_LEARNERS).append(" learners are counted.</div>");
        }
        h.append(block(title, rows.size() + (rows.size() == 1 ? " learner" : " learners"), lede, t.toString()));
    }

    private void appendActivity(StringBuilder h, BatchSummaryReportDTO r, String brand) {
        if (r.getPackageSessionId() == null) return;
        List<BatchSummaryReportDTO.ActivityRow> rows = nonNull(r.getActivity());
        if (rows.isEmpty()) {
            h.append(block("Most active", "No learning activity in these dates", null, ""));
            return;
        }
        double max = rows.stream().map(BatchSummaryReportDTO.ActivityRow::getTotalTimeMinutes)
                .filter(Objects::nonNull).mapToDouble(Double::doubleValue).max().orElse(1);
        StringBuilder bars = new StringBuilder();
        for (BatchSummaryReportDTO.ActivityRow a : rows) {
            String meta = (a.getAvgConcentration() != null ? Math.round(a.getAvgConcentration()) + "% focus · " : "")
                    + "<b>" + esc(minutes(a.getTotalTimeMinutes())) + "</b>";
            bars.append(bar(a.getFullName(), meta, a.getTotalTimeMinutes(), Math.max(max, 1), brand));
        }
        h.append(block("Most active", esc(rows.get(0).getFullName()) + " spent the most time learning",
                "Time spent learning in the selected dates.", bars.toString()));
    }

    private void appendTimeline(StringBuilder h, BatchSummaryReportDTO r) {
        BatchSummaryReportDTO.Timeline timeline = r.getTimeline();
        if (timeline == null || nonNull(timeline.getPeriods()).isEmpty()) return;
        List<BatchSummaryReportDTO.TimelinePeriod> periods = timeline.getPeriods();
        boolean anyPoints = periods.stream().anyMatch(p -> p.getPoints() != 0 || p.getBadges() != 0);
        StringBuilder t = new StringBuilder("<table class=\"grid\"><tr><th>")
                .append("DAY".equals(timeline.getGranularity()) ? "Day" : "WEEK".equals(timeline.getGranularity()) ? "Week" : "Month")
                .append("</th><th class=\"num\">Learners active</th><th class=\"num\">Time learning</th>")
                .append("<th class=\"num\">Average score</th><th class=\"num\">Class attendance</th>");
        if (anyPoints) t.append("<th class=\"num\">Points</th><th class=\"num\">Badges</th>");
        t.append("</tr>");
        double totalMinutes = 0;
        for (BatchSummaryReportDTO.TimelinePeriod p : periods) {
            totalMinutes += p.getTotalMinutes() == null ? 0 : p.getTotalMinutes();
            t.append("<tr><td>").append(esc(shortDate(p.getStart())));
            if (!p.getStart().equals(p.getEnd())) t.append(" to ").append(esc(shortDate(p.getEnd())));
            t.append("</td><td class=\"num\">").append(p.getActiveLearners())
                    .append("</td><td class=\"num\">").append(esc(minutes(p.getTotalMinutes())))
                    .append("</td><td class=\"num\">").append(p.getAttempts() == 0 ? "—" : pct(p.getAvgScore()))
                    .append("</td><td class=\"num\">").append(p.getClassesHeld() == 0 ? "—" : pct(p.getAttendancePct()))
                    .append("</td>");
            if (anyPoints) {
                t.append("<td class=\"num\">").append(p.getPoints()).append("</td><td class=\"num\">")
                        .append(p.getBadges()).append("</td>");
            }
            t.append("</tr>");
        }
        t.append("</table>");
        h.append(block("Timeline progress", esc(minutes(totalMinutes)) + " of learning in these dates",
                "How the batch moved over the selected dates.", t.toString()));
    }

    private void appendPointsBadges(StringBuilder h, BatchSummaryReportDTO r, String brand) {
        BatchSummaryReportDTO.Gamification g = r.getGamification();
        if (g == null || (g.getTotalPoints() == 0 && g.getBadgesAwarded() == 0)) return;
        StringBuilder body = new StringBuilder();
        List<BatchSummaryReportDTO.EarnerRow> earners = nonNull(g.getTopEarners());
        double max = earners.stream().mapToDouble(BatchSummaryReportDTO.EarnerRow::getPoints).max().orElse(1);
        for (BatchSummaryReportDTO.EarnerRow e : earners) {
            body.append(bar(e.getFullName(), "<b>" + e.getPoints() + " pts</b>", (double) e.getPoints(), Math.max(max, 1), brand));
        }
        List<BatchSummaryReportDTO.BadgeRow> badges = nonNull(g.getTopBadges());
        if (!badges.isEmpty()) {
            body.append("<table class=\"grid\"><tr><th>Badge</th><th class=\"num\">Awarded</th></tr>");
            for (BatchSummaryReportDTO.BadgeRow b : badges) {
                body.append("<tr><td>").append(esc(b.getName())).append("</td><td class=\"num\">")
                        .append(b.getAwards()).append("</td></tr>");
            }
            body.append("</table>");
        }
        h.append(block("Points and badges",
                g.getTotalPoints() + " points and " + g.getBadgesAwarded() + (g.getBadgesAwarded() == 1 ? " badge" : " badges"),
                "Earned in the selected dates.", body.toString()));
    }

    // ── document pieces ──

    private static String block(String tag, String headHtml, String lede, String body) {
        return "<div class=\"block\"><div class=\"tag\">" + esc(tag) + "</div><div class=\"h2\">" + headHtml + "</div>"
                + (lede == null ? "" : "<div class=\"lede\">" + esc(lede) + "</div>") + body + "</div>";
    }

    private static String bar(String label, String metaHtml, Double value, double max, String color) {
        long w = value == null ? 0 : Math.max(2, Math.min(100, Math.round(value * 100 / max)));
        return "<table class=\"brow\"><tr><td class=\"bname\">" + esc(label) + "</td><td class=\"bmeta\">" + metaHtml
                + "</td></tr></table><div class=\"bar\"><div class=\"bar-f\" style=\"width:" + w + "%;background:" + color
                + "\"></div></div>";
    }

    private static String legendRow(String label, long count, long enrolled, String color) {
        return "<tr><td class=\"sw-c\"><div class=\"sw\" style=\"background:" + color + "\"></div></td><td>" + label
                + "</td><td class=\"num\"><b>" + count + "</b></td><td class=\"num muted\">"
                + pct(round1(count * 100.0 / enrolled)) + "</td></tr>";
    }

    private static String tile(String value, String label, String color) {
        return "<td class=\"tile\"><div class=\"tile-v\" style=\"color:" + color + "\">" + esc(value)
                + "</div><div class=\"tile-l\">" + esc(label) + "</div></td>";
    }

    private static String scoreColor(Double v) {
        if (v == null) return BatchReportCharts.MUTED;
        return v >= STRONG_FROM ? BatchReportCharts.GOOD : v >= AVERAGE_FROM ? BatchReportCharts.WARN : BatchReportCharts.BAD;
    }

    private static String bandLabel(String band) {
        if (BAND_STRONG.equals(band)) return "<span class=\"strong\">60% and above</span>";
        if (BAND_AVERAGE.equals(band)) return "<span class=\"avg\">40 to 60%</span>";
        if (BAND_WEAK.equals(band)) return "<span class=\"weak\">Under 40%</span>";
        return "<span class=\"na\">Not assessed</span>";
    }

    private static String shortDate(String isoDate) {
        try {
            return java.time.LocalDate.parse(isoDate).format(SHORT_DATE);
        } catch (Exception e) {
            return isoDate == null ? "" : isoDate;
        }
    }

    private static String css(String brand) {
        String soft = tint(brand, 0.85), softer = tint(brand, 0.94);
        return "@page{size:A4;margin:0;}"
                + "body{font-family:Helvetica,Arial,sans-serif;color:#1f2937;font-size:11px;margin:0;}"
                + "table{border-collapse:collapse;width:100%;}td{vertical-align:top;}"
                + ".band{background:" + brand + ";color:#ffffff;}.band td{padding:18px 0;vertical-align:middle;}"
                + ".band-logo{width:96px;padding-left:32px !important;}"
                + ".logo-img{width:52px;height:52px;padding:4px;border-radius:8px;background:#ffffff;text-align:center;}"
                + ".logo-img img{max-width:52px;max-height:52px;}"
                + ".logo{width:42px;height:42px;line-height:42px;border-radius:8px;background:#ffffff;color:" + brand
                + ";font-weight:bold;font-size:16px;text-align:center;}"
                + ".band-i1{font-size:14px;font-weight:bold;}.band-i2{font-size:10px;}"
                + ".band-r{text-align:right;padding-right:32px !important;}.band-r1{font-size:15px;font-weight:bold;}.band-r2{font-size:10px;}"
                + ".body{padding:18px 32px 8px 32px;}"
                + ".hero{border:1px solid " + soft + ";background:" + softer + ";border-radius:12px;padding:16px 18px;margin-bottom:12px;}"
                + ".hero-t td{vertical-align:middle;}.hero-r{text-align:right;width:150px;}"
                + ".kicker{font-size:9px;font-weight:bold;letter-spacing:1px;text-transform:uppercase;color:" + brand + ";}"
                + ".h1{font-size:22px;font-weight:bold;color:#111827;margin-top:2px;}.hero-p{font-size:11px;color:#4b5563;margin-top:3px;}"
                + ".big{font-size:40px;font-weight:bold;color:" + brand + ";line-height:1;}.big-sub{font-size:10px;color:#6b7280;margin-top:3px;}"
                + ".track-l{font-size:10px;color:#4b5563;margin-top:10px;}"
                + ".track{height:7px;background:#ffffff;border:1px solid #e5e7eb;border-radius:4px;margin-top:4px;}"
                + ".track-f{height:7px;background:" + brand + ";border-radius:4px;}"
                + ".tiles{margin-bottom:12px;}.tiles td{border:1px solid #e5e7eb;padding:10px 12px;width:25%;}"
                + ".tile-v{font-size:20px;font-weight:bold;}.tile-l{font-size:10px;color:#6b7280;margin-top:2px;}"
                + ".block{border:1px solid #e5e7eb;border-radius:12px;padding:12px 14px;margin-bottom:12px;page-break-inside:avoid;}"
                + ".tag{font-size:8.5px;font-weight:bold;letter-spacing:1px;text-transform:uppercase;color:" + brand + ";}"
                + ".h2{font-size:14px;font-weight:bold;color:#111827;margin:2px 0 2px 0;}.lede{font-size:10px;color:#6b7280;margin-bottom:8px;}"
                + ".sub-h{font-size:10px;font-weight:bold;color:#374151;margin:10px 0 2px 0;}"
                + ".cols .col{width:49%;}.col-gap{width:2%;}"
                + ".donut td{vertical-align:middle;}.donut-c{width:150px;}"
                + ".legend td{padding:4px 2px;font-size:11px;}.sw-c{width:16px;}.sw{width:10px;height:10px;border-radius:2px;}"
                + ".num{text-align:right;}.muted{color:#6b7280;}"
                + ".brow td{padding:4px 0 2px 0;font-size:11px;}.bname{color:#374151;}.bmeta{text-align:right;color:#6b7280;white-space:nowrap;}"
                + ".bar{height:7px;background:#f1f5f9;border-radius:4px;margin-bottom:4px;}.bar-f{height:7px;border-radius:4px;}"
                + ".grid th,.grid td{padding:6px 8px;text-align:left;border-bottom:1px solid #e5e7eb;font-size:10.5px;}"
                + ".grid th{background:#f8fafc;color:#374151;font-size:10px;}.grid td.num,.grid th.num{text-align:right;}"
                + ".strong{color:#15803d;font-weight:bold;}.avg{color:#b45309;font-weight:bold;}.weak{color:#b91c1c;font-weight:bold;}.na{color:#6b7280;}"
                + ".ai-p{font-size:11px;color:#374151;line-height:1.5;}.ai-ul{margin:4px 0 0 0;padding-left:16px;}"
                + ".ai-ul li{font-size:11px;color:#374151;line-height:1.5;margin-bottom:4px;}"
                + ".cap{font-size:9.5px;color:#6b7280;margin-top:6px;}"
                + ".foot{padding:8px 32px 18px 32px;font-size:9px;color:#9ca3af;}";
    }

    private static String brand(BatchSummaryReportDTO r) {
        String c = r.getBrandColor();
        return c != null && c.matches("#[0-9a-fA-F]{6}") ? c : DEFAULT_BRAND;
    }

    private static String tint(String hex, double amount) {
        int n = Integer.parseInt(hex.substring(1), 16);
        int red = (n >> 16) & 255, green = (n >> 8) & 255, blue = n & 255;
        return String.format("#%02x%02x%02x",
                Math.round(red + (255 - red) * amount),
                Math.round(green + (255 - green) * amount),
                Math.round(blue + (255 - blue) * amount));
    }

    private static String initials(String name) {
        if (!StringUtils.hasText(name)) return "R";
        StringBuilder s = new StringBuilder();
        for (String w : name.trim().split("\\s+")) {
            if (!w.isEmpty() && s.length() < 2) s.append(Character.toUpperCase(w.charAt(0)));
        }
        return s.toString();
    }

    private static String firstName(String full) {
        if (!StringUtils.hasText(full)) return "Your child";
        return full.trim().split("\\s+")[0];
    }

    /** Short email-safe body; the full report with charts travels as the PDF attachment. */
    private String emailBody(BatchSummaryReportDTO r, BatchSummaryReportDTO.LearnerRow child) {
        String brand = brand(r);
        StringBuilder h = new StringBuilder("<div style=\"font-family:Helvetica,Arial,sans-serif;color:#1f2937;font-size:14px;max-width:560px;\">");
        h.append("<div style=\"background:").append(brand).append(";color:#ffffff;padding:16px 20px;border-radius:10px 10px 0 0;\">");
        if (StringUtils.hasText(r.getLogoUrl())) {
            h.append("<img src=\"").append(esc(r.getLogoUrl()))
                    .append("\" alt=\"\" style=\"max-height:40px;max-width:140px;background:#ffffff;border-radius:6px;padding:4px;margin-bottom:8px;\"/>");
        }
        h.append("<div style=\"font-size:16px;font-weight:bold;\">").append(esc(r.getInstituteName())).append("</div>")
                .append("<div style=\"font-size:12px;\">").append(esc(joinNonBlank(" · ", r.getBatchName(), dateLabel(r)))).append("</div></div>")
                .append("<div style=\"border:1px solid #e5e7eb;border-top:0;padding:18px 20px;border-radius:0 0 10px 10px;\">");
        if (child != null) {
            h.append("<p>Here is the progress report for <b>").append(esc(child.getFullName())).append("</b>.</p>")
                    .append("<table style=\"border-collapse:collapse;margin:8px 0 14px 0;\"><tr>")
                    .append(emailStat(pct(child.getAvgScore()), "average score", scoreColor(child.getAvgScore())))
                    .append(emailStat(String.valueOf(child.getAssessmentsTaken()), "assessments taken", BatchReportCharts.INK))
                    .append(emailStat(pct(r.getAvgScore()), "batch average", BatchReportCharts.INK))
                    .append("</tr></table>");
        } else {
            h.append("<p>Here is the batch report for <b>").append(esc(r.getBatchName())).append("</b>.</p>")
                    .append("<table style=\"border-collapse:collapse;margin:8px 0 14px 0;\"><tr>")
                    .append(emailStat(pct(r.getAvgScore()), "average score", scoreColor(r.getAvgScore())))
                    .append(emailStat(String.valueOf(r.getAssessmentsHeld()), "assessments", BatchReportCharts.INK))
                    .append(emailStat(pct(r.getParticipationRate()), "took an assessment", brand))
                    .append("</tr></table>");
        }
        h.append("<p style=\"color:#6b7280;font-size:13px;\">The full report with charts is attached as a PDF.</p></div></div>");
        return h.toString();
    }

    private static String emailStat(String value, String label, String color) {
        return "<td style=\"padding:0 22px 0 0;\"><div style=\"font-size:22px;font-weight:bold;color:" + color + ";\">" + esc(value)
                + "</div><div style=\"font-size:11px;color:#6b7280;\">" + esc(label) + "</div></td>";
    }

    // ── sending ─────────────────────────────────────────────────────────────────

    public BatchSummaryReportDTO.SendResult send(String instituteId, BatchSummaryReportRequest request,
                                                 CustomUserDetails user) {
        String audience = request.getAudience() == null ? "" : request.getAudience().trim().toUpperCase(Locale.ROOT);
        if (!AUDIENCE_TEACHERS.equals(audience) && !AUDIENCE_PARENTS.equals(audience)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "audience must be TEACHERS or PARENTS");
        }
        if (!StringUtils.hasText(request.getPackageSessionId())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Pick a batch to send the report");
        }
        String channel = request.getChannel() == null ? CHANNEL_EMAIL : request.getChannel().trim().toUpperCase(Locale.ROOT);
        if (!CHANNEL_EMAIL.equals(channel) && !CHANNEL_WHATSAPP.equals(channel)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "channel must be EMAIL or WHATSAPP");
        }
        if (CHANNEL_WHATSAPP.equals(channel) && !StringUtils.hasText(request.getTemplateName())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Pick a WhatsApp template");
        }
        Template emailTemplate = CHANNEL_EMAIL.equals(channel) ? emailTemplate(instituteId, request) : null;
        BatchSummaryReportDTO report = summarize(instituteId, request, user);
        // Parents get their own child's AI report, teachers the batch analysis.
        Ai ai = nonNull(request.getAiSections()).isEmpty() ? Ai.NONE
                : AUDIENCE_TEACHERS.equals(audience) ? new Ai(request.getAiSections(), batchAi(instituteId, request), Map.of())
                : new Ai(request.getAiSections(), null, batchReportAiService.learnerContent(instituteId, request,
                        nonNull(report.getLearners()).stream().map(BatchSummaryReportDTO.LearnerRow::getUserId)
                                .filter(Objects::nonNull).toList()));
        if (CHANNEL_WHATSAPP.equals(channel)) {
            return AUDIENCE_TEACHERS.equals(audience)
                    ? whatsAppTeachers(instituteId, report, request, ai)
                    : whatsAppParents(instituteId, report, request, ai);
        }
        String subjectSuffix = joinNonBlank(" · ", report.getBatchName(), dateLabel(report));
        return AUDIENCE_TEACHERS.equals(audience)
                ? sendToTeachers(instituteId, report, subjectSuffix, emailTemplate, request, ai)
                : sendToParents(instituteId, report, subjectSuffix, emailTemplate, request, ai);
    }

    /** The AI part of the copies being sent: the batch analysis, or each learner's own. */
    private record Ai(List<String> sections, BatchReportAiContent batch, Map<String, BatchReportAiContent> byLearner) {
        static final Ai NONE = new Ai(List.of(), null, Map.of());

        void noteMissing(List<String> notes, List<BatchSummaryReportDTO.LearnerRow> learners) {
            if (sections.isEmpty()) return;
            long missing = learners.stream().filter(l -> !byLearner.containsKey(l.getUserId())).count();
            if (missing > 0) {
                notes.add(missing + " learner(s) have no AI report for this batch and these dates, so their copy has no AI part.");
            }
        }
    }

    /** The picked email template, checked against the institute; null when none was picked. */
    private Template emailTemplate(String instituteId, BatchSummaryReportRequest request) {
        if (!StringUtils.hasText(request.getEmailTemplateId())) return null;
        Template template = templateRepository.findById(request.getEmailTemplateId())
                .filter(t -> instituteId.equals(t.getInstituteId()) && CHANNEL_EMAIL.equalsIgnoreCase(t.getType()))
                .orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "Email template not found"));
        if (!StringUtils.hasText(template.getContent())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "This email template has no content");
        }
        return template;
    }

    // ── WhatsApp: the picked template, the report PDF as its document header ────

    private BatchSummaryReportDTO.SendResult whatsAppTeachers(String instituteId, BatchSummaryReportDTO report,
                                                              BatchSummaryReportRequest request, Ai ai) {
        List<String> teacherIds = facultyMappingRepository
                .findRealTeachersByPackageSessionId(report.getPackageSessionId()).stream()
                .map(FacultySubjectPackageSessionMapping::getUserId)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        List<String> notes = new ArrayList<>();
        if (teacherIds.isEmpty()) {
            notes.add("No teachers are assigned to this batch.");
            return BatchSummaryReportDTO.SendResult.builder().audience(AUDIENCE_TEACHERS).notes(notes).build();
        }
        boolean india = defaultsToIndia(instituteId);
        String pdfUrl = uploadPdf(toPdf(renderHtml(report, null, ai.batch(), ai.sections()), report.getPackageSessionId()),
                fileName(report.getBatchName(), "batch-report"));
        if (pdfUrl == null) {
            notes.add("The report PDF could not be uploaded, so nothing was sent.");
            return BatchSummaryReportDTO.SendResult.builder().audience(AUDIENCE_TEACHERS)
                    .skipped(teacherIds.size()).notes(notes).build();
        }
        List<UnifiedSendRequest.Recipient> recipients = new ArrayList<>();
        int noPhone = 0;
        for (UserDTO teacher : authService.getUsersFromAuthServiceByUserIds(teacherIds)) {
            String phone = teacher == null ? null : PhoneCountryUtil.normalizePhone(teacher.getMobileNumber(), india);
            if (!StringUtils.hasText(phone)) {
                noPhone++;
                continue;
            }
            recipients.add(UnifiedSendRequest.Recipient.builder()
                    .phone(phone)
                    .userId(teacher.getId())
                    .name(teacher.getFullName())
                    .variables(templateVariables(report, null, teacher.getFullName(), pdfUrl))
                    .build());
        }
        if (noPhone > 0) notes.add(noPhone + " teacher(s) have no mobile number.");
        return whatsAppSend(instituteId, report, request, recipients, AUDIENCE_TEACHERS, noPhone, notes);
    }

    private BatchSummaryReportDTO.SendResult whatsAppParents(String instituteId, BatchSummaryReportDTO report,
                                                             BatchSummaryReportRequest request, Ai ai) {
        List<BatchSummaryReportDTO.LearnerRow> learners = nonNull(report.getLearners());
        Map<String, Student> students = new LinkedHashMap<>();
        List<String> ids = learners.stream().map(BatchSummaryReportDTO.LearnerRow::getUserId)
                .filter(Objects::nonNull).toList();
        if (!ids.isEmpty()) {
            for (Student s : studentRepository.findByUserIdIn(ids)) {
                // A learner can have several student rows; keep the one that carries a parent mobile.
                Student existing = students.get(s.getUserId());
                if (existing == null || parentMobiles(existing).isEmpty()) students.put(s.getUserId(), s);
            }
        }
        boolean india = defaultsToIndia(instituteId);
        Map<BatchSummaryReportDTO.LearnerRow, Set<String>> targets = new LinkedHashMap<>();
        for (BatchSummaryReportDTO.LearnerRow learner : learners) {
            Student student = students.get(learner.getUserId());
            Set<String> phones = new LinkedHashSet<>();
            if (student != null) {
                for (String raw : parentMobiles(student)) {
                    String phone = PhoneCountryUtil.normalizePhone(raw, india);
                    if (StringUtils.hasText(phone)) phones.add(phone);
                }
            }
            if (!phones.isEmpty()) targets.put(learner, phones);
        }
        int noPhone = learners.size() - targets.size();
        List<String> notes = new ArrayList<>();
        if (noPhone > 0) notes.add(noPhone + " learner(s) have no parent mobile number on their profile.");
        ai.noteMissing(notes, List.copyOf(targets.keySet()));
        if (report.isLearnersTruncated()) notes.add("Only the first " + MAX_LEARNERS + " learners were included.");

        if (targets.size() > ASYNC_SEND_THRESHOLD) {
            batchReportSendRunner.run(report.getPackageSessionId(), () -> {
                BatchSummaryReportDTO.SendResult result =
                        whatsAppParentsNow(instituteId, report, request, ai, targets, 0, new ArrayList<>());
                log.info("[batch-summary] WhatsApp to parents of batch {}: sent {}, not sent {}, {}",
                        report.getPackageSessionId(), result.getSent(), result.getSkipped(), result.getNotes());
            });
            notes.add(0, STILL_SENDING);
            return BatchSummaryReportDTO.SendResult.builder().audience(AUDIENCE_PARENTS)
                    .sent(targets.size()).skipped(noPhone).queued(true).notes(notes).build();
        }
        return whatsAppParentsNow(instituteId, report, request, ai, targets, noPhone, notes);
    }

    private BatchSummaryReportDTO.SendResult whatsAppParentsNow(String instituteId, BatchSummaryReportDTO report,
                                                                BatchSummaryReportRequest request, Ai ai,
                                                                Map<BatchSummaryReportDTO.LearnerRow, Set<String>> targets,
                                                                int skipped, List<String> notes) {
        List<UnifiedSendRequest.Recipient> recipients = new ArrayList<>();
        int failed = 0;
        for (Map.Entry<BatchSummaryReportDTO.LearnerRow, Set<String>> target : targets.entrySet()) {
            BatchSummaryReportDTO.LearnerRow learner = target.getKey();
            String pdfUrl;
            try {
                pdfUrl = uploadPdf(toPdf(renderHtml(report, learner, ai.byLearner().get(learner.getUserId()), ai.sections()), report.getPackageSessionId()),
                        fileName(learner.getFullName(), "progress-report"));
            } catch (Exception e) {
                pdfUrl = null;
            }
            if (pdfUrl == null) {
                failed++;
                continue;
            }
            for (String phone : target.getValue()) {
                recipients.add(UnifiedSendRequest.Recipient.builder()
                        .phone(phone)
                        .userId(learner.getUserId())
                        .name(learner.getFullName())
                        .variables(templateVariables(report, learner, learner.getFullName(), pdfUrl))
                        .build());
            }
        }
        if (failed > 0) notes.add(failed + " report PDF(s) could not be prepared.");
        return whatsAppSend(instituteId, report, request, recipients, AUDIENCE_PARENTS, skipped + failed, notes);
    }

    private BatchSummaryReportDTO.SendResult whatsAppSend(String instituteId, BatchSummaryReportDTO report,
                                                          BatchSummaryReportRequest request,
                                                          List<UnifiedSendRequest.Recipient> recipients,
                                                          String audience, int skipped, List<String> notes) {
        if (recipients.isEmpty()) {
            return BatchSummaryReportDTO.SendResult.builder().audience(audience).skipped(skipped).notes(notes).build();
        }
        UnifiedSendRequest send = UnifiedSendRequest.builder()
                .instituteId(instituteId)
                .channel(CHANNEL_WHATSAPP)
                .templateName(request.getTemplateName().trim())
                .languageCode(StringUtils.hasText(request.getLanguageCode()) ? request.getLanguageCode() : "en")
                .recipients(recipients)
                .options(UnifiedSendRequest.SendOptions.builder()
                        .headerType("document")
                        .source("BATCH_REPORT")
                        .sourceId(report.getPackageSessionId())
                        .build())
                .forceAsync(recipients.size() > ASYNC_SEND_THRESHOLD)
                .build();
        try {
            UnifiedSendResponse response = notificationService.sendUnified(send);
            int accepted = response == null ? 0 : response.getAccepted();
            int rejected = response == null ? recipients.size() : response.getFailed();
            if (response != null && "PROCESSING".equalsIgnoreCase(response.getStatus())) {
                accepted = recipients.size();
                rejected = 0;
                notes.add("Queued for delivery; messages go out over the next few minutes.");
            }
            if (rejected > 0) notes.add(rejected + " WhatsApp message(s) were rejected by the provider.");
            return BatchSummaryReportDTO.SendResult.builder()
                    .audience(audience).sent(accepted).skipped(skipped + rejected).notes(notes).build();
        } catch (Exception e) {
            log.warn("[batch-summary] WhatsApp send failed: {}", e.getMessage());
            notes.add("WhatsApp send failed: " + e.getMessage());
            return BatchSummaryReportDTO.SendResult.builder()
                    .audience(audience).skipped(skipped + recipients.size()).notes(notes).build();
        }
    }

    /**
     * Values for the template body. Templates name their own variables, so the common names are
     * all filled; the notification service uses the ones the template declares. _headerUrl puts
     * this recipient PDF in the document header.
     */
    private Map<String, String> templateVariables(BatchSummaryReportDTO report, BatchSummaryReportDTO.LearnerRow learner,
                                                  String recipientName, String pdfUrl) {
        Map<String, String> v = new HashMap<>();
        String name = recipientName == null ? "" : recipientName;
        String learnerName = learner == null ? "" : nullToEmpty(learner.getFullName());
        String score = learner != null && learner.getAvgScore() != null ? Math.round(learner.getAvgScore()) + "%"
                : report.getAvgScore() != null ? Math.round(report.getAvgScore()) + "%" : "";
        v.put("name", name);
        v.put("learner_name", learnerName);
        v.put("student_name", learnerName);
        v.put("batch_name", nullToEmpty(report.getBatchName()));
        v.put("institute_name", nullToEmpty(report.getInstituteName()));
        v.put("period", dateLabel(report));
        v.put("date_range", dateLabel(report));
        v.put("avg_score", score);
        v.put("score", score);
        if (pdfUrl != null) v.put("_headerUrl", pdfUrl);
        return v;
    }

    /** Uploads the PDF and returns a public link WhatsApp can fetch; null on failure. */
    private String uploadPdf(byte[] pdf, String fileName) {
        try {
            FileDetailsDTO file = mediaService.uploadFileV2(new InMemoryMultipartFile(fileName, fileName, "application/pdf", pdf));
            if (file == null || !StringUtils.hasText(file.getId())) return null;
            String url = mediaService.getFilePublicUrlByIdWithoutExpiry(file.getId());
            return StringUtils.hasText(url) ? url : file.getUrl();
        } catch (Exception e) {
            log.warn("[batch-summary] PDF upload failed for {}: {}", fileName, e.getMessage());
            return null;
        }
    }

    private boolean defaultsToIndia(String instituteId) {
        try {
            return PhoneCountryUtil.defaultsToIndia(instituteRepository.findById(instituteId)
                    .map(Institute::getCountry).orElse(null));
        } catch (Exception e) {
            return true;
        }
    }

    static Set<String> parentMobiles(Student s) {
        Set<String> out = new LinkedHashSet<>();
        for (String m : new String[]{s.getParentsMobileNumber(), s.getParentToMotherMobileNumber(), s.getGuardianMobile()}) {
            if (StringUtils.hasText(m)) out.add(m.trim());
        }
        return out;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private BatchSummaryReportDTO.SendResult sendToTeachers(String instituteId, BatchSummaryReportDTO report,
                                                            String subjectSuffix, Template template,
                                                            BatchSummaryReportRequest request, Ai ai) {
        List<String> teacherIds = facultyMappingRepository
                .findRealTeachersByPackageSessionId(report.getPackageSessionId()).stream()
                .map(FacultySubjectPackageSessionMapping::getUserId)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        List<String> notes = new ArrayList<>();
        if (teacherIds.isEmpty()) {
            notes.add("No teachers are assigned to this batch.");
            return BatchSummaryReportDTO.SendResult.builder().audience(AUDIENCE_TEACHERS).notes(notes).build();
        }
        byte[] pdf = toPdf(renderHtml(report, null, ai.batch(), ai.sections()), report.getPackageSessionId());
        String body = template != null ? template.getContent() : emailBody(report, null);
        String subject = template != null && StringUtils.hasText(template.getSubject())
                ? template.getSubject() : "Batch report: " + subjectSuffix;
        String fileName = fileName(report.getBatchName(), "batch-report");
        int sent = 0, skipped = 0;
        for (UserDTO teacher : authService.getUsersFromAuthServiceByUserIds(teacherIds)) {
            if (teacher == null || !StringUtils.hasText(teacher.getEmail())) {
                skipped++;
                continue;
            }
            Map<String, String> vars = templateVariables(report, null, teacher.getFullName(), null);
            if (sendEmail(teacher.getEmail(), teacher.getId(), subject, body, pdf, fileName, instituteId, report, vars, emailType(request))) sent++;
            else skipped++;
        }
        if (skipped > 0) notes.add(skipped + " teacher(s) could not be emailed (no email address or the send failed).");
        return BatchSummaryReportDTO.SendResult.builder()
                .audience(AUDIENCE_TEACHERS).sent(sent).skipped(skipped).notes(notes).build();
    }

    private BatchSummaryReportDTO.SendResult sendToParents(String instituteId, BatchSummaryReportDTO report,
                                                           String subjectSuffix, Template template,
                                                           BatchSummaryReportRequest request, Ai ai) {
        List<BatchSummaryReportDTO.LearnerRow> learners = nonNull(report.getLearners());
        Map<String, Student> students = new LinkedHashMap<>();
        List<String> ids = learners.stream().map(BatchSummaryReportDTO.LearnerRow::getUserId)
                .filter(Objects::nonNull).toList();
        if (!ids.isEmpty()) {
            for (Student s : studentRepository.findByUserIdIn(ids)) {
                // A learner can have several student rows; keep the one that carries a parent email.
                Student existing = students.get(s.getUserId());
                if (existing == null || parentEmails(existing).isEmpty()) students.put(s.getUserId(), s);
            }
        }
        Map<BatchSummaryReportDTO.LearnerRow, Set<String>> targets = new LinkedHashMap<>();
        for (BatchSummaryReportDTO.LearnerRow learner : learners) {
            Student student = students.get(learner.getUserId());
            Set<String> emails = student == null ? Set.of() : parentEmails(student);
            if (!emails.isEmpty()) targets.put(learner, emails);
        }
        int noEmail = learners.size() - targets.size();
        List<String> notes = new ArrayList<>();
        if (noEmail > 0) notes.add(noEmail + " learner(s) have no parent email on their profile.");
        ai.noteMissing(notes, List.copyOf(targets.keySet()));
        if (report.isLearnersTruncated()) notes.add("Only the first " + MAX_LEARNERS + " learners were included.");

        if (targets.size() > ASYNC_SEND_THRESHOLD) {
            batchReportSendRunner.run(report.getPackageSessionId(),
                    () -> emailParents(instituteId, report, subjectSuffix, template, request, ai, targets));
            notes.add(0, STILL_SENDING);
            return BatchSummaryReportDTO.SendResult.builder().audience(AUDIENCE_PARENTS)
                    .sent(targets.size()).skipped(noEmail).queued(true).notes(notes).build();
        }
        int sent = emailParents(instituteId, report, subjectSuffix, template, request, ai, targets);
        int failed = targets.size() - sent;
        if (failed > 0) notes.add(failed + " parent email(s) could not be sent.");
        return BatchSummaryReportDTO.SendResult.builder()
                .audience(AUDIENCE_PARENTS).sent(sent).skipped(noEmail + failed).notes(notes).build();
    }

    /** Emails each learner's copy to their parents; returns how many learners were reached. */
    private int emailParents(String instituteId, BatchSummaryReportDTO report, String subjectSuffix, Template template,
                             BatchSummaryReportRequest request, Ai ai,
                             Map<BatchSummaryReportDTO.LearnerRow, Set<String>> targets) {
        int sent = 0;
        for (Map.Entry<BatchSummaryReportDTO.LearnerRow, Set<String>> target : targets.entrySet()) {
            BatchSummaryReportDTO.LearnerRow learner = target.getKey();
            byte[] pdf;
            try {
                pdf = toPdf(renderHtml(report, learner, ai.byLearner().get(learner.getUserId()), ai.sections()), report.getPackageSessionId());
            } catch (Exception e) {
                log.warn("[batch-summary] report of learner {} failed: {}", learner.getUserId(), e.getMessage());
                continue;
            }
            String body = template != null ? template.getContent() : emailBody(report, learner);
            String subject = template != null && StringUtils.hasText(template.getSubject())
                    ? template.getSubject() : "Progress report for " + learner.getFullName() + ": " + subjectSuffix;
            Map<String, String> vars = templateVariables(report, learner, learner.getFullName(), null);
            String fileName = fileName(learner.getFullName(), "progress-report");
            boolean any = false;
            for (String email : target.getValue()) {
                any |= sendEmail(email, null, subject, body, pdf, fileName, instituteId, report, vars, emailType(request));
            }
            if (any) sent++;
        }
        log.info("[batch-summary] emailed the parents of {} of {} learners, batch {}", sent, targets.size(),
                report.getPackageSessionId());
        return sent;
    }

    private boolean sendEmail(String to, String userId, String subject, String body, byte[] pdf, String fileName,
                              String instituteId, BatchSummaryReportDTO report, Map<String, String> variables,
                              String emailType) {
        return sendEmailFiles(to, userId, subject, body, Map.of(fileName, pdf), instituteId, report, variables,
                emailType);
    }

    private boolean sendEmailFiles(String to, String userId, String subject, String body, Map<String, byte[]> files,
                                   String instituteId, BatchSummaryReportDTO report, Map<String, String> variables,
                                   String emailType) {
        try {
            List<AttachmentUsersDTO.AttachmentDTO> attachments = new ArrayList<>();
            files.forEach((name, bytes) -> {
                AttachmentUsersDTO.AttachmentDTO attachment = new AttachmentUsersDTO.AttachmentDTO();
                attachment.setAttachmentName(name);
                attachment.setAttachment(Base64.getEncoder().encodeToString(bytes));
                attachments.add(attachment);
            });
            AttachmentUsersDTO recipient = new AttachmentUsersDTO();
            recipient.setChannelId(to);
            recipient.setUserId(userId);
            Map<String, String> placeholders = new HashMap<>(variables);
            placeholders.put("email", to);
            recipient.setPlaceholders(placeholders);
            recipient.setAttachments(attachments);
            UnifiedSendResponse response = notificationService.sendAttachmentEmailViaUnified(List.of(AttachmentNotificationDTO.builder()
                    .subject(subject)
                    .body(body)
                    .notificationType("EMAIL")
                    .emailType(emailType)
                    .source("BATCH_REPORT")
                    .sourceId(report.getPackageSessionId())
                    .attachmentName(files.keySet().iterator().next())
                    .users(List.of(recipient))
                    .build()), instituteId);
            // A blocked, unsubscribed or failed recipient comes back as not accepted.
            return response != null && response.getAccepted() > 0;
        } catch (Exception e) {
            log.warn("[batch-summary] email to {} failed: {}", to, e.getMessage());
            return false;
        }
    }

    // ── automatic learner and parent reports (AutoLearnerReportService) ─────────

    /** One reader's copy: which reports, by which channels, to which addresses. */
    public record AutoCopy(boolean learnerReport, boolean batchReport, boolean email, boolean whatsApp,
                           Set<String> emails, Set<String> phones) {
        boolean wanted() {
            return (learnerReport || batchReport)
                    && ((email && !emails.isEmpty()) || (whatsApp && !phones.isEmpty()));
        }
    }

    /** A learner's own copy and their parents' copy; either may be null. */
    public record AutoLearner(AutoCopy toLearner, AutoCopy toParent) {
    }

    public record AutoResult(int sent, int failed, List<String> notes) {
    }

    /**
     * Sends one batch's automatic reports: the learner's own report (as Generate report makes it
     * for a parent) and a batch copy that names no other learner, by email with both attached and
     * by WhatsApp with one in the document header. {@code plan} says who gets what per learner.
     */
    public AutoResult deliverAutomatic(String instituteId, BatchSummaryReportRequest request, String cadence,
                                       AutoReportSettingConfig config,
                                       java.util.function.BiFunction<String, Student, AutoLearner> plan) {
        BatchSummaryReportDTO report = summarize(instituteId, request, null);
        List<String> notes = new ArrayList<>();
        List<BatchSummaryReportDTO.LearnerRow> learners = nonNull(report.getLearners());
        if (learners.isEmpty()) return new AutoResult(0, 0, notes);

        Map<String, Student> students = new HashMap<>();
        for (Student s : studentRepository.findByUserIdIn(learners.stream()
                .map(BatchSummaryReportDTO.LearnerRow::getUserId).filter(Objects::nonNull).toList())) {
            // A learner can have several student rows; keep one that carries contact details.
            Student existing = students.get(s.getUserId());
            if (existing == null || !StringUtils.hasText(existing.getEmail())) students.put(s.getUserId(), s);
        }

        String batchId = report.getPackageSessionId();
        String suffix = joinNonBlank(" · ", report.getBatchName(), dateLabel(report));
        String emailType = StringUtils.hasText(config.getEmailType()) ? config.getEmailType().trim() : "UTILITY_EMAIL";
        boolean whatsAppReady = StringUtils.hasText(config.getWhatsappTemplate());
        boolean india = defaultsToIndia(instituteId);
        byte[] batchPdf = null;
        String batchUrl = null;
        int sent = 0, failed = 0, noTemplate = 0;
        List<UnifiedSendRequest.Recipient> whatsApp = new ArrayList<>();

        for (BatchSummaryReportDTO.LearnerRow learner : learners) {
            AutoLearner who = plan.apply(learner.getUserId(), students.get(learner.getUserId()));
            if (who == null) continue;
            byte[] childPdf = null;
            String childUrl = null;
            for (AutoCopy copy : java.util.Arrays.asList(who.toLearner(), who.toParent())) {
                if (copy == null || !copy.wanted()) continue;
                try {
                    if (copy.learnerReport() && childPdf == null) {
                        childPdf = toPdf(renderHtml(report, learner, null, List.of()), batchId);
                    }
                    if (copy.batchReport() && batchPdf == null) {
                        batchPdf = toPdf(renderBatchCopy(report), batchId);
                    }
                    if (copy.email() && !copy.emails().isEmpty()) {
                        Map<String, byte[]> files = new LinkedHashMap<>();
                        if (copy.learnerReport()) files.put(fileName(learner.getFullName(), "progress-report"), childPdf);
                        if (copy.batchReport()) files.put(fileName(report.getBatchName(), "batch-report"), batchPdf);
                        String subject = cadence + " progress report for " + learner.getFullName() + ": " + suffix;
                        String body = emailBody(report, copy.learnerReport() ? learner : null);
                        Map<String, String> vars = templateVariables(report, learner, learner.getFullName(), null);
                        for (String to : copy.emails()) {
                            if (sendEmailFiles(to, null, subject, body, files, instituteId, report, vars, emailType)) sent++;
                            else failed++;
                        }
                    }
                    if (copy.whatsApp() && !copy.phones().isEmpty()) {
                        if (!whatsAppReady) {
                            noTemplate++;
                            continue;
                        }
                        // WhatsApp carries one document: the learner's own report when it is wanted.
                        String url;
                        if (copy.learnerReport()) {
                            if (childUrl == null) childUrl = uploadPdf(childPdf, fileName(learner.getFullName(), "progress-report"));
                            url = childUrl;
                        } else {
                            if (batchUrl == null) batchUrl = uploadPdf(batchPdf, fileName(report.getBatchName(), "batch-report"));
                            url = batchUrl;
                        }
                        if (url == null) {
                            failed += copy.phones().size();
                            continue;
                        }
                        for (String raw : copy.phones()) {
                            String phone = PhoneCountryUtil.normalizePhone(raw, india);
                            if (!StringUtils.hasText(phone)) continue;
                            whatsApp.add(UnifiedSendRequest.Recipient.builder()
                                    .phone(phone)
                                    .userId(learner.getUserId())
                                    .name(learner.getFullName())
                                    .variables(templateVariables(report, learner, learner.getFullName(), url))
                                    .build());
                        }
                    }
                } catch (Exception e) {
                    failed++;
                    log.warn("[batch-summary] automatic report of learner {} failed: {}", learner.getUserId(), e.getMessage());
                }
            }
        }
        if (!whatsApp.isEmpty()) {
            BatchSummaryReportRequest template = new BatchSummaryReportRequest();
            template.setTemplateName(config.getWhatsappTemplate());
            template.setLanguageCode(config.getWhatsappLanguage());
            BatchSummaryReportDTO.SendResult result = whatsAppSend(instituteId, report, template, whatsApp,
                    AUDIENCE_PARENTS, 0, notes);
            sent += result.getSent();
            failed += result.getSkipped();
        }
        if (noTemplate > 0) {
            notes.add(noTemplate + " WhatsApp copies were not sent: no WhatsApp template is chosen in the report settings.");
        }
        return new AutoResult(sent, failed, notes);
    }

    /** The batch copy for a learner or parent: batch-wide sections only, no other learner named. */
    private String renderBatchCopy(BatchSummaryReportDTO r) {
        List<String> all = r.getSections();
        r.setSections((all == null ? BatchReportSettingConfig.ALL_SECTIONS : all).stream()
                .filter(s -> !BatchReportSection.NAMES_LEARNERS.contains(s)).toList());
        try {
            return renderHtml(r, null, null, List.of());
        } finally {
            r.setSections(all);
        }
    }

    /** The picked sender; the notification service uses the utility sender when it is not set up. */
    private static String emailType(BatchSummaryReportRequest request) {
        return StringUtils.hasText(request.getEmailType()) ? request.getEmailType().trim() : "UTILITY_EMAIL";
    }

    private static String fileName(String name, String fallback) {
        String base = name == null ? "" : name.replaceAll("[^A-Za-z0-9 _-]", "").trim().replaceAll("\\s+", "-");
        return (base.isEmpty() ? fallback : base + "-" + fallback) + ".pdf";
    }

    static Set<String> parentEmails(Student s) {
        Set<String> out = new LinkedHashSet<>();
        for (String e : new String[]{s.getParentsEmail(), s.getParentsToMotherEmail(), s.getGuardianEmail()}) {
            if (StringUtils.hasText(e) && e.contains("@")) out.add(e.trim().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    // ── helpers ─────────────────────────────────────────────────────────────────

    public void validate(String instituteId, BatchSummaryReportRequest r) {
        if (r == null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Missing report request");
        }
        if (r.getStartDate() == null || r.getEndDate() == null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Pick a start and end date");
        }
        if (r.getStartDate().isAfter(r.getEndDate())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "The start date is after the end date");
        }
        if (ChronoUnit.DAYS.between(r.getStartDate(), r.getEndDate()) > MAX_RANGE_DAYS) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Pick a range of at most " + MAX_RANGE_DAYS + " days");
        }
        List<String> toCheck = new ArrayList<>(pickedBatches(r));
        if (StringUtils.hasText(r.getPackageSessionId())) toCheck.add(r.getPackageSessionId());
        for (String b : toCheck) {
            String owner = packageSessionRepository.findInstituteIdByPackageSessionId(b).orElse(null);
            if (!instituteId.equals(owner)) {
                throw new VacademyException(HttpStatus.NOT_FOUND, "Batch not found");
            }
        }
    }

    /** Days the daily time chart covers at most (the newest days of the window). */
    private static final int DAILY_TIME_MAX_DAYS = 92;

    /**
     * Learning time per day for the report scope (all batches, one or several), over the newest
     * {@value #DAILY_TIME_MAX_DAYS} days of the window, with days without study as zero.
     */
    public List<BatchSummaryReportDTO.DailyTimeRow> dailyTime(String instituteId, BatchSummaryReportRequest request) {
        validate(instituteId, request);
        LocalDate end = request.getEndDate();
        LocalDate start = request.getStartDate().isBefore(end.minusDays(DAILY_TIME_MAX_DAYS - 1))
                ? end.minusDays(DAILY_TIME_MAX_DAYS - 1) : request.getStartDate();
        List<String> batches = new ArrayList<>(pickedBatches(request));
        if (StringUtils.hasText(request.getPackageSessionId())) batches = List.of(request.getPackageSessionId());
        Timestamp from = Timestamp.valueOf(start.atStartOfDay());
        Timestamp to = Timestamp.valueOf(end.atTime(23, 59, 59));
        Map<String, Object[]> byDay = new HashMap<>();
        try {
            List<Object[]> rows = batches.isEmpty()
                    ? activityLogRepository.findDailyTimeForInstitute(instituteId, from, to)
                    : activityLogRepository.findDailyTimeForBatches(batches, from, to);
            for (Object[] r : rows) {
                if (r == null || r[0] == null) continue;
                byDay.put(r[0].toString().substring(0, 10), r);
            }
        } catch (Exception e) {
            log.warn("[batch-summary] daily time failed for institute {}: {}", instituteId, e.getMessage());
        }
        List<BatchSummaryReportDTO.DailyTimeRow> out = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            Object[] r = byDay.get(d.toString());
            double totalMin = r == null || r[1] == null ? 0 : ((Number) r[1]).doubleValue() / 60000.0;
            long learners = r == null || r[2] == null ? 0 : ((Number) r[2]).longValue();
            out.add(BatchSummaryReportDTO.DailyTimeRow.builder()
                    .date(d.toString())
                    .totalMinutes(round1(totalMin))
                    .activeLearners(learners)
                    .avgMinutes(learners == 0 ? 0.0 : round1(totalMin / learners))
                    .build());
        }
        return out;
    }

    /** The distinct batches of packageSessionIds, in order. */
    private static List<String> pickedBatches(BatchSummaryReportRequest r) {
        if (r.getPackageSessionIds() == null) return List.of();
        return r.getPackageSessionIds().stream().filter(StringUtils::hasText).distinct().toList();
    }

    public BatchReportSettingConfig loadSetting(String instituteId) {
        try {
            Object data = instituteSettingService.getSettingByInstituteIdAndKey(instituteId, BatchReportSettingConfig.SETTING_KEY);
            if (data != null) return objectMapper.convertValue(data, BatchReportSettingConfig.class);
        } catch (Exception e) {
            log.debug("[batch-summary] no readable {} for institute {}: {}",
                    BatchReportSettingConfig.SETTING_KEY, instituteId, e.getMessage());
        }
        return new BatchReportSettingConfig();
    }

    private static List<String> sectionsFor(BatchSummaryReportRequest request, BatchReportSettingConfig setting) {
        if (request.getSections() == null || request.getSections().isEmpty()) return setting.resolvedSections();
        BatchReportSettingConfig picked = new BatchReportSettingConfig();
        picked.setSections(request.getSections());
        return picked.resolvedSections();
    }

    /** Public logo URL for the report header; null when there is no logo or it cannot be resolved. */
    private String logoUrl(Institute institute) {
        if (institute == null || !StringUtils.hasText(institute.getLogoFileId())) return null;
        try {
            String url = mediaService.getFilePublicUrlByIdWithoutExpiry(institute.getLogoFileId());
            return StringUtils.hasText(url) ? url : null;
        } catch (Exception e) {
            log.warn("[BatchSummaryReport] logo url failed for institute={}: {}", institute.getId(), e.getMessage());
            return null;
        }
    }

    private Institute institute(String instituteId) {
        try {
            return instituteRepository.findById(instituteId).orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    private static List<BatchSummaryReportDTO.LearnerRow> needsAttention(BatchSummaryReportDTO r) {
        List<BatchSummaryReportDTO.LearnerRow> out = new ArrayList<>(nonNull(r.getLearners()).stream()
                .filter(l -> BAND_WEAK.equals(l.getBand()) || BAND_NOT_ASSESSED.equals(l.getBand())).toList());
        // Under 40% (lowest first) before not assessed.
        out.sort(Comparator.comparing((BatchSummaryReportDTO.LearnerRow l) -> BAND_NOT_ASSESSED.equals(l.getBand()))
                .thenComparing(BatchSummaryReportDTO.LearnerRow::getAvgScore,
                        Comparator.nullsLast(Comparator.naturalOrder())));
        return out.size() > HIGHLIGHT_ROWS ? out.subList(0, HIGHLIGHT_ROWS) : out;
    }

    private static String dateLabel(BatchSummaryReportDTO r) {
        if (r.getStartDate() == null || r.getEndDate() == null) return "";
        return r.getStartDate().format(DATE_LABEL) + " – " + r.getEndDate().format(DATE_LABEL);
    }

    private static String pct(Double v) {
        return v == null ? "—" : fmt(v) + "%";
    }

    private static String minutes(Double v) {
        if (v == null) return "—";
        long m = Math.round(v);
        return m < 60 ? m + " min" : (m / 60) + "h " + String.format("%02d", m % 60) + "m";
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(round1(v));
    }

    private static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s, StandardCharsets.UTF_8.name());
    }

    private static String joinNonBlank(String sep, String... parts) {
        List<String> kept = new ArrayList<>();
        for (String p : parts) if (StringUtils.hasText(p)) kept.add(p.trim());
        return String.join(sep, kept);
    }

    private static Double average(List<Double> values) {
        double sum = 0;
        int n = 0;
        for (Double v : values) {
            if (v != null) {
                sum += v;
                n++;
            }
        }
        return n == 0 ? null : sum / n;
    }

    private static Double round1(Double v) {
        return v == null ? null : Math.round(v * 10.0) / 10.0;
    }

    private static <T> List<T> nonNull(List<T> list) {
        return list == null ? List.of() : list;
    }
}
