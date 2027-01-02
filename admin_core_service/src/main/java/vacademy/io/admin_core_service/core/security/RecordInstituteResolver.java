package vacademy.io.admin_core_service.core.security;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Resolves the institute a record belongs to from the server's own data, for the record
 * checks of {@link InstituteAccessValidator#guardRecord} and of {@link OwnRecordsGuard}. Each
 * method returns the distinct institute ids it found (empty when the record does not exist or
 * carries no institute), most of them with one statement.
 *
 * <p>The lookups run on a small pool of their own against the primary database, so they never
 * wait behind, or take a connection from, the application's pools. A lookup gives up when no
 * connection is free within {@code security.institute-guards.lookup.wait-ms} (default 400) or
 * the statement runs longer than {@value #QUERY_TIMEOUT_SECONDS} second; the caller of
 * {@code guardRecord} then sees an exception.
 */
@Component
public class RecordInstituteResolver {

    private static final int QUERY_TIMEOUT_SECONDS = 1;

    /** A plan's institute: its fee bills', else its enrolment invite's (same order as the fee side view). */
    static final String PLAN_INSTITUTE = "COALESCE("
            + "(SELECT sfp.institute_id FROM student_fee_payment sfp WHERE sfp.user_plan_id = up.id "
            + "AND sfp.institute_id IS NOT NULL AND sfp.institute_id <> '' LIMIT 1), "
            + "(SELECT ei.institute_id FROM enroll_invite ei WHERE ei.id = up.enroll_invite_id))";

    /** An id column of type text read as the uuid it holds; null when it holds none, so the join finds nothing. */
    private static final String AS_UUID = "CASE WHEN length(%1$s) = 36 "
            + "AND %1$s ~* '^[0-9a-f]+-[0-9a-f]+-[0-9a-f]+-[0-9a-f]+-[0-9a-f]+$' THEN CAST(%1$s AS uuid) END";

    /**
     * Joins of a lead {@code ar} to where its institute is: its list, or for the lead of an
     * application, which has no list, the stage the application is in (the rule of
     * AudienceResponseRepository#isApplicantLeadInInstitute). All on primary keys.
     */
    static final String LEAD_OWNER = " LEFT JOIN audience a ON a.id = ar.audience_id "
            + "LEFT JOIN applicant ap ON ar.audience_id IS NULL AND ap.id = " + AS_UUID.formatted("ar.applicant_id")
            + " LEFT JOIN application_stage st ON st.id = " + AS_UUID.formatted("ap.application_stage_id");

    private final HikariDataSource pool;
    private final NamedParameterJdbcTemplate jdbc;
    /**
     * For lookups in the middle of the caller's work. A connection that is taken inside a transaction stays
     * with it until it ends, and a workflow that an event or an enrolment starts runs in one from its first
     * step to its last: a transaction of the lookup's own gives the connection back as soon as the answer is
     * there.
     */
    private final TransactionOperations ownTransaction;

    @Autowired
    public RecordInstituteResolver(
            @Qualifier("masterDataSourceProperties") DataSourceProperties primary,
            @Value("${security.institute-guards.lookup.pool-size:2}") int poolSize,
            @Value("${security.institute-guards.lookup.wait-ms:400}") long waitMs) {
        // Created on first use; nothing here opens a connection.
        pool = new HikariDataSource();
        pool.setPoolName("institute-guard-lookups");
        pool.setJdbcUrl(primary.determineUrl());
        pool.setUsername(primary.determineUsername());
        pool.setPassword(primary.determinePassword());
        if (primary.getDriverClassName() != null) {
            pool.setDriverClassName(primary.getDriverClassName());
        }
        pool.setMaximumPoolSize(Math.max(1, poolSize));
        pool.setMinimumIdle(1);
        pool.setConnectionTimeout(Math.max(300, waitMs));
        pool.setValidationTimeout(250);
        pool.setIdleTimeout(120_000);
        pool.setMaxLifetime(600_000);
        pool.setInitializationFailTimeout(-1);
        JdbcTemplate own = new JdbcTemplate(pool);
        own.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
        this.jdbc = new NamedParameterJdbcTemplate(own);
        TransactionTemplate apart = new TransactionTemplate(new DataSourceTransactionManager(pool));
        apart.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.ownTransaction = apart;
    }

    @PreDestroy
    void close() {
        pool.close();
    }

    /** Most ids of one IN list of {@link #ofOtherInstitutes}. */
    static final int IDS_PER_STATEMENT = 500;

    /**
     * The records {@link #ofOtherInstitutes} looks up. Each statement answers rows of a record id and an
     * institute it belongs to, for an IN list of ids.
     */
    public enum Kind {
        PACKAGE_SESSION("SELECT ps.id, pi.institute_id FROM package_session ps "
                + "JOIN package_institute pi ON pi.package_id = ps.package_id WHERE ps.id IN (:ids)"),
        PACKAGE("SELECT pi.package_id, pi.institute_id FROM package_institute pi WHERE pi.package_id IN (:ids)"),
        LIVE_SESSION("SELECT ls.id, ls.institute_id FROM live_session ls WHERE ls.id IN (:ids)"),
        LIVE_SESSION_SCHEDULE("SELECT ss.id, ls.institute_id FROM session_schedules ss "
                + "JOIN live_session ls ON ls.id = ss.session_id WHERE ss.id IN (:ids)"),
        /** A learner's row in a batch. */
        ENROLMENT("SELECT m.id, m.institute_id FROM student_session_institute_group_mapping m WHERE m.id IN (:ids)"),
        /** A lead, in the institute {@link #institutesByLead} finds for it. */
        LEAD("SELECT ar.id, COALESCE(a.institute_id, st.institute_id) FROM audience_response ar"
                + LEAD_OWNER + " WHERE ar.id IN (:ids)"),
        WORKFLOW("SELECT w.id, w.institute_id FROM workflow w WHERE w.id IN (:ids)"),
        /**
         * A person, in the institutes {@link #ofPerson} knows them in: a lead profile only counts for someone
         * whom no enrolment and no form response places in an institute.
         */
        PERSON("SELECT m.user_id, m.institute_id FROM student_session_institute_group_mapping m "
                + "WHERE m.user_id IN (:ids) "
                + "UNION SELECT ar.user_id, a.institute_id FROM audience_response ar "
                + "JOIN audience a ON a.id = ar.audience_id WHERE ar.user_id IN (:ids) "
                + "UNION SELECT ar.student_user_id, a.institute_id FROM audience_response ar "
                + "JOIN audience a ON a.id = ar.audience_id WHERE ar.student_user_id IN (:ids) "
                + "UNION SELECT p.user_id, p.institute_id FROM user_lead_profile p WHERE p.user_id IN (:ids) "
                + "AND NOT EXISTS (SELECT 1 FROM student_session_institute_group_mapping m "
                + "WHERE m.user_id = p.user_id AND m.institute_id <> '') "
                + "AND NOT EXISTS (SELECT 1 FROM audience_response ar JOIN audience a ON a.id = ar.audience_id "
                + "WHERE ar.user_id = p.user_id AND a.institute_id <> '') "
                + "AND NOT EXISTS (SELECT 1 FROM audience_response ar JOIN audience a ON a.id = ar.audience_id "
                + "WHERE ar.student_user_id = p.user_id AND a.institute_id <> '')"),
        /** A custom field, in the institutes that use it. */
        CUSTOM_FIELD("SELECT f.custom_field_id, f.institute_id FROM institute_custom_fields f "
                + "WHERE f.custom_field_id IN (:ids)");

        private final String sql;

        Kind(String sql) {
            this.sql = sql;
        }
    }

    /** Which of these custom fields the institute uses: on the index of the institute's own rows. */
    private static final String CUSTOM_FIELDS_OF_INSTITUTE = "SELECT DISTINCT f.custom_field_id "
            + "FROM institute_custom_fields f WHERE f.institute_id = :instituteId AND f.custom_field_id IN (:ids)";

    /**
     * Those of these records that belong to other institutes only: the record is there, it carries an
     * institute, and none of its institutes is {@code instituteId}. A batch of a package that is linked to
     * several institutes belongs to each of them, and so does a person known in several. An id that names
     * nothing is not in the answer.
     *
     * <p>One statement per {@value #IDS_PER_STATEMENT} ids. Custom fields take a second one, and only for
     * ids the institute itself does not use. May be called inside a transaction.
     */
    public Set<String> ofOtherInstitutes(Kind kind, Collection<String> recordIds, String instituteId) {
        List<String> ids = clean(recordIds);
        return ids.isEmpty() ? Set.of() : ownTransaction.execute(status -> notOf(instituteId, kind, ids));
    }

    private Set<String> notOf(String instituteId, Kind kind, List<String> ids) {
        Set<String> others = new LinkedHashSet<>();
        for (int from = 0; from < ids.size(); from += IDS_PER_STATEMENT) {
            List<String> named = ids.subList(from, Math.min(ids.size(), from + IDS_PER_STATEMENT));
            if (kind == Kind.CUSTOM_FIELD) {
                named = new ArrayList<>(named);
                named.removeAll(jdbcStrings(CUSTOM_FIELDS_OF_INSTITUTE,
                        Map.of("instituteId", instituteId, "ids", new ArrayList<>(named))));
                if (named.isEmpty()) {
                    continue;
                }
            }
            Set<String> own = new LinkedHashSet<>();
            jdbc.query(kind.sql, Map.of("ids", named), rs -> {
                String institute = rs.getString(2);
                if (instituteId.equals(institute)) {
                    own.add(rs.getString(1));
                } else if (StringUtils.hasText(institute)) {
                    others.add(rs.getString(1));
                }
            });
            others.removeAll(own);
        }
        return others;
    }

    /** A user plan's owner and institute. */
    public record PlanOwner(String userId, String instituteId) {
    }

    public List<String> ofUserPlan(String userPlanId) {
        return ofUserPlans(userPlanId == null ? null : List.of(userPlanId));
    }

    public List<String> ofUserPlans(Collection<String> userPlanIds) {
        List<String> ids = clean(userPlanIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        return institutes("SELECT DISTINCT " + PLAN_INSTITUTE + " FROM user_plan up WHERE up.id IN (:ids)", ids);
    }

    /** Institute by user plan id, for the plans that exist and carry one. */
    public Map<String, String> institutesByUserPlan(Collection<String> userPlanIds) {
        List<String> ids = clean(userPlanIds);
        Map<String, String> out = new java.util.LinkedHashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        jdbc.query("SELECT up.id, " + PLAN_INSTITUTE + " AS institute_id FROM user_plan up WHERE up.id IN (:ids)",
                Map.of("ids", ids), rs -> {
                    if (StringUtils.hasText(rs.getString(2))) {
                        out.put(rs.getString(1), rs.getString(2));
                    }
                });
        return out;
    }

    /** Null when the plan does not exist. */
    public PlanOwner planOwner(String userPlanId) {
        if (!StringUtils.hasText(userPlanId)) {
            return null;
        }
        List<PlanOwner> rows = jdbc.query(
                "SELECT up.user_id, " + PLAN_INSTITUTE + " AS institute_id FROM user_plan up WHERE up.id = :id",
                Map.of("id", userPlanId),
                (rs, i) -> new PlanOwner(rs.getString(1), rs.getString(2)));
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<String> ofPaymentLog(String paymentLogId) {
        if (!StringUtils.hasText(paymentLogId)) {
            return List.of();
        }
        return institutes("SELECT DISTINCT " + PLAN_INSTITUTE + " FROM payment_log pl "
                + "JOIN user_plan up ON up.id = pl.user_plan_id WHERE pl.id IN (:ids)", List.of(paymentLogId));
    }

    /** A fee bill's own institute, else its payment option's. */
    public List<String> ofBill(String studentFeePaymentId) {
        if (!StringUtils.hasText(studentFeePaymentId)) {
            return List.of();
        }
        return institutes("SELECT DISTINCT COALESCE(NULLIF(sfp.institute_id, ''), cpo.institute_id) "
                + "FROM student_fee_payment sfp LEFT JOIN complex_payment_option cpo ON cpo.id = sfp.cpo_id "
                + "WHERE sfp.id IN (:ids)", List.of(studentFeePaymentId));
    }

    public List<String> ofPaymentOption(String cpoId) {
        if (!StringUtils.hasText(cpoId)) {
            return List.of();
        }
        return institutes("SELECT cpo.institute_id FROM complex_payment_option cpo WHERE cpo.id IN (:ids)",
                List.of(cpoId));
    }

    public List<String> ofFeeType(String feeTypeId) {
        if (!StringUtils.hasText(feeTypeId)) {
            return List.of();
        }
        return institutes("SELECT cpo.institute_id FROM fee_type ft "
                + "JOIN complex_payment_option cpo ON cpo.id = ft.cpo_id WHERE ft.id IN (:ids)", List.of(feeTypeId));
    }

    /** Every institute the packages of these batches are linked to. */
    public List<String> ofPackageSessions(Collection<String> packageSessionIds) {
        List<String> ids = clean(packageSessionIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        return institutes("SELECT DISTINCT pi.institute_id FROM package_session ps "
                + "JOIN package_institute pi ON pi.package_id = ps.package_id WHERE ps.id IN (:ids)", ids);
    }

    /**
     * The institutes each batch is linked to, one set per batch that exists. A batch whose
     * package is linked to several institutes belongs to each of them.
     */
    public List<Set<String>> ofEachPackageSession(Collection<String> packageSessionIds) {
        List<String> ids = clean(packageSessionIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<String, Set<String>> byBatch = new java.util.LinkedHashMap<>();
        jdbc.query("SELECT ps.id, pi.institute_id FROM package_session ps "
                        + "JOIN package_institute pi ON pi.package_id = ps.package_id WHERE ps.id IN (:ids)",
                Map.of("ids", ids), rs -> {
                    String institute = rs.getString(2);
                    if (StringUtils.hasText(institute)) {
                        byBatch.computeIfAbsent(rs.getString(1), k -> new LinkedHashSet<>()).add(institute);
                    }
                });
        return new ArrayList<>(byBatch.values());
    }

    public List<String> ofLiveSession(String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return List.of();
        }
        return institutes("SELECT ls.institute_id FROM live_session ls WHERE ls.id IN (:ids)", List.of(sessionId));
    }

    /**
     * The institutes of each of these records that exists. One without an institute on record has an
     * empty set; an id that names no record is not in the answer. One statement, and a second one for
     * records whose only links are marked as deleted.
     */
    public Map<String, Set<String>> institutesOf(InstituteRecord kind, Collection<String> recordIds) {
        Map<String, Set<String>> byRecord = new java.util.LinkedHashMap<>();
        List<String> ids = clean(recordIds);
        if (ids.isEmpty()) {
            return byRecord;
        }
        if (kind == InstituteRecord.PERSON) {
            return ofPeople(ids);
        }
        addInstitutes(byRecord, kind.statement, ids);
        List<String> without = byRecord.entrySet().stream().filter(e -> e.getValue().isEmpty()).map(Map.Entry::getKey).toList();
        if (kind.widerStatement != null && !without.isEmpty()) {
            addInstitutes(byRecord, kind.widerStatement, without);
        }
        return byRecord;
    }

    private void addInstitutes(Map<String, Set<String>> byRecord, String statement, List<String> ids) {
        jdbc.query(statement, Map.of("ids", ids), rs -> {
            Set<String> of = byRecord.computeIfAbsent(rs.getString(1), k -> new LinkedHashSet<>());
            if (StringUtils.hasText(rs.getString(2))) {
                of.add(rs.getString(2));
            }
        });
    }

    /** The institute(s) of a class named by its session id, its schedule id, or both. One statement. */
    public List<String> ofLiveClass(String sessionId, String scheduleId) {
        if (!StringUtils.hasText(scheduleId)) {
            return ofLiveSession(sessionId);
        }
        if (!StringUtils.hasText(sessionId)) {
            return ofLiveSessionSchedule(scheduleId);
        }
        return jdbcStrings("SELECT ls.institute_id FROM live_session ls WHERE ls.id = :sessionId "
                + "UNION SELECT ls.institute_id FROM session_schedules ss "
                + "JOIN live_session ls ON ls.id = ss.session_id WHERE ss.id = :scheduleId",
                Map.of("sessionId", sessionId, "scheduleId", scheduleId));
    }

    public List<String> ofLiveSessionSchedule(String scheduleId) {
        if (!StringUtils.hasText(scheduleId)) {
            return List.of();
        }
        return institutes("SELECT ls.institute_id FROM session_schedules ss "
                + "JOIN live_session ls ON ls.id = ss.session_id WHERE ss.id IN (:ids)", List.of(scheduleId));
    }

    /**
     * The recordings of a class date, as the JSON text they are stored in. Null when there is no
     * such date or it has none.
     */
    public String recordingsOfLiveSessionSchedule(String scheduleId) {
        if (!StringUtils.hasText(scheduleId)) {
            return null;
        }
        List<String> stored = jdbcStrings(
                "SELECT ss.provider_recordings_json FROM session_schedules ss WHERE ss.id = :id",
                Map.of("id", scheduleId));
        return stored.isEmpty() ? null : stored.get(0);
    }

    /** Campaigns (audiences): their institutes. */
    public List<String> ofAudiences(Collection<String> audienceIds) {
        List<String> ids = clean(audienceIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        return institutes("SELECT DISTINCT a.institute_id FROM audience a WHERE a.id IN (:ids)", ids);
    }

    /**
     * The institute of each of these lead lists (campaigns), by list id: null for a list that
     * carries none, and no entry for an id that no list has.
     */
    public Map<String, String> institutesByAudience(Collection<String> audienceIds) {
        return institutesById("SELECT a.id, a.institute_id FROM audience a WHERE a.id IN (:ids)", audienceIds);
    }

    /**
     * The institute of each of these leads, by lead id: its list's, or for the lead of an
     * application that of the application's stage. Null for a lead that has neither, and no entry
     * for an id that no lead has.
     */
    public Map<String, String> institutesByLead(Collection<String> leadIds) {
        return institutesById("SELECT ar.id, COALESCE(a.institute_id, st.institute_id) FROM audience_response ar"
                + LEAD_OWNER + " WHERE ar.id IN (:ids)", leadIds);
    }

    /**
     * The institute of each of these follow-ups, by follow-up id: that of the lead it is about, or
     * the one stored with it when the lead has none. No entry for an id that no follow-up has.
     */
    public Map<String, String> institutesByLeadFollowup(Collection<String> followupIds) {
        return institutesById("SELECT f.id, COALESCE(a.institute_id, st.institute_id, f.institute_id) FROM lead_followup f"
                + " LEFT JOIN audience_response ar ON ar.id = f.audience_response_id"
                + LEAD_OWNER + " WHERE f.id IN (:ids)", followupIds);
    }

    /** The institute of each of these lead statuses, by status id; no entry for an id that no status has. */
    public Map<String, String> institutesByLeadStatus(Collection<String> statusIds) {
        return institutesById("SELECT s.id, s.institute_id FROM lead_status s WHERE s.id IN (:ids)", statusIds);
    }

    /** The institute of each of these lead tiers, by tier id; no entry for an id that no tier has. */
    public Map<String, String> institutesByLeadTier(Collection<String> tierIds) {
        return institutesById("SELECT t.id, t.institute_id FROM lead_tier t WHERE t.id IN (:ids)", tierIds);
    }

    /** An admission / enquiry response row: the institute of its campaign. */
    public List<String> ofAudienceResponse(String audienceResponseId) {
        if (!StringUtils.hasText(audienceResponseId)) {
            return List.of();
        }
        return institutes("SELECT a.institute_id FROM audience_response ar "
                + "JOIN audience a ON a.id = ar.audience_id WHERE ar.id IN (:ids)", List.of(audienceResponseId));
    }

    /** An applicant: the institute of its application stage. */
    public List<String> ofApplicant(String applicantId) {
        UUID id = uuid(applicantId);
        if (id == null) {
            return List.of();
        }
        return jdbcStrings("SELECT st.institute_id FROM applicant ap "
                + "JOIN application_stage st ON CAST(st.id AS varchar) = ap.application_stage_id "
                + "WHERE ap.id = :id", Map.of("id", id));
    }

    public List<String> ofApplicationStage(String applicationStageId) {
        UUID id = uuid(applicationStageId);
        if (id == null) {
            return List.of();
        }
        return jdbcStrings("SELECT st.institute_id FROM application_stage st WHERE st.id = :id", Map.of("id", id));
    }

    /** Every institute a learner holds an enrolment row in. */
    public List<String> ofLearner(String learnerUserId) {
        if (!StringUtils.hasText(learnerUserId)) {
            return List.of();
        }
        return institutes("SELECT DISTINCT m.institute_id FROM student_session_institute_group_mapping m "
                + "WHERE m.user_id IN (:ids)", List.of(learnerUserId));
    }

    /**
     * Institutes a person is known in: those of {@link #ofLearnerOrLead}, and for someone with
     * neither an enrolment nor a form response the institutes they have a lead profile in. Next
     * to an enrolment or a form response a lead profile adds no institute.
     */
    public List<String> ofPerson(String userId) {
        List<String> onRecord = ofLearnerOrLead(userId);
        if (!onRecord.isEmpty() || !StringUtils.hasText(userId)) {
            return onRecord;
        }
        return institutes("SELECT p.institute_id FROM user_lead_profile p WHERE p.user_id IN (:ids)", List.of(userId));
    }

    /** How many people one statement of {@link #ofPeople} asks about; a longer list takes one more for each such part. */
    static final int PEOPLE_PER_STATEMENT = 1000;

    /** The person, an institute they are on record in, and 1 for a row that is a lead profile. */
    private static final String PEOPLE = "SELECT m.user_id, m.institute_id, 0 FROM student_session_institute_group_mapping m "
            + "WHERE m.user_id IN (:ids) "
            + "UNION SELECT ar.user_id, a.institute_id, 0 FROM audience_response ar "
            + "JOIN audience a ON a.id = ar.audience_id WHERE ar.user_id IN (:ids) "
            + "UNION SELECT ar.student_user_id, a.institute_id, 0 FROM audience_response ar "
            + "JOIN audience a ON a.id = ar.audience_id WHERE ar.student_user_id IN (:ids) "
            + "UNION SELECT p.user_id, p.institute_id, 1 FROM user_lead_profile p WHERE p.user_id IN (:ids)";

    /**
     * {@link #ofPerson} for many people: for each of these user ids the institutes that person is
     * known in, with the same meaning, and an empty set for someone on record nowhere. An id
     * without text is left out. One statement for the whole list, whatever its length up to
     * {@link #PEOPLE_PER_STATEMENT} people.
     */
    public Map<String, Set<String>> ofPeople(Collection<String> userIds) {
        Map<String, Set<String>> known = new java.util.LinkedHashMap<>();
        if (userIds != null) {
            for (String id : userIds) {
                if (StringUtils.hasText(id)) {
                    known.putIfAbsent(id, new LinkedHashSet<>());
                }
            }
        }
        // Counted only for someone with neither an enrolment nor a form response, as in ofPerson.
        Map<String, Set<String>> ofLeadProfiles = new java.util.HashMap<>();
        for (List<String> ids : parts(new ArrayList<>(known.keySet()))) {
            jdbc.query(PEOPLE, Map.of("ids", ids), rs -> {
                Set<String> institutes = known.get(rs.getString(1));
                String institute = rs.getString(2);
                if (institutes == null || !StringUtils.hasText(institute)) {
                    return;
                }
                if (rs.getInt(3) == 0) {
                    institutes.add(institute);
                } else {
                    ofLeadProfiles.computeIfAbsent(rs.getString(1), k -> new LinkedHashSet<>()).add(institute);
                }
            });
        }
        ofLeadProfiles.forEach((person, institutes) -> {
            if (known.get(person).isEmpty()) {
                known.get(person).addAll(institutes);
            }
        });
        return known;
    }

    private static List<List<String>> parts(List<String> ids) {
        List<List<String>> parts = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += PEOPLE_PER_STATEMENT) {
            parts.add(ids.subList(from, Math.min(ids.size(), from + PEOPLE_PER_STATEMENT)));
        }
        return parts;
    }

    /**
     * Institutes a person is known in through an enrolment row of any status or a form response
     * (their own, or one about them). A lead profile is derived data and is not counted.
     */
    public List<String> ofLearnerOrLead(String userId) {
        if (!StringUtils.hasText(userId)) {
            return List.of();
        }
        return institutes("SELECT m.institute_id FROM student_session_institute_group_mapping m WHERE m.user_id IN (:ids) "
                + "UNION SELECT a.institute_id FROM audience_response ar JOIN audience a ON a.id = ar.audience_id "
                + "WHERE ar.user_id IN (:ids) OR ar.student_user_id IN (:ids)", List.of(userId));
    }

    public List<String> ofLeadProfile(String id) {
        return byId("user_lead_profile", id);
    }

    public List<String> ofInvoice(String id) {
        return byId("invoice", id);
    }

    public List<String> ofCounselorPool(String id) {
        return byId("counselor_pool", id);
    }

    public List<String> ofTemplate(String id) {
        return byId("templates", id);
    }

    public List<String> ofChapter(String chapterId) {
        return !StringUtils.hasText(chapterId) ? List.of()
                : institutes("SELECT DISTINCT pi.institute_id FROM chapter_package_session_mapping c "
                + "JOIN package_session ps ON ps.id = c.package_session_id "
                + "JOIN package_institute pi ON pi.package_id = ps.package_id WHERE c.chapter_id IN (:ids)", List.of(chapterId));
    }

    /** @param table one of the names above, never from a request */
    private List<String> byId(String table, String id) {
        return !StringUtils.hasText(id) ? List.of()
                : institutes("SELECT t.institute_id FROM " + table + " t WHERE t.id IN (:ids)", List.of(id));
    }

    /** Every institute any of these learners holds an enrolment row in. */
    public List<String> ofLearners(Collection<String> learnerUserIds) {
        List<String> ids = clean(learnerUserIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        return institutes("SELECT DISTINCT m.institute_id FROM student_session_institute_group_mapping m "
                + "WHERE m.user_id IN (:ids)", ids);
    }

    /** The sub-organizations a user is assigned to through an ACTIVE sub-organization team row. */
    public List<String> subOrgsAssignedTo(String userId) {
        if (!StringUtils.hasText(userId)) {
            return List.of();
        }
        return institutes("SELECT DISTINCT f.suborg_id FROM faculty_subject_package_session_mapping f "
                + "WHERE f.user_id IN (:ids) AND f.linkage_type = 'SUB_ORG' AND f.suborg_id IS NOT NULL "
                + "AND f.status = 'ACTIVE'", List.of(userId));
    }

    /** The parent institute(s) a sub-organization is linked under. */
    public List<String> ofSubOrg(String subOrgId) {
        if (!StringUtils.hasText(subOrgId)) {
            return List.of();
        }
        return institutes("SELECT DISTINCT so.institute_id FROM institute_suborg so WHERE so.suborg_id IN (:ids)",
                List.of(subOrgId));
    }

    /**
     * Those of {@code ids} that name a sub-organization linked under {@code instituteId}, by a
     * link of any status as in {@link #ofSubOrg}. One statement for up to
     * {@link #PEOPLE_PER_STATEMENT} ids.
     */
    public Set<String> subOrgsLinkedUnder(String instituteId, Collection<String> ids) {
        Set<String> linked = new LinkedHashSet<>();
        if (!StringUtils.hasText(instituteId)) {
            return linked;
        }
        for (List<String> part : parts(clean(ids))) {
            linked.addAll(jdbcStrings("SELECT DISTINCT so.suborg_id FROM institute_suborg so "
                    + "WHERE so.institute_id = :institute AND so.suborg_id IN (:ids)",
                    Map.of("institute", instituteId, "ids", part)));
        }
        return linked;
    }

    /**
     * True when {@code userId} holds an ACTIVE enrolment row carrying the sub-organization
     * ADMIN role - in {@code subOrgId}, in {@code packageSessionId} and under
     * {@code instituteId}, each when given.
     */
    public boolean isActiveSubOrgAdmin(String userId, String subOrgId, String packageSessionId,
                                       String instituteId) {
        if (!StringUtils.hasText(userId)) {
            return false;
        }
        StringBuilder sql = new StringBuilder("SELECT 1 FROM student_session_institute_group_mapping m "
                + "WHERE m.user_id = :userId AND m.status = 'ACTIVE' AND m.sub_org_id IS NOT NULL "
                + "AND m.comma_separated_org_roles LIKE '%ADMIN%'");
        Map<String, Object> params = new java.util.HashMap<>();
        params.put("userId", userId);
        if (StringUtils.hasText(subOrgId)) {
            sql.append(" AND m.sub_org_id = :subOrgId");
            params.put("subOrgId", subOrgId);
        }
        if (StringUtils.hasText(packageSessionId)) {
            sql.append(" AND m.package_session_id = :packageSessionId");
            params.put("packageSessionId", packageSessionId);
        }
        if (StringUtils.hasText(instituteId)) {
            sql.append(" AND m.institute_id = :instituteId");
            params.put("instituteId", instituteId);
        }
        sql.append(" LIMIT 1");
        return !jdbc.queryForList(sql.toString(), params).isEmpty();
    }

    /**
     * True when {@code adminUserId} is an ACTIVE sub-organization ADMIN of a sub-organization
     * in which {@code memberUserId} holds an enrolment row.
     */
    public boolean isSubOrgAdminOfMember(String adminUserId, String memberUserId) {
        if (!StringUtils.hasText(adminUserId) || !StringUtils.hasText(memberUserId)) {
            return false;
        }
        return !jdbc.queryForList("SELECT 1 FROM student_session_institute_group_mapping a "
                + "WHERE a.user_id = :admin AND a.status = 'ACTIVE' AND a.sub_org_id IS NOT NULL "
                + "AND a.comma_separated_org_roles LIKE '%ADMIN%' AND EXISTS ("
                + "SELECT 1 FROM student_session_institute_group_mapping m "
                + "WHERE m.user_id = :member AND m.sub_org_id = a.sub_org_id) LIMIT 1",
                Map.of("admin", adminUserId, "member", memberUserId)).isEmpty();
    }

    /** @param sql reads the id and the institute of the rows with these ids */
    private Map<String, String> institutesById(String sql, Collection<String> ids) {
        List<String> asked = clean(ids);
        Map<String, String> out = new java.util.LinkedHashMap<>();
        if (!asked.isEmpty()) {
            jdbc.query(sql, Map.of("ids", asked), rs -> {
                String institute = rs.getString(2);
                out.put(rs.getString(1), StringUtils.hasText(institute) ? institute : null);
            });
        }
        return out;
    }

    private List<String> institutes(String sql, List<String> ids) {
        return jdbcStrings(sql, Map.of("ids", ids));
    }

    private List<String> jdbcStrings(String sql, Map<String, ?> params) {
        List<String> out = new ArrayList<>();
        for (String id : jdbc.queryForList(sql, params, String.class)) {
            if (StringUtils.hasText(id) && !out.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    private static List<String> clean(Collection<String> ids) {
        if (ids == null) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String id : ids) {
            if (StringUtils.hasText(id)) {
                out.add(id.trim());
            }
        }
        return new ArrayList<>(out);
    }

    private static UUID uuid(String id) {
        if (!StringUtils.hasText(id)) {
            return null;
        }
        try {
            return UUID.fromString(id.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
