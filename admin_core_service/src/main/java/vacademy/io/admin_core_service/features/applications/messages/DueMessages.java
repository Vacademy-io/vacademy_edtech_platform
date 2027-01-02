package vacademy.io.admin_core_service.features.applications.messages;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/** Who should get something now. Times are kept in UTC, as the database stores them. */
@Repository
@RequiredArgsConstructor
public class DueMessages {

    /** After a stop of the service, what was due longer ago than this is left out rather than sent late. */
    static final Duration LATEST = Duration.ofDays(3);
    /** Between two reminders to one family. Less than a day, so that a daily one keeps its hour. */
    static final Duration APART = Duration.ofHours(20);

    private final NamedParameterJdbcTemplate jdbc;

    /**
     * The latest enquiry of each person for each open intake of the process: not opted out, not paused, not at a
     * stage that stops the invitations, and not applied.
     */
    private static final String OPEN_ENQUIRIES = """
            WITH asked AS (
                SELECT DISTINCT ON (r.user_id, li.intake_id) r.id AS response_id, r.user_id, r.parent_name, r.parent_mobile,
                       r.parent_email, r.created_at, li.intake_id, r.user_id || ':' || li.intake_id AS subject_key
                FROM intake i
                JOIN lead_interest li ON li.intake_id = i.id
                JOIN audience_response r ON r.id = li.response_id
                WHERE i.application_flow_id = :flowId AND i.status = 'ACTIVE'
                  AND (i.opens_on IS NULL OR i.opens_on <= :today) AND (i.closes_on IS NULL OR i.closes_on >= :today)
                  AND r.user_id IS NOT NULL AND r.audience_status = 'ACTIVE'
                ORDER BY r.user_id, li.intake_id, r.created_at DESC
            ), enquiry AS (
                SELECT a.* FROM asked a
                WHERE NOT EXISTS (SELECT 1 FROM admission_message_pause z WHERE z.flow_id = :flowId AND z.user_id = a.user_id)
                  AND NOT EXISTS (SELECT 1 FROM audience_response o JOIN audience oa ON oa.id = o.audience_id
                                  WHERE o.user_id = a.user_id AND oa.institute_id = :instituteId AND o.overall_status = 'OPTED_OUT')
                  AND NOT EXISTS (SELECT 1 FROM user_lead_profile u WHERE u.user_id = a.user_id
                                  AND u.institute_id = :instituteId AND u.conversion_status IN (:stopStages))
                  AND NOT EXISTS (SELECT 1 FROM admission_application x JOIN onboarding_instance run ON run.id = x.onboarding_instance_id
                                  WHERE x.intake_id = a.intake_id AND a.user_id IN (run.subject_user_id, run.resolved_subject_user_id))
                  AND NOT EXISTS (SELECT 1 FROM onboarding_instance run WHERE run.flow_id = :flowId AND run.status = 'IN_PROGRESS'
                                  AND a.user_id IN (run.subject_user_id, run.resolved_subject_user_id))
            )
            """;

    private static final String NOT_REMINDED_TODAY = """
             NOT EXISTS (SELECT 1 FROM admission_message_delivery d WHERE d.user_id = %s
                         AND d.institute_id = :instituteId AND d.channel IS DISTINCT FROM 'STAFF' AND d.created_at > :lately)
            """;

    /** Not sent yet, not paused, and for a reminder not on the day of another message. m and p are the message and the person. */
    private static String stillWanted(String isReminder) {
        return """
                 AND NOT EXISTS (SELECT 1 FROM admission_message_pause z WHERE z.flow_id = :flowId AND z.user_id = p.user_id)
                 AND (NOT (%s) OR %s)
                """.formatted(isReminder, NOT_REMINDED_TODAY.formatted("p.user_id"));
    }

    private static String notSent(String subjectKey) {
        return " AND NOT EXISTS (SELECT 1 FROM admission_message_delivery d WHERE d.message_id = m.id AND d.subject_key = " + subjectKey + ")";
    }

    public record Enquiry(String messageId, String responseId, String intakeId, String subjectKey, String userId, String name,
                          String phone, String email) {
    }

    /**
     * The next invitation of each enquiry. The first goes some days after the enquiry, each further one some days after
     * the one before it. Enquiries older than the switch get the first one right away, when staff asked for them too.
     *
     * @param byWhatsApp invitations that can go by WhatsApp now
     * @param byEmail    invitations that may go by email
     */
    List<Enquiry> invitations(MessagePlan plan, Collection<String> byWhatsApp, Collection<String> byEmail, Instant now, int limit) {
        return jdbc.query(OPEN_ENQUIRIES + """
                SELECT e.*, next.id AS message_id FROM enquiry e
                CROSS JOIN LATERAL (
                    SELECT m.id FROM admission_message m
                    WHERE m.flow_id = :flowId AND m.status = 'ACTIVE' AND m.is_on AND m.moment = 'INVITE'
                      AND NOT EXISTS (SELECT 1 FROM admission_message_delivery d WHERE d.message_id = m.id AND d.subject_key = e.subject_key)
                    ORDER BY m.position, m.id LIMIT 1) next
                CROSS JOIN LATERAL (
                    SELECT MAX(d.created_at) AS at FROM admission_message_delivery d
                    WHERE d.flow_id = :flowId AND d.subject_key = e.subject_key AND d.moment = 'INVITE') last
                WHERE CASE WHEN last.at IS NOT NULL THEN last.at <= :previousBefore
                           WHEN e.created_at >= :onSince THEN e.created_at <= :enquiredBefore
                           ELSE :everybody END
                  AND ((next.id IN (:byWhatsApp) AND LENGTH(REGEXP_REPLACE(COALESCE(e.parent_mobile, ''), '[^0-9]', '', 'g')) >= 8)
                       OR (next.id IN (:byEmail) AND e.parent_email LIKE '%@%'))
                """ + " AND " + NOT_REMINDED_TODAY.formatted("e.user_id") + " ORDER BY e.created_at LIMIT :limit",
                params(plan, now).addValue("limit", limit).addValue("everybody", plan.isInviteEverybody())
                        .addValue("onSince", time(since(plan, now)))
                        .addValue("enquiredBefore", time(now.minus(Duration.ofDays(plan.getInviteAfterDays()))))
                        // An hour early, or a daily run that starts a minute late would slip by a day each time.
                        .addValue("previousBefore", time(now.minus(Duration.ofDays(plan.getInviteEveryDays())).plus(Duration.ofHours(1))))
                        .addValue("byWhatsApp", orNone(byWhatsApp)).addValue("byEmail", orNone(byEmail)),
                (rs, n) -> enquiry(rs, rs.getString("message_id")));
    }

    /** Got the last invitation, had the usual time after it, and still has not applied. */
    List<Enquiry> unanswered(MessagePlan plan, String staffMessageId, Instant now, int limit) {
        return jdbc.query(OPEN_ENQUIRIES + """
                SELECT e.* FROM enquiry e
                WHERE EXISTS (SELECT 1 FROM admission_message m WHERE m.flow_id = :flowId AND m.status = 'ACTIVE' AND m.is_on AND m.moment = 'INVITE')
                  AND NOT EXISTS (SELECT 1 FROM admission_message m
                                  WHERE m.flow_id = :flowId AND m.status = 'ACTIVE' AND m.is_on AND m.moment = 'INVITE'
                                    AND NOT EXISTS (SELECT 1 FROM admission_message_delivery d WHERE d.message_id = m.id AND d.subject_key = e.subject_key))
                  AND NOT EXISTS (SELECT 1 FROM admission_message_delivery d WHERE d.message_id = :staffMessageId AND d.subject_key = e.subject_key)
                  AND (SELECT MAX(d.created_at) FROM admission_message_delivery d
                       WHERE d.flow_id = :flowId AND d.subject_key = e.subject_key AND d.moment = 'INVITE') <= :previousBefore
                ORDER BY e.created_at LIMIT :limit
                """, params(plan, now).addValue("limit", limit).addValue("staffMessageId", staffMessageId)
                        .addValue("previousBefore", time(now.minus(Duration.ofDays(plan.getInviteEveryDays())))),
                (rs, n) -> enquiry(rs, null));
    }

    /** How many enquiries are open now, for staff deciding whether to invite everybody. */
    long openEnquiries(MessagePlan plan, Instant now) {
        Long count = jdbc.queryForObject(OPEN_ENQUIRIES + "SELECT COUNT(*) FROM enquiry", params(plan, now), Long.class);
        return count == null ? 0 : count;
    }

    /** @param subjectKey the step, offer or run the message is about */
    public record Step(String messageId, String subjectKey, String userId, String stepInstanceId, String runId, LocalDate lastDay) {
    }

    /** Steps that opened the given days ago. Whether the family is who it waits for is looked up by the caller. */
    List<Step> steps(MessagePlan plan, Instant now, int limit) {
        return jdbc.query("""
                SELECT m.id AS message_id, si.id AS subject_key, si.id AS step_instance_id, run.id AS run_id, p.user_id,
                       CAST(NULL AS DATE) AS last_day
                FROM admission_message m
                JOIN onboarding_step_instance si ON si.step_id = m.step_id AND si.status = 'IN_PROGRESS'
                JOIN onboarding_instance run ON run.id = si.onboarding_instance_id AND run.status = 'IN_PROGRESS'
                CROSS JOIN LATERAL (SELECT COALESCE(NULLIF(run.resolved_subject_user_id, ''), run.subject_user_id) AS user_id) p
                WHERE m.flow_id = :flowId AND m.status = 'ACTIVE' AND m.is_on AND m.moment = 'STEP'
                  AND si.entered_at + m.after_days * INTERVAL '1 day' BETWEEN GREATEST(m.on_since, :oldest) AND :now
                """ + stillWanted("m.after_days > 0") + notSent("si.id") + " ORDER BY si.entered_at LIMIT :limit",
                params(plan, now).addValue("limit", limit), DueMessages::step);
    }

    /** Offers that run out in the given number of days. */
    List<Step> expiringOffers(MessagePlan plan, Instant now, int limit) {
        return jdbc.query("""
                SELECT m.id AS message_id, c.id || ':' || c.offer_expires_on AS subject_key, CAST(NULL AS VARCHAR) AS step_instance_id,
                       run.id AS run_id, p.user_id, c.offer_expires_on AS last_day
                FROM admission_message m
                JOIN onboarding_instance run ON run.flow_id = m.flow_id AND run.status = 'IN_PROGRESS'
                JOIN admission_application a ON a.onboarding_instance_id = run.id
                JOIN admission_application_choice c ON c.application_id = a.id AND c.decision = 'OFFERED'
                CROSS JOIN LATERAL (SELECT COALESCE(NULLIF(run.resolved_subject_user_id, ''), run.subject_user_id) AS user_id) p
                WHERE m.flow_id = :flowId AND m.status = 'ACTIVE' AND m.is_on AND m.moment = 'OFFER_EXPIRING'
                  AND c.offer_expires_on BETWEEN :today AND :today + m.after_days
                """ + stillWanted("TRUE") + notSent("c.id || ':' || c.offer_expires_on") + " ORDER BY c.offer_expires_on LIMIT :limit",
                params(plan, now).addValue("limit", limit), DueMessages::step);
    }

    List<Step> admitted(MessagePlan plan, Instant now, int limit) {
        return jdbc.query("""
                SELECT m.id AS message_id, run.id AS subject_key, CAST(NULL AS VARCHAR) AS step_instance_id, run.id AS run_id,
                       p.user_id, CAST(NULL AS DATE) AS last_day
                FROM admission_message m
                JOIN onboarding_instance run ON run.flow_id = m.flow_id AND run.status = 'COMPLETED'
                CROSS JOIN LATERAL (SELECT COALESCE(NULLIF(run.resolved_subject_user_id, ''), run.subject_user_id) AS user_id) p
                WHERE m.flow_id = :flowId AND m.status = 'ACTIVE' AND m.is_on AND m.moment = 'ADMITTED'
                  AND run.completed_at + m.after_days * INTERVAL '1 day' BETWEEN GREATEST(m.on_since, :oldest) AND :now
                """ + stillWanted("FALSE") + notSent("run.id") + " ORDER BY run.completed_at LIMIT :limit",
                params(plan, now).addValue("limit", limit), DueMessages::step);
    }

    private static Enquiry enquiry(ResultSet rs, String messageId) throws SQLException {
        return new Enquiry(messageId, rs.getString("response_id"), rs.getString("intake_id"), rs.getString("subject_key"),
                rs.getString("user_id"), rs.getString("parent_name"), rs.getString("parent_mobile"), rs.getString("parent_email"));
    }

    private static Step step(ResultSet rs, int row) throws SQLException {
        return new Step(rs.getString("message_id"), rs.getString("subject_key"), rs.getString("user_id"),
                rs.getString("step_instance_id"), rs.getString("run_id"), rs.getObject("last_day", LocalDate.class));
    }

    private static Instant since(MessagePlan plan, Instant now) {
        return plan.getInviteOnSince() == null ? now : plan.getInviteOnSince().toInstant();
    }

    private static MapSqlParameterSource params(MessagePlan plan, Instant now) {
        return new MapSqlParameterSource("flowId", plan.getFlowId()).addValue("instituteId", plan.getInstituteId())
                .addValue("stopStages", plan.stopStages()).addValue("today", LocalDate.ofInstant(now, plan.zone()))
                .addValue("now", time(now)).addValue("lately", time(now.minus(APART))).addValue("oldest", time(now.minus(LATEST)));
    }

    private static Timestamp time(Instant at) {
        return Timestamp.from(at);
    }

    private static Collection<String> orNone(Collection<String> ids) {
        return ids.isEmpty() ? List.of("") : ids;
    }
}
