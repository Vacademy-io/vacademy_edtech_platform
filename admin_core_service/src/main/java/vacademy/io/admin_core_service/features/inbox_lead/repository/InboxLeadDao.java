package vacademy.io.admin_core_service.features.inbox_lead.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** The lead rows behind WhatsApp numbers. Deleted leads and repeat entries are left out. */
@Repository
@RequiredArgsConstructor
public class InboxLeadDao {

    /** Same join as the leads list: the enquiry's linked counsellor, else the profile's. */
    private static final String FROM_LEAD = """
              FROM audience_response ar
              JOIN audience a ON a.id = ar.audience_id AND a.institute_id = :instituteId
              LEFT JOIN LATERAL (
                   SELECT lu.user_id FROM linked_users lu
                    WHERE lu.source = 'ENQUIRY' AND lu.source_id = ar.enquiry_id
                    ORDER BY lu.created_at DESC LIMIT 1) lu ON true
              LEFT JOIN user_lead_profile ulp
                     ON ulp.user_id = ar.user_id AND ulp.institute_id = a.institute_id
            """;

    private static final String LIVE = """
               AND (ar.is_duplicate IS NULL OR ar.is_duplicate = false)
               AND (ar.audience_status IS NULL OR ar.audience_status <> 'INACTIVE')
            """;

    /** Must stay the expression idx_audience_response_parent_mobile_last10 (V537) is built on. */
    private static final String LAST10 = "RIGHT(regexp_replace(ar.parent_mobile, '[^0-9]', '', 'g'), 10)";

    private final NamedParameterJdbcTemplate jdbc;

    /** {@code direct}: the number is on the enquiry itself, not only on the person's account. */
    public record LeadRow(String last10, boolean direct, String responseId, String userId, String audienceId,
                          String listName, String parentName, String leadTier, Integer bestScore,
                          String statusKey, String statusLabel, String statusColor,
                          String linkedCounsellorId, String profileCounsellorId, String profileCounsellorName,
                          boolean optedOut, Timestamp submittedAt) {
    }

    public record AccountNumber(String last10, String userId) {
    }

    public record NoteRow(String text, String by, Timestamp at) {
    }

    /** @param parentLast10 null when the enquiry itself carries no number */
    public record PhoneRow(String parentLast10, String userId) {
    }

    public List<LeadRow> findByNumbers(String instituteId, Collection<String> last10s, List<AccountNumber> accounts) {
        MapSqlParameterSource p = new MapSqlParameterSource("instituteId", instituteId)
                .addValue("last10s", String.join(",", last10s))
                .addValue("accountNumbers", String.join(",", accounts.stream().map(AccountNumber::last10).toList()))
                .addValue("accountUsers", String.join(",", accounts.stream().map(AccountNumber::userId).toList()));
        String sql = """
                WITH hits AS (
                    SELECT w.last10, ar.id, TRUE AS direct
                      FROM UNNEST(STRING_TO_ARRAY(:last10s, ',')) AS w(last10)
                      JOIN audience_response ar ON ar.parent_mobile IS NOT NULL AND %s = w.last10
                    UNION ALL
                    SELECT n.last10, ar.id, FALSE
                      FROM UNNEST(STRING_TO_ARRAY(:accountNumbers, ','), STRING_TO_ARRAY(:accountUsers, ','))
                           AS n(last10, user_id)
                      JOIN audience_response ar ON ar.user_id = n.user_id
                ), wanted AS (
                    SELECT last10, id, BOOL_OR(direct) AS direct FROM hits GROUP BY last10, id
                )
                SELECT w.last10, w.direct, ar.id, ar.user_id, ar.audience_id, a.campaign_name, ar.parent_name,
                       NULLIF(ulp.lead_tier, '') AS lead_tier, ulp.best_score,
                       COALESCE(ls.status_key, ulp.conversion_status) AS status_key, ls.label, ls.color,
                       lu.user_id AS linked_counsellor, NULLIF(ulp.assigned_counselor_id, '') AS counsellor,
                       ulp.assigned_counselor_name,
                       COALESCE(ar.overall_status, '') = 'OPTED_OUT' AS opted_out,
                       COALESCE(ar.submitted_at, ar.created_at) AS submitted
                """.formatted(LAST10) + FROM_LEAD + """
                  JOIN wanted w ON w.id = ar.id
                  LEFT JOIN lead_status ls ON ls.id = ar.lead_status_id
                 WHERE TRUE
                """ + LIVE + """
                 ORDER BY w.direct DESC, submitted DESC NULLS LAST, ar.id
                """;
        return jdbc.query(sql, p, (rs, i) -> new LeadRow(
                rs.getString("last10"), rs.getBoolean("direct"), rs.getString("id"), rs.getString("user_id"),
                rs.getString("audience_id"), rs.getString("campaign_name"), rs.getString("parent_name"),
                rs.getString("lead_tier"), (Integer) rs.getObject("best_score"),
                rs.getString("status_key"), rs.getString("label"), rs.getString("color"),
                rs.getString("linked_counsellor"), rs.getString("counsellor"),
                rs.getString("assigned_counselor_name"), rs.getBoolean("opted_out"), rs.getTimestamp("submitted")));
    }

    /** The earliest open follow-up of each of these leads. */
    public Map<String, Timestamp> nextFollowUps(Collection<String> responseIds) {
        if (responseIds.isEmpty()) return Map.of();
        Map<String, Timestamp> next = new java.util.HashMap<>();
        jdbc.query("""
                SELECT audience_response_id, MIN(schedule_time) AS at FROM lead_followup
                 WHERE audience_response_id IN (:ids) AND is_closed = FALSE AND schedule_time IS NOT NULL
                 GROUP BY audience_response_id
                """, Map.of("ids", responseIds), rs -> {
            next.put(rs.getString("audience_response_id"), rs.getTimestamp("at"));
        });
        return next;
    }

    /**
     * The newest note about each of these people, written in this institute. A person can be a lead
     * of several, so a note that carries no institute (older rows) is left to the full profile.
     */
    public Map<String, NoteRow> lastNotes(String instituteId, Collection<String> userIds) {
        if (userIds.isEmpty()) return Map.of();
        Map<String, NoteRow> notes = new java.util.HashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (te.student_user_id) te.student_user_id, te.description, te.actor_name, te.created_at
                  FROM timeline_event te
                 WHERE te.student_user_id IN (:ids) AND te.action_type = 'NOTE' AND te.institute_id = :instituteId
                   AND COALESCE(te.description, '') <> ''
                 ORDER BY te.student_user_id, te.created_at DESC
                """, new MapSqlParameterSource("ids", userIds).addValue("instituteId", instituteId), rs -> {
            notes.put(rs.getString("student_user_id"), new NoteRow(rs.getString("description"),
                    rs.getString("actor_name"), rs.getTimestamp("created_at")));
        });
        return notes;
    }

    /**
     * Conditions of a chat filter; a null list means "do not narrow by this". {@code anyMark}: every
     * lead a person has marked, whatever the mark.
     */
    public record PhoneQuery(String instituteId, List<String> tiers, boolean notMarked, boolean anyMark, List<String> audienceIds,
                             List<String> statusKeys, List<String> counsellorIds, boolean unassigned,
                             String name, List<String> nameUserIds,
                             List<String> visibleOwnerIds, boolean visibleUnassigned, List<String> visibleAudienceIds,
                             int limit) {
    }

    /** Newest leads first. */
    public List<PhoneRow> findPhones(PhoneQuery q) {
        MapSqlParameterSource p = new MapSqlParameterSource("instituteId", q.instituteId()).addValue("limit", q.limit());
        StringBuilder where = new StringBuilder(" WHERE TRUE ").append(LIVE);

        List<String> tier = new ArrayList<>();
        if (has(q.tiers())) {
            tier.add("ulp.lead_tier IN (:tiers)");
            p.addValue("tiers", q.tiers());
        }
        if (q.notMarked()) tier.add("COALESCE(ulp.lead_tier, '') = ''");
        if (q.anyMark()) tier.add("COALESCE(ulp.lead_tier, '') <> ''");
        anyOf(where, tier);

        if (has(q.audienceIds())) {
            where.append(" AND ar.audience_id IN (:audienceIds)");
            p.addValue("audienceIds", q.audienceIds());
        }
        if (has(q.statusKeys())) {
            // A stage stands for the statuses under it as well.
            where.append(" AND (COALESCE((SELECT s.status_key FROM lead_status s WHERE s.id = ar.lead_status_id),"
                    + " ulp.conversion_status) IN (:statusKeys)"
                    + " OR EXISTS (SELECT 1 FROM lead_status s JOIN lead_status stage ON stage.id = s.parent_id"
                    + " WHERE s.id = ar.lead_status_id AND stage.status_key IN (:statusKeys)))");
            p.addValue("statusKeys", q.statusKeys());
        }

        String nobody = "(lu.user_id IS NULL AND COALESCE(ulp.assigned_counselor_id, '') = '')";
        List<String> owner = new ArrayList<>();
        if (has(q.counsellorIds())) {
            owner.add("lu.user_id IN (:counsellorIds)");
            owner.add("ulp.assigned_counselor_id IN (:counsellorIds)");
            p.addValue("counsellorIds", q.counsellorIds());
        }
        if (q.unassigned()) owner.add(nobody);
        anyOf(where, owner);

        if (q.name() != null) {
            List<String> name = new ArrayList<>(List.of("ar.parent_name ILIKE :name"));
            p.addValue("name", "%" + q.name().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
            if (has(q.nameUserIds())) {
                name.add("ar.user_id = ANY(STRING_TO_ARRAY(:nameUserIds, ','))");
                p.addValue("nameUserIds", String.join(",", q.nameUserIds()));
            }
            anyOf(where, name);
        }

        // What this caller may see at all (LeadVisibility).
        if (q.visibleAudienceIds() != null) {
            if (q.visibleAudienceIds().isEmpty()) return List.of();
            where.append(" AND ar.audience_id IN (:visibleAudienceIds)");
            p.addValue("visibleAudienceIds", q.visibleAudienceIds());
        }
        if (q.visibleOwnerIds() != null) {
            List<String> visible = new ArrayList<>();
            if (!q.visibleOwnerIds().isEmpty()) {
                visible.add("lu.user_id IN (:visibleOwnerIds)");
                visible.add("ulp.assigned_counselor_id IN (:visibleOwnerIds)");
                p.addValue("visibleOwnerIds", q.visibleOwnerIds());
            }
            if (q.visibleUnassigned()) visible.add(nobody);
            if (visible.isEmpty()) return List.of();
            anyOf(where, visible);
        }

        String sql = "SELECT NULLIF(" + LAST10 + ", '') AS last10, ar.user_id\n" + FROM_LEAD + where
                + " ORDER BY COALESCE(ar.submitted_at, ar.created_at) DESC NULLS LAST, ar.id LIMIT :limit";
        return jdbc.query(sql, p, (rs, i) -> new PhoneRow(rs.getString("last10"), rs.getString("user_id")));
    }

    private static boolean has(Collection<?> values) {
        return values != null && !values.isEmpty();
    }

    private static void anyOf(StringBuilder where, List<String> conditions) {
        if (!conditions.isEmpty()) where.append(" AND (").append(String.join(" OR ", conditions)).append(")");
    }
}
