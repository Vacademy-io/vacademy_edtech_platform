package vacademy.io.admin_core_service.features.centre.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The one definition of "the centre a learner belongs to", for every feature that stamps,
 * filters or restricts by centre (sub-organisation).
 *
 * <p>For an enrolment it is the first of: the sub-organisation on the learner's ACTIVE
 * enrolment row, the sub-organisation of the enrol invite behind that enrolment's plan, the
 * sub-organisation on the plan itself. Null means head office (no centre). This is the same
 * order the sub-organisation roster and seat counts use.
 *
 * <p>Reads only; deliberately carries no transaction of its own, so inside a write it sees the
 * rows that write has made so far, and it never moves a read to the replica by itself. Every
 * query is keyed on an indexed column (enrolment rows by user, plans by id).
 */
@Service
public class CentreResolver {

    private static final int CHUNK = 500;

    /** The batches a plan's invite sells; correlated on {@code user_plan up}. */
    private static final String PLAN_BATCHES = """
            (SELECT cp.package_session_id
                              FROM package_session_learner_invitation_to_payment_option cp
                             WHERE cp.enroll_invite_id = up.enroll_invite_id
                               AND cp.status <> 'DELETED')""";

    /**
     * A plan's centre as a SQL expression. Reads {@code user_plan up} and {@code enroll_invite
     * ei}, which the query using it must have joined under those aliases. Public so the fixed
     * reporting queries filter on the same definition instead of a copy of it. Starts with a
     * space: a text block that ends in "OR" just before it has had its own trailing space removed.
     *
     * <p>First answer wins:
     * <ol>
     *   <li>the centre stamped on the learner's ACTIVE enrolment row that carries this plan;</li>
     *   <li>the centre stamped on the learner's ACTIVE enrolment rows in the batches this plan's
     *       invite sells, when they name one centre. A learner already placed in a centre who
     *       is then put on a fee plan keeps the first enrolment row and its first plan, so the
     *       fee plan is tied to the centre only through the batch;</li>
     *   <li>the plan's invite's centre;</li>
     *   <li>the plan's own centre;</li>
     *   <li>the centre of the plan or invite behind those enrolment rows, when they name one;</li>
     *   <li>the learner's ACTIVE centre link in the plan's institute, when there is exactly one.</li>
     * </ol>
     * A stamp on the enrolment outranks an invite, as in the sub-organisation roster. Every
     * step is a probe on an indexed column (enrolment rows and centre links by user, batches
     * by invite); later steps only run when the earlier ones found nothing.
     */
    public static final String PLAN_CENTRE_EXPR = " " + """
            COALESCE(
                     (SELECT cm.sub_org_id
                        FROM student_session_institute_group_mapping cm
                       WHERE cm.user_id = up.user_id
                         AND cm.status = 'ACTIVE'
                         AND cm.user_plan_id = up.id
                         AND cm.sub_org_id IS NOT NULL
                       ORDER BY cm.created_at DESC, cm.id
                       LIMIT 1),
                     (SELECT CASE WHEN COUNT(DISTINCT cb.sub_org_id) = 1 THEN MIN(cb.sub_org_id) END
                        FROM student_session_institute_group_mapping cb
                       WHERE cb.user_id = up.user_id
                         AND cb.status = 'ACTIVE'
                         AND cb.sub_org_id IS NOT NULL
                         AND cb.package_session_id IN """ + PLAN_BATCHES + """
                     ),
                     ei.sub_org_id,
                     up.sub_org_id,
                     (SELECT CASE WHEN COUNT(DISTINCT COALESCE(oi.sub_org_id, op.sub_org_id)) = 1
                                  THEN MIN(COALESCE(oi.sub_org_id, op.sub_org_id)) END
                        FROM student_session_institute_group_mapping co
                        JOIN user_plan op ON op.id = co.user_plan_id
                        LEFT JOIN enroll_invite oi ON oi.id = op.enroll_invite_id
                       WHERE co.user_id = up.user_id
                         AND co.status = 'ACTIVE'
                         AND co.package_session_id IN """ + PLAN_BATCHES + """
                     ),
                     (SELECT CASE WHEN COUNT(DISTINCT sl.sub_org_id) = 1 THEN MIN(sl.sub_org_id) END
                        FROM student_sub_org sl
                        JOIN institute_suborg ls ON ls.suborg_id = sl.sub_org_id
                       WHERE sl.user_id = up.user_id
                         AND sl.status = 'ACTIVE'
                         AND ls.institute_id = ei.institute_id))""";

    /**
     * A payment's centre as a SQL expression: the centre stamped on it, else the centre its plan
     * resolves to now ({@link #PLAN_CENTRE_EXPR}). Reads only {@code payment_log pl}. Payments
     * recorded before centres were stamped carry none, so a filter on the stamp alone hid every
     * one of them. Used only inside a centre filter, where it is folded away when no centre is
     * asked for. Starts with a space, like the plan expression.
     */
    public static final String PAYMENT_CENTRE_EXPR = " COALESCE(pl.sub_org_id, (SELECT" + PLAN_CENTRE_EXPR + """

              FROM user_plan up
              LEFT JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
             WHERE up.id = pl.user_plan_id))""";

    static final String PLAN_CENTRE_SQL = "SELECT up.id, " + PLAN_CENTRE_EXPR + """

              FROM user_plan up
              LEFT JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
             WHERE up.id IN (:ids)
            """;

    static final String ENROLMENT_CENTRE_SQL = """
            SELECT m.user_id, COALESCE(m.sub_org_id, ei.sub_org_id, up.sub_org_id)
              FROM student_session_institute_group_mapping m
              LEFT JOIN user_plan up ON up.id = m.user_plan_id
              LEFT JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
             WHERE m.user_id IN (:userIds)
               AND m.package_session_id = :packageSessionId
               AND m.status = 'ACTIVE'
             ORDER BY m.created_at DESC, m.id
            """;

    static final String LEARNER_CENTRES_SQL = """
            SELECT DISTINCT COALESCE(m.sub_org_id, ei.sub_org_id, up.sub_org_id)
              FROM student_session_institute_group_mapping m
              LEFT JOIN user_plan up ON up.id = m.user_plan_id
              LEFT JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
             WHERE m.user_id = :userId
               AND m.institute_id = :instituteId
               AND m.status = 'ACTIVE'
            """;

    @PersistenceContext
    private EntityManager entityManager;

    /** The learner's centre for one batch; null when head office or not enrolled. */
    public String centreOf(String userId, String packageSessionId) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(packageSessionId)) {
            return null;
        }
        return centresOf(List.of(userId), packageSessionId).get(userId);
    }

    /**
     * {@link #centreOf} for many learners of one batch. Learners with no centre are absent
     * from the map.
     */
    public Map<String, String> centresOf(Collection<String> userIds, String packageSessionId) {
        Map<String, String> out = new HashMap<>();
        if (!StringUtils.hasText(packageSessionId)) {
            return out;
        }
        for (List<String> chunk : chunks(userIds)) {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager.createNativeQuery(ENROLMENT_CENTRE_SQL)
                    .setParameter("userIds", chunk)
                    .setParameter("packageSessionId", packageSessionId)
                    .getResultList();
            // Newest row first; a learner with two live rows takes the first one that names a centre.
            for (Object[] row : rows) {
                String centre = text(row[1]);
                if (centre != null) {
                    out.putIfAbsent((String) row[0], centre);
                }
            }
        }
        return out;
    }

    /** The centre of the enrolment a plan pays for; null when head office or unknown plan. */
    public String centreOfPlan(String userPlanId) {
        if (!StringUtils.hasText(userPlanId)) {
            return null;
        }
        return centresOfPlans(List.of(userPlanId)).get(userPlanId);
    }

    /** {@link #centreOfPlan} for many plans. Plans with no centre are absent from the map. */
    public Map<String, String> centresOfPlans(Collection<String> userPlanIds) {
        Map<String, String> out = new HashMap<>();
        for (List<String> chunk : chunks(userPlanIds)) {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager.createNativeQuery(PLAN_CENTRE_SQL)
                    .setParameter("ids", chunk)
                    .getResultList();
            for (Object[] row : rows) {
                String centre = text(row[1]);
                if (centre != null) {
                    out.put((String) row[0], centre);
                }
            }
        }
        return out;
    }

    /**
     * For a record tied to a learner but to no plan (an invoice raised by hand): the centre
     * when every live enrolment of the learner in the institute is in that one centre, else
     * null.
     */
    public String centreOfLearner(String userId, String instituteId) {
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(instituteId)) {
            return null;
        }
        @SuppressWarnings("unchecked")
        List<Object> rows = entityManager.createNativeQuery(LEARNER_CENTRES_SQL)
                .setParameter("userId", userId)
                .setParameter("instituteId", instituteId)
                .getResultList();
        List<String> centres = new ArrayList<>();
        for (Object row : rows) {
            centres.add(text(row));
        }
        return singleCentre(centres);
    }

    /**
     * Of these learners, the ones with a live enrolment in the institute whose centre passes
     * the filter (any batch). For lists that name learners but no batch.
     */
    public Set<String> learnersMatching(Collection<String> userIds, String instituteId, CentreFilter filter) {
        Set<String> out = new LinkedHashSet<>();
        if (filter == null || filter.isOff()) {
            if (userIds != null) {
                out.addAll(userIds);
            }
            return out;
        }
        for (List<String> chunk : chunks(userIds)) {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager.createNativeQuery("""
                            SELECT m.user_id, COALESCE(m.sub_org_id, ei.sub_org_id, up.sub_org_id)
                              FROM student_session_institute_group_mapping m
                              LEFT JOIN user_plan up ON up.id = m.user_plan_id
                              LEFT JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                             WHERE m.user_id IN (:userIds)
                               AND m.status = 'ACTIVE'
                               AND (CAST(:instituteId AS varchar) IS NULL OR m.institute_id = :instituteId)
                            """)
                    .setParameter("userIds", chunk)
                    .setParameter("instituteId", instituteId)
                    .getResultList();
            for (Object[] row : rows) {
                if (filter.matches(text(row[1]))) {
                    out.add((String) row[0]);
                }
            }
        }
        return out;
    }

    /** Display names of centres, by id. One query; none when {@code centreIds} is empty. */
    public Map<String, String> namesOf(Collection<String> centreIds) {
        Map<String, String> out = new HashMap<>();
        for (List<String> chunk : chunks(centreIds)) {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT i.id, i.name FROM institutes i WHERE i.id IN (:ids)")
                    .setParameter("ids", chunk)
                    .getResultList();
            for (Object[] row : rows) {
                out.put((String) row[0], row[1] == null ? null : row[1].toString());
            }
        }
        return out;
    }

    /** True when the learner has a live enrolment in any of these centres. */
    public boolean learnerInAnyCentre(String userId, Collection<String> centreIds) {
        if (!StringUtils.hasText(userId) || centreIds == null || centreIds.isEmpty()) {
            return false;
        }
        return !entityManager.createNativeQuery("""
                        SELECT 1
                          FROM student_session_institute_group_mapping m
                          LEFT JOIN user_plan up ON up.id = m.user_plan_id
                          LEFT JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                         WHERE m.user_id = :userId
                           AND m.status = 'ACTIVE'
                           AND COALESCE(m.sub_org_id, ei.sub_org_id, up.sub_org_id) IN (:centres)
                         LIMIT 1
                        """)
                .setParameter("userId", userId)
                .setParameter("centres", centreIds)
                .getResultList().isEmpty();
    }

    /**
     * The centre a record covering several things takes: the centre they all share. Null when
     * the collection is empty, when any member has no centre, or when they differ.
     */
    public static String singleCentre(Collection<String> centres) {
        if (centres == null || centres.isEmpty()) {
            return null;
        }
        String found = null;
        for (String centre : centres) {
            if (!StringUtils.hasText(centre)) {
                return null;
            }
            if (found == null) {
                found = centre;
            } else if (!found.equals(centre)) {
                return null;
            }
        }
        return found;
    }

    private static String text(Object value) {
        String s = value == null ? null : value.toString();
        return StringUtils.hasText(s) ? s : null;
    }

    private static List<List<String>> chunks(Collection<String> ids) {
        List<List<String>> out = new ArrayList<>();
        if (ids == null) {
            return out;
        }
        Set<String> distinct = new LinkedHashSet<>();
        for (String id : ids) {
            if (StringUtils.hasText(id)) {
                distinct.add(id);
            }
        }
        List<String> all = new ArrayList<>(distinct);
        for (int i = 0; i < all.size(); i += CHUNK) {
            out.add(all.subList(i, Math.min(all.size(), i + CHUNK)));
        }
        return out;
    }
}
