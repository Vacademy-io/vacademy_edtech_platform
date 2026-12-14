package vacademy.io.admin_core_service.features.learner_reports.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.institute_learner.entity.Student;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.learner_reports.dto.AutoReportSettingConfig;
import vacademy.io.admin_core_service.features.learner_reports.dto.BatchSummaryReportRequest;
import vacademy.io.admin_core_service.features.notification.entity.NotificationSetting;
import vacademy.io.admin_core_service.features.notification.repository.NotificationSettingRepository;
import vacademy.io.admin_core_service.features.reporting.dto.ReportScheduleConfig;
import vacademy.io.admin_core_service.features.reporting.entity.ReportRun;
import vacademy.io.admin_core_service.features.reporting.repository.ReportRunRepository;
import vacademy.io.admin_core_service.features.reporting.service.ReportWindowResolver;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The automatic learner and parent reports set up in Learning Reports, Report settings.
 *
 * <p>Each due frequency sends, per active batch, the same report as Generate report: the
 * learner's own copy and a batch copy that names no other learner, by email and WhatsApp, from
 * the sender and template chosen in the settings. Daily covers yesterday, weekly the last 7 days
 * (sent on Mondays), monthly the last month (sent on the 1st), at the chosen local hour.
 *
 * <p>Each (frequency, window, batch) is claimed once in report_run, so another server or a later
 * tick never sends it twice. A claimed batch is not retried: some of its messages may already
 * have gone out.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AutoLearnerReportService {

    static final String LEARNER_REPORT = "LEARNER_PROGRESS_REPORT";
    static final String BATCH_REPORT = "BATCH_PROGRESS_REPORT";
    static final String LEARNER_REPORT_PARENT = "LEARNER_PROGRESS_REPORT_FOR_PARENT";
    static final String BATCH_REPORT_PARENT = "BATCH_PROGRESS_REPORT_FOR_PARENT";
    private static final List<String> TYPES =
            List.of(LEARNER_REPORT, BATCH_REPORT, LEARNER_REPORT_PARENT, BATCH_REPORT_PARENT);
    private static final List<String> ACTIVE = List.of("ACTIVE");
    private static final List<String> FREQUENCIES = List.of("daily", "weekly", "monthly");
    private static final String INSTITUTE = "INSTITUTE";
    private static final String LEARNER = "LEARNER";
    private static final int MAX_BATCHES = 5000;
    private static final int ID_CHUNK = 1000;

    private final NotificationSettingRepository settingRepository;
    private final LMSReportSettingService settingService;
    private final StudentSessionInstituteGroupMappingRepository mappingRepository;
    private final BatchSummaryReportService reportService;
    private final ReportRunRepository runRepository;
    private final ReportWindowResolver windowResolver;
    private final JdbcTemplate jdbcTemplate;

    /** Every frequency whose local send time has passed in its period and has not gone out yet. */
    public void sendDue(Instant now) {
        for (String instituteId : institutesWithSettings()) {
            AutoReportSettingConfig cfg = settingService.autoReportSetting(instituteId);
            if (!cfg.isEnabled()) continue;
            for (String frequency : FREQUENCIES) {
                try {
                    windowResolver.resolveIfDue(schedule(frequency, cfg.getHour()), cfg.getTimezone(), now)
                            .ifPresent(window -> sendInstitute(instituteId, cfg, frequency, window));
                } catch (Exception e) {
                    log.error("[auto-report] {} reports of institute {} failed", frequency, instituteId, e);
                }
            }
        }
    }

    /** The staff send endpoints: the latest window of this frequency now, where switched on. */
    public boolean sendNow(String frequency) {
        for (String instituteId : institutesWithSettings()) {
            AutoReportSettingConfig cfg = settingService.autoReportSetting(instituteId);
            if (!cfg.isEnabled()) continue;
            try {
                sendInstitute(instituteId, cfg, frequency,
                        windowResolver.previewWindow(schedule(frequency, cfg.getHour()), cfg.getTimezone()));
            } catch (Exception e) {
                log.error("[auto-report] {} reports of institute {} failed", frequency, instituteId, e);
            }
        }
        return true;
    }

    private List<String> institutesWithSettings() {
        Set<String> ids = new LinkedHashSet<>();
        for (NotificationSetting s : settingRepository.findBySourceAndTypeInAndStatusIn(INSTITUTE, TYPES, ACTIVE)) {
            if (StringUtils.hasText(s.getSourceId())) ids.add(s.getSourceId());
        }
        return new ArrayList<>(ids);
    }

    private static ReportScheduleConfig schedule(String frequency, int hour) {
        ReportScheduleConfig s = new ReportScheduleConfig();
        s.setFrequency(frequency);
        s.setHour(Math.max(0, Math.min(23, hour)));
        s.setDayOfWeek("MON");
        s.setDayOfMonth(1);
        return s;
    }

    private void sendInstitute(String instituteId, AutoReportSettingConfig cfg, String frequency,
                               ReportWindowResolver.Window window) {
        Map<String, NotificationSetting> instituteRows = byType(settingRepository
                .findBySourceAndSourceIdInAndTypeInAndStatusIn(INSTITUTE, List.of(instituteId), TYPES, ACTIVE));
        for (String batchId : mappingRepository.findDistinctPackageSessionIdsByInstituteAndStatus(
                instituteId, ACTIVE, MAX_BATCHES)) {
            try {
                sendBatch(instituteId, cfg, frequency, window, batchId, instituteRows);
            } catch (Exception e) {
                log.error("[auto-report] {} report of batch {} failed", frequency, batchId, e);
            }
        }
    }

    private void sendBatch(String instituteId, AutoReportSettingConfig cfg, String frequency,
                           ReportWindowResolver.Window window, String batchId,
                           Map<String, NotificationSetting> instituteRows) {
        List<String> learnerIds = mappingRepository.findDistinctUserIdsByPackageSessionAndStatus(batchId, ACTIVE);
        if (learnerIds.isEmpty()) return;
        Map<String, Map<String, NotificationSetting>> overrides = learnerRows(learnerIds);
        // Nothing switched on for this frequency: no report is built and no run is recorded.
        boolean anyone = anyOn(instituteRows, frequency)
                || overrides.values().stream().anyMatch(rows -> anyOn(rows, frequency));
        if (!anyone) return;

        ReportRun run = claim(instituteId, frequency, window, batchId);
        if (run == null) return;
        try {
            BatchSummaryReportRequest request = new BatchSummaryReportRequest();
            request.setPackageSessionId(batchId);
            request.setBatchName(batchName(batchId));
            request.setStartDate(LocalDate.ofInstant(window.start(), window.zone()));
            request.setEndDate(LocalDate.ofInstant(window.end(), window.zone()).minusDays(1));
            BatchSummaryReportService.AutoResult result = reportService.deliverAutomatic(instituteId, request,
                    ReportWindowResolver.cadenceOf(frequency), cfg,
                    (userId, student) -> {
                        Map<String, NotificationSetting> own = overrides.get(userId);
                        return planFor(frequency, own != null ? own : instituteRows, own != null, student);
                    });
            run.setRecipientCount(result.sent());
            run.setStatus(result.sent() > 0 ? "SENT" : "SKIPPED");
            if (result.sent() == 0) run.setSkipReason("Nobody to send to");
            List<String> notes = new ArrayList<>(result.notes());
            if (result.failed() > 0) notes.add(0, result.failed() + " message(s) could not be sent.");
            run.setErrorMessage(notes.isEmpty() ? null : String.join(" ", notes));
        } catch (Exception e) {
            log.error("[auto-report] run {} failed", run.getId(), e);
            run.setStatus("FAILED");
            run.setErrorMessage(e.getMessage());
        }
        runRepository.save(run);
    }

    /** Claims this frequency, window and batch, or null when another tick or server already has. */
    private ReportRun claim(String instituteId, String frequency, ReportWindowResolver.Window window, String batchId) {
        String scheduleId = "LMS_AUTO_" + frequency.toUpperCase(Locale.ROOT);
        Timestamp windowStart = Timestamp.from(window.start());
        if (runRepository.findExisting(scheduleId, windowStart, batchId).isPresent()) return null;
        try {
            return runRepository.saveAndFlush(ReportRun.builder()
                    .instituteId(instituteId)
                    .scheduleId(scheduleId)
                    .windowStart(windowStart)
                    .windowEnd(Timestamp.from(window.end()))
                    .scopeType("BATCH")
                    .scopeId(batchId)
                    .scopeLabel(window.describeRange())
                    .status("PENDING")
                    .build());
        } catch (DataIntegrityViolationException taken) {
            return null;
        }
    }

    private Map<String, Map<String, NotificationSetting>> learnerRows(List<String> learnerIds) {
        Map<String, Map<String, NotificationSetting>> out = new HashMap<>();
        for (int i = 0; i < learnerIds.size(); i += ID_CHUNK) {
            List<String> chunk = learnerIds.subList(i, Math.min(learnerIds.size(), i + ID_CHUNK));
            for (NotificationSetting s : settingRepository.findBySourceAndSourceIdInAndTypeInAndStatusIn(
                    LEARNER, chunk, TYPES, ACTIVE)) {
                out.computeIfAbsent(s.getSourceId(), k -> new HashMap<>()).put(s.getType(), s);
            }
        }
        // A learner with no own learner-report row follows the institute, as the settings screen shows.
        out.values().removeIf(rows -> !rows.containsKey(LEARNER_REPORT));
        return out;
    }

    private static Map<String, NotificationSetting> byType(List<NotificationSetting> rows) {
        Map<String, NotificationSetting> out = new HashMap<>();
        for (NotificationSetting s : rows) out.put(s.getType(), s);
        return out;
    }

    private static boolean anyOn(Map<String, NotificationSetting> rows, String frequency) {
        return rows.values().stream().anyMatch(s -> on(s, frequency) && !channels(s).isEmpty());
    }

    /**
     * Who gets what for one learner. Addresses typed for the learner in the report settings win
     * over the profile; a learner copy never goes to a parent address, nor the other way round.
     */
    static BatchSummaryReportService.AutoLearner planFor(String frequency, Map<String, NotificationSetting> rows,
                                                         boolean learnerOwnRows, Student student) {
        return new BatchSummaryReportService.AutoLearner(
                copy(frequency, rows.get(LEARNER_REPORT), rows.get(BATCH_REPORT), learnerOwnRows,
                        student == null ? Set.of() : emails(student.getEmail()),
                        student == null ? Set.of() : phones(student.getMobileNumber())),
                copy(frequency, rows.get(LEARNER_REPORT_PARENT), rows.get(BATCH_REPORT_PARENT), learnerOwnRows,
                        student == null ? Set.of() : BatchSummaryReportService.parentEmails(student),
                        student == null ? Set.of() : BatchSummaryReportService.parentMobiles(student)));
    }

    private static BatchSummaryReportService.AutoCopy copy(String frequency, NotificationSetting learnerRow,
                                                           NotificationSetting batchRow, boolean typedCount,
                                                           Set<String> profileEmails, Set<String> profilePhones) {
        NotificationSetting main = learnerRow != null ? learnerRow : batchRow;
        if (main == null) return null;
        Set<String> channels = channels(main);
        Set<String> typedEmails = typedCount ? emails(main.getCommaSeparatedEmailIds()) : Set.of();
        Set<String> typedPhones = typedCount ? phones(main.getCommaSeparatedMobileNumbers()) : Set.of();
        return new BatchSummaryReportService.AutoCopy(
                on(learnerRow, frequency),
                on(batchRow, frequency),
                channels.contains("EMAIL"),
                channels.contains("WHATSAPP"),
                typedEmails.isEmpty() ? profileEmails : typedEmails,
                typedPhones.isEmpty() ? profilePhones : typedPhones);
    }

    private static boolean on(NotificationSetting s, String frequency) {
        if (s == null) return false;
        return switch (frequency) {
            case "daily" -> Boolean.TRUE.equals(s.getDaily());
            case "monthly" -> Boolean.TRUE.equals(s.getMonthly());
            default -> Boolean.TRUE.equals(s.getWeekly());
        };
    }

    private static Set<String> channels(NotificationSetting s) {
        Set<String> out = new LinkedHashSet<>();
        if (s == null || s.getCommaSeparatedCommunicationTypes() == null) return out;
        for (String part : s.getCommaSeparatedCommunicationTypes().split(",")) {
            if (!part.isBlank()) out.add(part.trim().toUpperCase(Locale.ROOT));
        }
        return out;
    }

    private static Set<String> emails(String commaSeparated) {
        Set<String> out = new LinkedHashSet<>();
        if (commaSeparated == null) return out;
        for (String part : commaSeparated.split(",")) {
            String email = part.trim().toLowerCase(Locale.ROOT);
            if (email.contains("@")) out.add(email);
        }
        return out;
    }

    private static Set<String> phones(String commaSeparated) {
        Set<String> out = new LinkedHashSet<>();
        if (commaSeparated == null) return out;
        for (String part : commaSeparated.split(",")) {
            if (!part.isBlank()) out.add(part.trim());
        }
        return out;
    }

    /** Course, level and session of a batch, the way the admin app names it. */
    private String batchName(String batchId) {
        try {
            List<String> names = jdbcTemplate.query(
                    "SELECT p.package_name, l.level_name, s.session_name FROM package_session ps "
                            + "JOIN package p ON p.id = ps.package_id "
                            + "LEFT JOIN level l ON l.id = ps.level_id "
                            + "LEFT JOIN session s ON s.id = ps.session_id WHERE ps.id = ?",
                    (rs, i) -> join(rs.getString(1), rs.getString(2), rs.getString(3)), batchId);
            return names.isEmpty() ? null : names.get(0);
        } catch (Exception e) {
            log.warn("[auto-report] name of batch {} failed: {}", batchId, e.getMessage());
            return null;
        }
    }

    private static String join(String... parts) {
        List<String> kept = new ArrayList<>();
        for (String p : parts) {
            if (StringUtils.hasText(p) && !"DEFAULT".equalsIgnoreCase(p.trim())) kept.add(p.trim());
        }
        return String.join(" · ", kept);
    }
}
