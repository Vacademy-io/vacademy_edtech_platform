package vacademy.io.admin_core_service.features.audience.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.audience.dto.reports.AdmissionReportDTO;
import vacademy.io.admin_core_service.features.audience.dto.reports.AdmissionStudentsDTO;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.common.auth.dto.UserDTO;

import java.sql.Types;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Admissions report: students enrolled in the range, the fee they booked, what is paid and what is
 * still due, split by month, source, course, course tag, counsellor and an institute-chosen custom
 * field. Built for institutes that track admissions the way a front office does (per month, per
 * course group, per branch) rather than by collected cash, which the Revenue tab covers.
 *
 * <p>One SQL row per admission (a student x the month they enrolled); every breakdown is grouped
 * from those rows here, so all tables add up to the same totals.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdmissionReportService {

    private static final int DEFAULT_RANGE_DAYS = 30;
    private static final String DEFAULT_CURRENCY = "INR";
    private static final String UNKNOWN = "UNKNOWN";

    private final NamedParameterJdbcTemplate jdbc;
    private final ReportScopeResolver scopeResolver;
    private final LeadReportSettingService settingService;
    private final AuthService authService;

    /**
     * The student's enrolments in the window, with the course and its tags. An enrolment's day is
     * its enrolled_date, else its created_at day in the institute's zone. The window is checked on
     * the plain columns (fromTs/toTs are the window's local midnights as UTC wall clock), which
     * selects the same rows as comparing that day but lets Postgres estimate the row count; the
     * estimate on the day expression was ~0.5% of the rows, which turned every join below into a
     * nested loop on long ranges.
     */
    private static final String ENR_CTE = """
            enr AS (
                SELECT s.id, s.user_id, s.user_plan_id, s.created_at, ps.package_id, p.package_name,
                       s.status, NULLIF(TRIM(s.institute_enrollment_number), '') AS enrollment_number,
                       p.comma_separated_tags,
                       COALESCE(s.sub_org_id, ei.sub_org_id, up.sub_org_id) AS centre_id,
                       COALESCE(s.enrolled_date, (s.created_at AT TIME ZONE 'UTC' AT TIME ZONE :tz)::date) AS enr_day,
                       to_char(COALESCE(s.enrolled_date, (s.created_at AT TIME ZONE 'UTC' AT TIME ZONE :tz)::date),
                               'YYYY-MM') AS month
                FROM student_session_institute_group_mapping s
                JOIN package_session ps ON ps.id = s.package_session_id
                JOIN package p ON p.id = ps.package_id
                LEFT JOIN user_plan up ON up.id = s.user_plan_id
                LEFT JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                WHERE s.institute_id = :instituteId
                  AND s.status IN ('ACTIVE', 'COMPLETED', 'INVITED')
                  AND NOT (s.status = 'INVITED' AND COALESCE(s.source, '') = 'TERMINATED')
                  AND ((s.enrolled_date >= :fromDay AND s.enrolled_date < :toDay)
                       OR (s.enrolled_date IS NULL
                           AND s.created_at >= CAST(:fromTs AS timestamp) AND s.created_at < CAST(:toTs AS timestamp)))
            )
            """;

    /**
     * One row per admission. A course's group tag is the first of its tags in the institute's
     * group order (else its first tag); the main course of a student who joined several in a month
     * is the one with the best-ranked tag, then the earliest enrolment. A fee plan belongs to the
     * first month it was enrolled in, so a plan spanning two months is not counted twice.
     * The centre is the one the main course was joined at.
     * The lead side mirrors the Revenue report: the source is the student's first enquiry (its
     * campaign type), the counsellor is the enquiry counsellor of the profile's best-scoring enquiry.
     */
    private static final String ADMISSIONS_SQL = "WITH " + ENR_CTE + """
            , enr_tag AS (
                SELECT e.*, t.tag, t.tag_rank
                FROM enr e
                LEFT JOIN LATERAL (
                    SELECT TRIM(x.tag) AS tag,
                           COALESCE(array_position(STRING_TO_ARRAY(:tagOrderCsv, ','), TRIM(x.tag)), 1000) * 1000
                               + x.ord AS tag_rank
                    FROM unnest(STRING_TO_ARRAY(COALESCE(e.comma_separated_tags, ''), ',')) WITH ORDINALITY AS x(tag, ord)
                    WHERE TRIM(x.tag) <> ''
                    ORDER BY 2
                    LIMIT 1
                ) t ON true
            ),
            main AS (
                SELECT DISTINCT ON (user_id, month) user_id, month, package_id, package_name, tag, centre_id
                FROM enr_tag
                ORDER BY user_id, month, COALESCE(tag_rank, 2000000), created_at, package_name
            ),
            courses AS (
                SELECT user_id, month, COUNT(DISTINCT package_id) AS n_courses, MIN(enr_day) AS first_day,
                       STRING_AGG(DISTINCT package_name, ', ' ORDER BY package_name) AS course_names,
                       STRING_AGG(DISTINCT enrollment_number, ', ') AS enrollment_numbers,
                       STRING_AGG(DISTINCT status, ', ')            AS statuses
                FROM enr GROUP BY user_id, month
            ),
            plans AS (
                SELECT user_plan_id, MIN(user_id) AS user_id, MIN(month) AS month
                FROM enr WHERE user_plan_id IS NOT NULL GROUP BY user_plan_id
            ),
            money AS (
                SELECT pl.user_id, pl.month,
                       SUM(f.amount_expected)             AS fee,
                       SUM(COALESCE(f.amount_paid, 0))    AS paid,
                       COUNT(*)                           AS installments,
                       COUNT(*) FILTER (WHERE f.amount_expected > COALESCE(f.amount_paid, 0)) AS installments_pending,
                       to_char(MIN(f.due_date) FILTER (WHERE f.amount_expected > COALESCE(f.amount_paid, 0)),
                               'YYYY-MM-DD')              AS next_due
                FROM plans pl
                JOIN student_fee_payment f ON f.user_plan_id = pl.user_plan_id
                WHERE f.amount_expected IS NOT NULL
                  AND COALESCE(f.status, '') NOT IN ('CANCELLED', 'VOIDED', 'WAIVED')
                GROUP BY pl.user_id, pl.month
            ),
            ld AS (
                SELECT ulp.user_id, cs.month,
                       """ + ReportSourceSql.firstEnquirySource("fe", "ulp.best_source_type") + """
                           AS source_type,
                       """ + ReportSourceSql.firstEnquiryFromCampaignType("fe") + """
                           AS from_campaign,
                       fe.audience_id AS first_audience_id,
                       COALESCE(lu.user_id, ulp.assigned_counselor_id) AS counsellor_id
                FROM courses cs
                JOIN user_lead_profile ulp ON ulp.user_id = cs.user_id
                LEFT JOIN audience_response ar ON ar.id = ulp.best_score_response_id
                """ + ReportSourceSql.firstEnquiryJoin("fe", "ulp.user_id", "ulp.institute_id",
                        ReportSourceSql.dayAfter("cs.first_day")) + """
                LEFT JOIN LATERAL (
                    SELECT lu2.user_id FROM linked_users lu2
                    WHERE lu2.source = 'ENQUIRY' AND lu2.source_id = ar.enquiry_id
                    ORDER BY lu2.created_at DESC LIMIT 1
                ) lu ON true
                WHERE ulp.institute_id = :instituteId
                  AND ulp.merged_into_user_id IS NULL
            )
            """ + "%FIELD_CTE%" + """
            SELECT m.user_id, m.month, to_char(c.first_day, 'YYYY-MM-DD') AS first_day,
                   m.package_id, m.package_name, m.tag, c.n_courses, c.course_names,
                   COALESCE(mo.fee, 0)  AS fee,
                   COALESCE(mo.paid, 0) AS paid,
                   ld.source_type, ld.from_campaign, ld.first_audience_id, ld.counsellor_id, m.centre_id,
                   fv.value AS field_value, c.enrollment_numbers, c.statuses,
                   COALESCE(mo.installments, 0) AS installments,
                   COALESCE(mo.installments_pending, 0) AS installments_pending, mo.next_due
            FROM main m
            JOIN courses c ON c.user_id = m.user_id AND c.month = m.month
            LEFT JOIN money mo ON mo.user_id = m.user_id AND mo.month = m.month
            LEFT JOIN ld ON ld.user_id = m.user_id AND ld.month = m.month
            LEFT JOIN fv ON fv.user_id = m.user_id AND fv.month = m.month
            WHERE (:scopeCsv IS NULL OR ld.counsellor_id = ANY(STRING_TO_ARRAY(:scopeCsv, ',')))
              AND (:centreCsv IS NULL OR COALESCE(m.centre_id, 'NONE') = ANY(STRING_TO_ARRAY(:centreCsv, ',')))
            """;

    /**
     * The admission's value of the chosen field, one row per student and month: pinned on one of
     * the month's enrolments first, else the latest on the student's profile or any of their
     * enquiries. Built once for the whole range and joined, not looked up per admission: the
     * per-row lookup read every enquiry value of the field each time and took minutes on a
     * multi-year range.
     */
    private static final String FIELD_VALUE_CTE = """
            , fv AS (
                SELECT DISTINCT ON (k.user_id, k.month) k.user_id, k.month, k.value
                FROM (
                    SELECT e.user_id, e.month, v.value, 0 AS pri, COALESCE(v.updated_at, v.created_at) AS ts
                    FROM enr e
                    JOIN custom_field_values v
                      ON v.source_type = 'STUDENT_SESSION_INSTITUTE_GROUP_MAPPING' AND v.source_id = e.id
                    WHERE v.custom_field_id = :fieldId AND v.value <> ''
                    UNION ALL
                    SELECT c.user_id, c.month, v.value, 1, COALESCE(v.updated_at, v.created_at)
                    FROM courses c
                    JOIN custom_field_values v ON v.source_type = 'USER' AND v.source_id = c.user_id
                    WHERE v.custom_field_id = :fieldId AND v.value <> ''
                    UNION ALL
                    SELECT c.user_id, c.month, v.value, 1, COALESCE(v.updated_at, v.created_at)
                    FROM courses c
                    JOIN audience_response r ON r.user_id = c.user_id
                    JOIN custom_field_values v ON v.source_type = 'AUDIENCE_RESPONSE' AND v.source_id = r.id
                    WHERE v.custom_field_id = :fieldId AND v.value <> ''
                ) k
                ORDER BY k.user_id, k.month, k.pri, k.ts DESC
            )
            """;

    /** No field picked: an empty {@code fv} so the main query stays the same. */
    private static final String NO_FIELD_VALUE_CTE = """
            , fv AS (
                SELECT CAST(NULL AS varchar) AS user_id, CAST(NULL AS text) AS month, CAST(NULL AS text) AS value
                WHERE false
            )
            """;

    private static final String CURRENCY_SQL = """
            SELECT pl.currency
            FROM payment_log pl
            JOIN user_lead_profile ulp
                ON ulp.user_id = pl.user_id AND ulp.institute_id = :instituteId
            WHERE pl.payment_status = 'PAID' AND pl.currency IS NOT NULL
              AND ulp.conversion_status = 'CONVERTED'
            GROUP BY pl.currency
            ORDER BY COUNT(*) DESC
            LIMIT 1
            """;

    private static final String COURSE_TAGS_SQL = """
            SELECT DISTINCT TRIM(t.tag) AS tag
            FROM student_session_institute_group_mapping s
            JOIN package_session ps ON ps.id = s.package_session_id
            JOIN package p ON p.id = ps.package_id
            CROSS JOIN LATERAL unnest(STRING_TO_ARRAY(COALESCE(p.comma_separated_tags, ''), ',')) AS t(tag)
            WHERE s.institute_id = :instituteId AND TRIM(t.tag) <> ''
            ORDER BY 1
            """;

    private static final String FIELDS_SQL = """
            SELECT DISTINCT cf.id, cf.field_name, cf.field_type
            FROM institute_custom_fields icf
            JOIN custom_fields cf ON cf.id = icf.custom_field_id
            WHERE icf.institute_id = :instituteId
              AND COALESCE(icf.status, 'ACTIVE') <> 'DELETED'
              AND COALESCE(cf.status, 'ACTIVE') <> 'DELETED'
              AND cf.field_name IS NOT NULL
            ORDER BY cf.field_name
            """;

    private static final String FIELD_NAME_SQL = "SELECT field_name FROM custom_fields WHERE id = :fieldId";

    /** What only the student list shows. */
    record Extra(String enrollmentNumbers, String statuses, int installments, int pending, String nextDue) {
        static final Extra NONE = new Extra(null, null, 0, 0, null);
    }

    record AdmissionRow(String userId, String month, String packageId, String packageName,
                                String tag, int courses, double fee, double paid,
                                String source, boolean fromCampaign, String counsellorId, String fieldValue,
                                String firstAudienceId, String day, String courseNames, String centreId,
                                Extra extra) {

        AdmissionRow(String userId, String month, String packageId, String packageName,
                     String tag, int courses, double fee, double paid,
                     String source, boolean fromCampaign, String counsellorId, String fieldValue) {
            this(userId, month, packageId, packageName, tag, courses, fee, paid, source, fromCampaign,
                    counsellorId, fieldValue, null, null, null, null, Extra.NONE);
        }
    }

    @Transactional(readOnly = true)
    public AdmissionReportDTO getAdmissions(String instituteId, String fromDate, String toDate,
                                            String teamId, String counsellorUserId,
                                            List<String> centreIds, String callerUserId) {
        LeadReportSettingService.ReportSettings settings = settingService.get(instituteId);
        ReportScopeResolver.Scope scope = scopeResolver.resolveCentreScope(
                instituteId, callerUserId, teamId, counsellorUserId, centreIds);
        List<String> tagOrder = settings.courseGroupOrder() == null ? List.of() : settings.courseGroupOrder();
        String fieldId = settings.admissionFieldId();

        List<AdmissionRow> rows = queryRows(instituteId, fromDate, toDate, scope.usersCsv(), scope.centreCsv(), settings, fieldId);

        List<String> courseTags = orderedTags(rows, tagOrder);

        Map<String, String> names = resolveNames(rows.stream().map(AdmissionRow::counsellorId).toList());
        Map<String, String> courseTagById = new LinkedHashMap<>();
        rows.forEach(r -> courseTagById.putIfAbsent(r.packageId(), r.tag()));

        List<AdmissionReportDTO.Row> byMonth = group(rows, AdmissionRow::month, k -> null, courseTags);
        byMonth.sort(Comparator.comparing(AdmissionReportDTO.Row::getKey));

        List<AdmissionReportDTO.Row> bySource = group(rows, AdmissionRow::source, k -> null, courseTags);
        Set<String> campaignSources = rows.stream().filter(AdmissionRow::fromCampaign)
                .map(AdmissionRow::source).collect(Collectors.toSet());
        bySource.forEach(r -> r.setCampaignType(campaignSources.contains(r.getKey()) ? r.getKey() : null));

        List<AdmissionReportDTO.Row> byCourseTag = group(rows, AdmissionRow::tag, k -> null, courseTags);
        byCourseTag.sort(Comparator.comparingInt(r -> courseTags.indexOf(r.getKey())));

        Map<String, String> courseNames = new LinkedHashMap<>();
        rows.forEach(r -> courseNames.putIfAbsent(r.packageId(), r.packageName()));
        List<AdmissionReportDTO.Row> byCourse = group(rows, AdmissionRow::packageId, courseNames::get, courseTags);
        byCourse.forEach(r -> r.setCourseTag(courseTagById.get(r.getKey())));

        List<AdmissionReportDTO.Row> byCounsellor = group(rows, r -> r.counsellorId() == null ? "" : r.counsellorId(),
                k -> k.isEmpty() ? null : names.getOrDefault(k, k), courseTags);

        List<AdmissionReportDTO.Row> byField = fieldId == null ? List.of()
                : group(rows, r -> r.fieldValue() == null ? "" : r.fieldValue(), k -> null, courseTags);

        return AdmissionReportDTO.builder()
                .currency(resolveCurrency(instituteId))
                .totals(total(rows, courseTags))
                .courseTags(courseTags)
                .fieldName(fieldId == null ? null : fieldName(fieldId))
                .multiCourseAdmissions(rows.stream().filter(r -> r.courses() > 1).count())
                .byMonth(byMonth)
                .bySource(bySource)
                .byCourseTag(byCourseTag)
                .byCourse(byCourse)
                .byCounsellor(byCounsellor)
                .byField(byField)
                .build();
    }

    /** Most admissions the student list returns; student details are fetched for each one. */
    static final int MAX_STUDENT_ROWS = 10000;
    private static final int AUTH_BATCH_SIZE = 500;

    /**
     * The students behind {@link #getAdmissions}: one row per admission, from the very same rows,
     * newest admission first, with the student's name and contact. Asked for separately (only when
     * the list is opened) because it fetches every student's details from the auth service.
     */
    @Transactional(readOnly = true)
    public AdmissionStudentsDTO getAdmissionStudents(String instituteId, String fromDate, String toDate,
                                                     String teamId, String counsellorUserId,
                                            List<String> centreIds, String callerUserId) {
        LeadReportSettingService.ReportSettings settings = settingService.get(instituteId);
        ReportScopeResolver.Scope scope = scopeResolver.resolveCentreScope(
                instituteId, callerUserId, teamId, counsellorUserId, centreIds);
        String fieldId = settings.admissionFieldId();

        List<AdmissionRow> rows = new ArrayList<>(
                queryRows(instituteId, fromDate, toDate, scope.usersCsv(), scope.centreCsv(), settings, fieldId));
        rows.sort(newestFirst());
        boolean truncated = rows.size() > MAX_STUDENT_ROWS;
        if (truncated) {
            rows = new ArrayList<>(rows.subList(0, MAX_STUDENT_ROWS));
        }

        Map<String, UserDTO> students = resolveUsers(rows.stream().map(AdmissionRow::userId).toList());
        Map<String, String> counsellors = resolveNames(rows.stream().map(AdmissionRow::counsellorId).toList());

        Map<String, String> campaigns = campaignNames(rows.stream().map(AdmissionRow::firstAudienceId).toList());

        List<AdmissionStudentsDTO.Row> out = rows.stream().map(r -> {
            UserDTO u = students.get(r.userId());
            return AdmissionStudentsDTO.Row.builder()
                    .userId(r.userId())
                    .name(u != null ? u.getFullName() : null)
                    .phone(u != null ? u.getMobileNumber() : null)
                    .email(u != null ? u.getEmail() : null)
                    .month(r.month())
                    .admissionDate(r.day())
                    .courses(r.courseNames() != null ? r.courseNames() : r.packageName())
                    .courseCount(r.courses())
                    .mainCourse(r.packageName())
                    .courseTag(r.tag())
                    .source(r.source())
                    .campaign(r.firstAudienceId() == null ? null : campaigns.get(r.firstAudienceId()))
                    .counsellorId(r.counsellorId())
                    .counsellorName(r.counsellorId() == null ? null
                            : counsellors.getOrDefault(r.counsellorId(), r.counsellorId()))
                    .fieldValue(r.fieldValue())
                    .fees(round2(r.fee()))
                    .paid(round2(r.paid()))
                    .due(round2(r.fee() - r.paid()))
                    .enrollmentNumber(r.extra().enrollmentNumbers())
                    .status(r.extra().statuses())
                    .installments(r.extra().installments())
                    .installmentsPending(r.extra().pending())
                    .nextDueDate(r.extra().nextDue())
                    .build();
        }).toList();

        return AdmissionStudentsDTO.builder()
                .currency(resolveCurrency(instituteId))
                .fieldName(fieldId == null ? null : fieldName(fieldId))
                .rows(out)
                .truncated(truncated)
                .build();
    }

    /** Lead list names by id; a list deleted since keeps its name. */
    private Map<String, String> campaignNames(Collection<String> audienceIds) {
        List<String> ids = audienceIds.stream()
                .filter(s -> s != null && !s.isBlank()).distinct().collect(Collectors.toList());
        Map<String, String> out = new LinkedHashMap<>();
        if (ids.isEmpty()) return out;
        jdbc.query("SELECT id, campaign_name FROM audience WHERE id IN (:ids)",
                new MapSqlParameterSource("ids", ids),
                rs -> { out.put(rs.getString("id"), rs.getString("campaign_name")); });
        return out;
    }

    /** Latest admission day first, then month, then student, so the order is stable. */
    static Comparator<AdmissionRow> newestFirst() {
        return Comparator.comparing(AdmissionRow::day, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(AdmissionRow::month, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(AdmissionRow::userId, Comparator.nullsLast(Comparator.naturalOrder()));
    }

    /** Student details in batches, so one call never carries thousands of ids. */
    private Map<String, UserDTO> resolveUsers(Collection<String> userIds) {
        List<String> ids = userIds.stream()
                .filter(s -> s != null && !s.isBlank()).distinct().collect(Collectors.toList());
        Map<String, UserDTO> out = new LinkedHashMap<>();
        for (int from = 0; from < ids.size(); from += AUTH_BATCH_SIZE) {
            List<String> batch = ids.subList(from, Math.min(from + AUTH_BATCH_SIZE, ids.size()));
            try {
                List<UserDTO> users = authService.getUsersFromAuthServiceByUserIds(batch);
                if (users == null) continue;
                users.stream().filter(u -> u != null && u.getId() != null)
                        .forEach(u -> out.putIfAbsent(u.getId(), u));
            } catch (Exception e) {
                log.warn("[AdmissionReport] student details failed for a batch of {}: {}", batch.size(), e.getMessage());
            }
        }
        return out;
    }

    /** The course tags and custom fields an admin can pick in the report settings. */
    @Transactional(readOnly = true)
    public AdmissionReportDTO.Options getOptions(String instituteId) {
        MapSqlParameterSource p = new MapSqlParameterSource("instituteId", instituteId);
        List<String> tags = jdbc.queryForList(COURSE_TAGS_SQL, p, String.class);
        List<AdmissionReportDTO.Field> fields = jdbc.query(FIELDS_SQL, p, (rs, i) ->
                AdmissionReportDTO.Field.builder()
                        .id(rs.getString("id"))
                        .name(rs.getString("field_name"))
                        .type(rs.getString("field_type"))
                        .build());
        return AdmissionReportDTO.Options.builder().courseTags(tags).fields(fields).build();
    }

    // ─────────────────────────────────────────────────────────────────────
    // Grouping
    // ─────────────────────────────────────────────────────────────────────

    /** Rows grouped by {@code key}, biggest first (admissions, then fees). */
    static List<AdmissionReportDTO.Row> group(List<AdmissionRow> rows, Function<AdmissionRow, String> key,
                                              Function<String, String> label, List<String> courseTags) {
        Map<String, List<AdmissionRow>> byKey = new LinkedHashMap<>();
        rows.forEach(r -> byKey.computeIfAbsent(key.apply(r), k -> new ArrayList<>()).add(r));
        List<AdmissionReportDTO.Row> out = new ArrayList<>();
        byKey.forEach((k, list) -> {
            AdmissionReportDTO.Row row = total(list, courseTags);
            row.setKey(k);
            row.setLabel(label.apply(k));
            out.add(row);
        });
        out.sort(Comparator.comparingLong(AdmissionReportDTO.Row::getAdmissions).reversed()
                .thenComparing(Comparator.comparingDouble(AdmissionReportDTO.Row::getFees).reversed()));
        return out;
    }

    static AdmissionReportDTO.Row total(List<AdmissionRow> rows, List<String> courseTags) {
        double fees = rows.stream().mapToDouble(AdmissionRow::fee).sum();
        double paid = rows.stream().mapToDouble(AdmissionRow::paid).sum();
        Map<String, Long> tagCounts = new LinkedHashMap<>();
        courseTags.forEach(t -> tagCounts.put(t, 0L));
        rows.forEach(r -> tagCounts.merge(r.tag(), 1L, Long::sum));
        return AdmissionReportDTO.Row.builder()
                .admissions(rows.size())
                .fees(round2(fees))
                .paid(round2(paid))
                .due(round2(fees - paid))
                .tagCounts(tagCounts)
                .build();
    }

    /** The institute's group order first (only tags that occur), then the rest by admissions. */
    static List<String> orderedTags(List<AdmissionRow> rows, List<String> tagOrder) {
        Map<String, Long> counts = rows.stream()
                .collect(Collectors.groupingBy(AdmissionRow::tag, LinkedHashMap::new, Collectors.counting()));
        Set<String> out = new LinkedHashSet<>();
        tagOrder.stream().filter(counts::containsKey).forEach(out::add);
        counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(e -> e.getKey().isEmpty() ? "￿" : e.getKey()))
                .forEach(e -> out.add(e.getKey()));
        return new ArrayList<>(out);
    }

    // ─────────────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────────────

    private String fieldName(String fieldId) {
        try {
            List<String> found = jdbc.queryForList(FIELD_NAME_SQL,
                    new MapSqlParameterSource("fieldId", fieldId), String.class);
            return found.isEmpty() ? null : found.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    private String resolveCurrency(String instituteId) {
        try {
            List<String> found = jdbc.queryForList(CURRENCY_SQL,
                    new MapSqlParameterSource("instituteId", instituteId), String.class);
            return found.isEmpty() || found.get(0) == null ? DEFAULT_CURRENCY : found.get(0);
        } catch (Exception e) {
            return DEFAULT_CURRENCY;
        }
    }

    private Map<String, String> resolveNames(Collection<String> userIds) {
        List<String> ids = userIds.stream()
                .filter(s -> s != null && !s.isBlank()).distinct().collect(Collectors.toList());
        if (ids.isEmpty()) return Collections.emptyMap();
        try {
            List<UserDTO> users = authService.getUsersFromAuthServiceByUserIds(ids);
            if (users == null) return Collections.emptyMap();
            return users.stream()
                    .filter(u -> u != null && u.getId() != null)
                    .collect(Collectors.toMap(UserDTO::getId,
                            u -> Optional.ofNullable(u.getFullName()).orElse(u.getId()), (a, b) -> a));
        } catch (Exception e) {
            log.warn("[AdmissionReport] name hydration failed: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    /**
     * The admission rows of the range (one per student x month), exactly as the Admissions tab
     * counts them, for the other report tabs to count admissions the same way. No custom field.
     */
    List<AdmissionRow> admissionRows(String instituteId, String fromDate, String toDate, String scopeCsv,
                                    String centreCsv) {
        return queryRows(instituteId, fromDate, toDate, scopeCsv, centreCsv, settingService.get(instituteId), null);
    }

    private List<AdmissionRow> queryRows(String instituteId, String fromDate, String toDate, String scopeCsv,
                                         String centreCsv, LeadReportSettingService.ReportSettings settings, String fieldId) {
        ZoneId zone = safeZone(settings.timezone());
        LocalDate today = LocalDate.now(zone);
        LocalDate to = parseOr(toDate, today);
        LocalDate from = parseOr(fromDate, to.minusDays(DEFAULT_RANGE_DAYS - 1L));
        List<String> tagOrder = settings.courseGroupOrder() == null ? List.of() : settings.courseGroupOrder();

        MapSqlParameterSource p = ReportSourceSql.bind(new MapSqlParameterSource(), settings)
                .addValue("instituteId", instituteId)
                .addValue("tz", zone.getId())
                .addValue("fromDay", java.sql.Date.valueOf(from), Types.DATE)
                .addValue("toDay", java.sql.Date.valueOf(to.plusDays(1)), Types.DATE)
                .addValue("fromTs", utcWallClock(from, zone), Types.VARCHAR)
                .addValue("toTs", utcWallClock(to.plusDays(1), zone), Types.VARCHAR)
                .addValue("scopeCsv", scopeCsv, Types.VARCHAR)
                .addValue("centreCsv", centreCsv, Types.VARCHAR)
                .addValue("tagOrderCsv", String.join(",", tagOrder), Types.VARCHAR)
                .addValue("fieldId", fieldId, Types.VARCHAR);
        String sql = ADMISSIONS_SQL.replace("%FIELD_CTE%", fieldId != null ? FIELD_VALUE_CTE : NO_FIELD_VALUE_CTE);

        return jdbc.query(sql, p, (rs, i) -> new AdmissionRow(
                rs.getString("user_id"),
                rs.getString("month"),
                rs.getString("package_id"),
                rs.getString("package_name"),
                emptyToBlank(rs.getString("tag")),
                rs.getInt("n_courses"),
                rs.getDouble("fee"),
                rs.getDouble("paid"),
                Optional.ofNullable(rs.getString("source_type")).orElse(UNKNOWN),
                rs.getBoolean("from_campaign"),
                rs.getString("counsellor_id"),
                trimToNull(rs.getString("field_value")),
                rs.getString("first_audience_id"),
                rs.getString("first_day"),
                rs.getString("course_names"),
                trimToNull(rs.getString("centre_id")),
                new Extra(rs.getString("enrollment_numbers"), rs.getString("statuses"), rs.getInt("installments"),
                        rs.getInt("installments_pending"), rs.getString("next_due"))));
    }

    /** The day's local midnight in {@code zone}, as the UTC wall clock created_at is stored in. */
    static String utcWallClock(LocalDate day, ZoneId zone) {
        return day.atStartOfDay(zone).withZoneSameInstant(java.time.ZoneOffset.UTC).toLocalDateTime().toString();
    }

    private ZoneId safeZone(String tz) {
        try {
            return ZoneId.of(tz);
        } catch (Exception e) {
            return ZoneId.of(LeadReportSettingService.DEFAULT_TIMEZONE);
        }
    }

    private static LocalDate parseOr(String iso, LocalDate fallback) {
        if (iso == null || iso.isBlank()) return fallback;
        try {
            return LocalDate.parse(iso.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String trimToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private static String emptyToBlank(String s) {
        return s == null ? "" : s.trim();
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
