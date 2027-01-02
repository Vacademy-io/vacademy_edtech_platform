package vacademy.io.admin_core_service.features.course_pricing;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vacademy.io.admin_core_service.features.content_scope.service.BranchScope;
import vacademy.io.admin_core_service.features.course_pricing.CoursePricingRow.PriceRange;
import vacademy.io.admin_core_service.features.enroll_invite.util.EnrollInviteAvailabilityUtil;
import vacademy.io.admin_core_service.features.faculty.repository.FacultySubjectPackageSessionMappingRepository;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Every course of an institute with its price, for the admin Pricing page. Three queries whatever
 * the number of courses: the courses with their batches, the invite links on those batches, and the
 * learners in them. The caller sees no more than the batch list and the invite list show them.
 */
@Service
@RequiredArgsConstructor
public class CoursePricingService {

    static final String DEFAULT_IS_FREE = "DEFAULT_IS_FREE";
    static final String NOBODY_CAN_JOIN = "NOBODY_CAN_JOIN";

    /** Same courses as the course list: no store products and no delivery or deposit charges. */
    static final String BATCHES_SQL = """
            SELECT DISTINCT p.id AS course_id, p.package_name AS course_name, ps.id AS batch_id
            FROM package_institute pi
            JOIN package p ON p.id = pi.package_id
            LEFT JOIN package_session ps ON ps.package_id = p.id AND ps.status IN ('ACTIVE', 'HIDDEN')
            WHERE pi.institute_id = :instituteId
              AND p.status = 'ACTIVE'
              AND (p.package_type IS NULL OR p.package_type NOT IN ('DELIVERY_CHARGE', 'SECURITY_DEPOSIT'))
              AND NOT EXISTS (SELECT 1 FROM commerce_product cp WHERE cp.package_id = p.id)
            """;

    /**
     * One row per link and batch. A batch can carry stale ACTIVE mappings of the same link; the
     * newest is the one the learner sees, as in EnrollInviteService.attachPaymentSummaries.
     */
    static final String LINKS_SQL = """
            WITH m AS MATERIALIZED (
                SELECT DISTINCT ON (ei.id, psl.package_session_id)
                       psl.package_session_id AS batch_id, ei.id AS invite_id, ei.tag,
                       ei.start_date, ei.end_date, po.id AS option_id, po.type
                FROM enroll_invite ei
                JOIN package_session_learner_invitation_to_payment_option psl
                  ON psl.enroll_invite_id = ei.id AND psl.status = 'ACTIVE'
                JOIN payment_option po ON po.id = psl.payment_option_id
                WHERE ei.institute_id = :instituteId
                  AND ei.status = 'ACTIVE'
                  AND (ei.tag IS NULL OR ei.tag NOT IN ('SUB_ORG_REGISTRATION', 'ACCESS_PASS', 'COMMERCE'))
                ORDER BY ei.id, psl.package_session_id, psl.created_at DESC NULLS LAST
            ), pr AS MATERIALIZED (
                SELECT pp.payment_option_id, MIN(pp.actual_price) AS min_price, MAX(pp.actual_price) AS max_price,
                       MIN(NULLIF(pp.currency, '')) AS currency
                FROM payment_plan pp
                WHERE pp.status = 'ACTIVE' AND pp.payment_option_id IN (SELECT option_id FROM m)
                GROUP BY pp.payment_option_id
            )
            SELECT m.batch_id, m.invite_id, m.tag, m.start_date, m.end_date, m.type,
                   pr.min_price, pr.max_price, pr.currency
            FROM m LEFT JOIN pr ON pr.payment_option_id = m.option_id
            """;

    static final String LEARNERS_SQL = """
            SELECT ps.package_id AS course_id, COUNT(DISTINCT m.user_id) AS learners
            FROM student_session_institute_group_mapping m
            JOIN package_session ps ON ps.id = m.package_session_id
            WHERE m.institute_id = :instituteId AND m.status = 'ACTIVE'
              AND (:allBatches OR ps.id IN (:batchIds))
            GROUP BY ps.package_id
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final BranchScope branchScope;
    private final FacultySubjectPackageSessionMappingRepository facultyMappingRepository;

    record Batch(String courseId, String courseName, String batchId) {}

    record Link(String batchId, String inviteId, String tag, Date startDate, Date endDate, String type,
                Double minPrice, Double maxPrice, String currency) {
        boolean isOpen() {
            return EnrollInviteAvailabilityUtil.AVAILABLE
                    .equals(EnrollInviteAvailabilityUtil.compute("ACTIVE", startDate, endDate));
        }

        boolean isDefault() {
            return "DEFAULT".equals(tag);
        }

        boolean isFree() {
            return "FREE".equals(type);
        }
    }

    @Transactional(readOnly = true)
    public List<CoursePricingRow> list(CustomUserDetails user, String instituteId) {
        // Null: not narrowed.
        Set<String> onlyBatches = null;
        Set<String> onlyInvites = null;
        if (!branchScope.isAdminIn(user, instituteId)) {
            if (branchScope.isBranchScopedIn(user, instituteId)) {
                List<String> granted = branchScope.grantedBatchIds(user, instituteId);
                if (!granted.isEmpty()) onlyBatches = new HashSet<>(granted);
            }
            List<String> invites = facultyMappingRepository.findEnrollInviteAccessIdsByUserIdAndInstituteId(
                    user.getUserId(), instituteId, List.of("ACTIVE"));
            if (!invites.isEmpty()) onlyInvites = new HashSet<>(invites);
        }

        MapSqlParameterSource params = new MapSqlParameterSource("instituteId", instituteId)
                .addValue("allBatches", onlyBatches == null)
                .addValue("batchIds", onlyBatches == null ? List.of("") : onlyBatches);
        List<Batch> batches = jdbc.query(BATCHES_SQL, params, (rs, i) -> new Batch(
                rs.getString("course_id"), rs.getString("course_name"), rs.getString("batch_id")));
        List<Link> links = jdbc.query(LINKS_SQL, params, (rs, i) -> new Link(
                rs.getString("batch_id"), rs.getString("invite_id"), rs.getString("tag"),
                rs.getTimestamp("start_date"), rs.getTimestamp("end_date"), rs.getString("type"),
                (Double) rs.getObject("min_price", Double.class), (Double) rs.getObject("max_price", Double.class),
                rs.getString("currency")));
        Map<String, Long> learners = new HashMap<>();
        jdbc.query(LEARNERS_SQL, params, rs -> {
            learners.put(rs.getString("course_id"), rs.getLong("learners"));
        });
        return build(batches, links, learners, onlyBatches, onlyInvites);
    }

    static List<CoursePricingRow> build(List<Batch> batches, List<Link> links, Map<String, Long> learners,
                                        Set<String> onlyBatches, Set<String> onlyInvites) {
        Map<String, List<Link>> linksByBatch = new HashMap<>();
        for (Link link : links) {
            if (onlyInvites == null || onlyInvites.contains(link.inviteId())) {
                linksByBatch.computeIfAbsent(link.batchId(), k -> new ArrayList<>()).add(link);
            }
        }
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, List<String>> batchesByCourse = new HashMap<>();
        for (Batch batch : batches) {
            if (onlyBatches != null && !onlyBatches.contains(batch.batchId())) continue;
            names.putIfAbsent(batch.courseId(), batch.courseName());
            List<String> ids = batchesByCourse.computeIfAbsent(batch.courseId(), k -> new ArrayList<>());
            if (batch.batchId() != null) ids.add(batch.batchId());
        }

        List<CoursePricingRow> rows = new ArrayList<>();
        names.forEach((courseId, name) -> {
            List<String> batchIds = batchesByCourse.get(courseId);
            Set<String> all = new HashSet<>();
            Set<String> open = new HashSet<>();
            Set<String> types = new LinkedHashSet<>();
            Map<String, PriceRange> prices = new TreeMap<>();
            boolean defaultIsFree = false;
            for (String batchId : batchIds) {
                boolean freeDefault = false;
                boolean charges = false;
                for (Link link : linksByBatch.getOrDefault(batchId, List.of())) {
                    all.add(link.inviteId());
                    if (!link.isOpen()) continue;
                    open.add(link.inviteId());
                    if (link.type() != null) types.add(link.type());
                    if (link.isFree()) {
                        freeDefault |= link.isDefault();
                        continue;
                    }
                    charges = true;
                    if (link.minPrice() != null) {
                        String currency = link.currency() == null ? "" : link.currency();
                        prices.merge(currency, new PriceRange(currency, link.minPrice(), link.maxPrice()),
                                (a, b) -> new PriceRange(currency, Math.min(a.min(), b.min()), Math.max(a.max(), b.max())));
                    }
                }
                defaultIsFree |= freeDefault && charges;
            }
            // Someone who may see only certain links is not told about courses without one of them.
            if (onlyInvites != null && all.isEmpty()) return;

            List<String> checks = new ArrayList<>();
            if (open.isEmpty()) checks.add(NOBODY_CAN_JOIN);
            if (defaultIsFree) checks.add(DEFAULT_IS_FREE);
            rows.add(new CoursePricingRow(courseId, name, batchIds.size(), learners.getOrDefault(courseId, 0L),
                    open.size(), all.size(), types.stream().sorted().toList(), List.copyOf(prices.values()), checks));
        });
        rows.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(
                a.courseName() == null ? "" : a.courseName(), b.courseName() == null ? "" : b.courseName()));
        return rows;
    }
}
