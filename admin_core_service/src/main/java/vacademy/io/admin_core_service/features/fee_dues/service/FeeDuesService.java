package vacademy.io.admin_core_service.features.fee_dues.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.commerce.common.CommercePlans;
import vacademy.io.admin_core_service.features.enrolment_break.entity.EnrolmentBreak;
import vacademy.io.admin_core_service.features.enrolment_break.service.EnrolmentBreakGuard;
import vacademy.io.admin_core_service.features.fee_dues.dto.FeeDuesDTO.LearnerDues;
import vacademy.io.admin_core_service.features.fee_dues.dto.FeeDuesDTO.LearnerItem;
import vacademy.io.admin_core_service.features.fee_dues.dto.FeeDuesDTO.Lists;
import vacademy.io.admin_core_service.features.fee_dues.dto.FeeDuesDTO.PayAll;
import vacademy.io.admin_core_service.features.fee_dues.dto.FeeDuesDTO.Row;
import vacademy.io.admin_core_service.features.fee_reminder.FeeReminderMessages;
import vacademy.io.admin_core_service.features.fee_reminder.FeeReminderSettings;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.regional_pricing.service.RegionalPriceLock;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.payment.dto.PaymentInitiationRequestDTO;
import vacademy.io.common.payment.dto.PaymentResponseDTO;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Unpaid fees, for staff (Overdue and Due today lists) and for the learner (dashboard pop-up,
 * "pay all my dues" page). Two kinds of due:
 * <ul>
 *   <li>INVOICE: an unpaid invoice with a due date (raised ahead of a due date, a one-off charge,
 *       an admin invoice);</li>
 *   <li>MEMBERSHIP: a monthly membership past its due date (its end date) with no open invoice
 *       for it, for institutes that do not raise invoices ahead.</li>
 * </ul>
 * Days are the institute's own. Paused memberships are left out (no billing while paused);
 * held students stay in, with the day their reminders start again.
 */
@Slf4j
@Service
public class FeeDuesService {

    /** Memberships lapsed longer than this are not listed as dues. */
    static final int MEMBERSHIP_LOOK_BACK_DAYS = 400;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserPlanRepository userPlanRepository;
    @Autowired private AuthService authService;
    @Autowired private InstituteTimezoneService timezoneService;
    @Autowired private InvoiceService invoiceService;
    @Autowired private FeeDuesLinks links;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private vacademy.io.admin_core_service.features.login_link.LoginLinkCodes loginLinkCodes;
    @Autowired private vacademy.io.admin_core_service.features.student_fees.repository.StudentFeesQuery studentFeesQuery;
    @Autowired(required = false) private EnrolmentBreakGuard breakGuard;
    @Autowired(required = false) private CommercePlans commercePlans;

    record Institute(FeeReminderSettings settings, String learnerPortal) {}

    Institute institute(String instituteId) {
        List<Institute> rows = jdbc.query("SELECT setting_json, learner_portal_base_url FROM institutes WHERE id = ?",
                (rs, n) -> {
                    FeeReminderSettings s = FeeReminderSettings.off();
                    try {
                        String json = rs.getString(1);
                        if (StringUtils.hasText(json)) {
                            JsonNode data = MAPPER.readTree(json).path("setting")
                                    .path(FeeReminderSettings.SETTING_KEY).path("data");
                            s = FeeReminderSettings.from(data);
                        }
                    } catch (Exception e) {
                        log.warn("[fee-dues] unreadable setting for institute {}: {}", instituteId, e.getMessage());
                    }
                    return new Institute(s, rs.getString(2));
                }, instituteId);
        if (rows.isEmpty()) throw new VacademyException("Institute not found");
        return rows.get(0);
    }

    // ── Staff ────────────────────────────────────────────────────────────────

    /** Overdue (due up to yesterday) and Due today. {@code centres} null = every centre. */
    public Lists lists(String instituteId, Collection<String> centres) {
        ZoneId zone = timezoneService.getZone(instituteId);
        LocalDate today = LocalDate.now(zone);
        List<Row> rows = new ArrayList<>(invoiceRows(instituteId, null, today, today, zone));
        rows.addAll(membershipRows(instituteId, null, today, today, zone));
        if (centres != null) {
            // Centre staff: dues of learners in their centres (the invoice's centre, else the
            // centre of the learner's memberships, as on the Student Fees page).
            Set<String> allowed = new HashSet<>(centres);
            Map<String, Set<String>> byUser = new HashMap<>();
            List<String> userIds = rows.stream().map(Row::userId).distinct().toList();
            if (!userIds.isEmpty()) {
                for (Object[] r : studentFeesQuery.planCentres(userIds, instituteId)) {
                    if (r[0] != null && r[1] != null) byUser.computeIfAbsent(r[0].toString(), k -> new HashSet<>()).add(r[1].toString());
                }
            }
            rows.removeIf(r -> r.centreId() != null ? !allowed.contains(r.centreId())
                    : byUser.getOrDefault(r.userId(), Set.of()).stream().noneMatch(allowed::contains));
        }
        rows = new ArrayList<>(withNames(instituteId, rows));
        rows.sort(Comparator.comparing(Row::dueDate).thenComparing(r -> r.learnerName() == null ? "" : r.learnerName()));
        return new Lists(today, rows.stream().filter(r -> r.dueDate().isBefore(today)).toList(),
                rows.stream().filter(r -> r.dueDate().isEqual(today)).toList());
    }

    /** Unpaid invoices with a due date up to {@code until}; one learner or all. */
    List<Row> invoiceRows(String instituteId, String userId, LocalDate today, LocalDate until, ZoneId zone) {
        StringBuilder sql = new StringBuilder("""
                SELECT i.id, i.invoice_number, i.user_id, i.total_amount, i.currency, CAST(i.due_date AS DATE),
                       fip.user_plan_id, i.sub_org_id,
                       (SELECT li.description FROM invoice_line_item li WHERE li.invoice_id = i.id
                         ORDER BY li.amount DESC NULLS LAST LIMIT 1)
                  FROM invoice i
                  LEFT JOIN fee_invoice_period fip ON fip.invoice_id = i.id
                 WHERE i.institute_id = ? AND i.status = 'PENDING_PAYMENT' AND i.due_date IS NOT NULL
                   AND i.user_id IS NOT NULL AND CAST(i.due_date AS DATE) <= ?
                """);
        List<Object> args = new ArrayList<>(List.of(instituteId, java.sql.Date.valueOf(until)));
        if (userId != null) {
            sql.append(" AND i.user_id = ?");
            args.add(userId);
        }
        return jdbc.query(sql.toString(), (rs, n) -> {
            LocalDate due = rs.getDate(6).toLocalDate();
            String planId = rs.getString(7);
            String uid = rs.getString(3);
            EnrolmentBreak hold = breakGuard != null ? breakGuard.feeHold(instituteId, uid, planId) : null;
            return new Row("INVOICE", rs.getString(1), rs.getString(2), planId, uid, null, null, null,
                    rs.getString(9), rs.getBigDecimal(4), rs.getString(5), due,
                    Math.max(0, ChronoUnit.DAYS.between(due, today)), hold != null,
                    hold != null ? hold.getEndsOn() : null, rs.getString(8));
        }, args.toArray());
    }

    /** Monthly memberships past their due date with no open invoice for them. */
    List<Row> membershipRows(String instituteId, String userId, LocalDate today, LocalDate until, ZoneId zone) {
        Timestamp from = Timestamp.from(today.minusDays(MEMBERSHIP_LOOK_BACK_DAYS).atStartOfDay(zone).toInstant());
        Timestamp to = Timestamp.from(until.plusDays(1).atStartOfDay(zone).toInstant());
        StringBuilder sql = new StringBuilder("""
                SELECT up.id FROM user_plan up
                  JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                  JOIN payment_option po ON po.id = up.payment_option_id
                 WHERE ei.institute_id = ? AND up.status = 'ACTIVE' AND po.type = 'SUBSCRIPTION'
                   AND up.end_date >= ? AND up.end_date < ?
                   AND NOT EXISTS (SELECT 1 FROM fee_invoice_period fip JOIN invoice i ON i.id = fip.invoice_id
                                    WHERE fip.user_plan_id = up.id AND i.status = 'PENDING_PAYMENT')
                """);
        List<Object> args = new ArrayList<>(List.of(instituteId, from, to));
        if (userId != null) {
            sql.append(" AND up.user_id = ?");
            args.add(userId);
        }
        List<String> ids = jdbc.queryForList(sql.toString(), String.class, args.toArray());
        List<Row> out = new ArrayList<>();
        if (ids.isEmpty()) return out;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        tx.executeWithoutResult(t -> {
            for (UserPlan plan : userPlanRepository.findAllById(ids)) {
                if (plan.getEndDate() == null) continue;
                if (commercePlans != null && commercePlans.isCommercePlan(plan)) continue;
                if (breakGuard != null && breakGuard.isPlanPaused(plan.getId())) continue;
                double price = RegionalPriceLock.linePrice(plan);
                if (price <= 0) continue;
                LocalDate due = plan.getEndDate().toInstant().atZone(zone).toLocalDate();
                EnrolmentBreak hold = breakGuard != null ? breakGuard.feeHold(instituteId, plan.getUserId(), plan.getId()) : null;
                String currency = RegionalPriceLock.currency(plan,
                        plan.getPaymentPlan() != null ? plan.getPaymentPlan().getCurrency() : null);
                out.add(new Row("MEMBERSHIP", null, null, plan.getId(), plan.getUserId(), null, null, null,
                        plan.getPaymentPlan() != null ? plan.getPaymentPlan().getName() : "Membership",
                        BigDecimal.valueOf(price).setScale(2, RoundingMode.HALF_UP), currency, due,
                        Math.max(0, ChronoUnit.DAYS.between(due, today)), hold != null,
                        hold != null ? hold.getEndsOn() : null, null));
            }
        });
        return out;
    }

    private List<Row> withNames(String instituteId, List<Row> rows) {
        if (rows.isEmpty()) return rows;
        Map<String, UserDTO> users = new HashMap<>();
        List<String> ids = rows.stream().map(Row::userId).distinct().toList();
        for (int i = 0; i < ids.size(); i += 200) {
            try {
                authService.getUsersFromAuthServiceByUserIds(ids.subList(i, Math.min(i + 200, ids.size())))
                        .forEach(u -> users.put(u.getId(), u));
            } catch (Exception e) {
                log.warn("[fee-dues] user lookup failed for institute {}: {}", instituteId, e.getMessage());
            }
        }
        return rows.stream().map(r -> {
            UserDTO u = users.get(r.userId());
            return u == null ? r : new Row(r.kind(), r.invoiceId(), r.invoiceNumber(), r.userPlanId(), r.userId(),
                    u.getFullName(), u.getEmail(), u.getMobileNumber(), r.description(), r.amount(), r.currency(),
                    r.dueDate(), r.daysOverdue(), r.held(), r.holdUntil(), r.centreId());
        }).toList();
    }

    // ── Learner ──────────────────────────────────────────────────────────────

    /** What this learner owes now, and whether the dashboard should pop it up. */
    public LearnerDues forLearner(String instituteId, UserDTO learner) {
        Institute inst = institute(instituteId);
        ZoneId zone = timezoneService.getZone(instituteId);
        LocalDate today = LocalDate.now(zone);
        String userId = learner.getId();
        // Open invoices whatever their due date; memberships once their due date has come.
        List<Row> rows = new ArrayList<>(invoiceRows(instituteId, userId, today, today.plusYears(5), zone));
        rows.addAll(membershipRows(instituteId, userId, today, today, zone));
        rows.sort(Comparator.comparing(Row::dueDate));
        String membershipLink = membershipLink(inst.learnerPortal(), learner, instituteId);
        List<LearnerItem> items = rows.stream().map(r -> new LearnerItem(r.kind(), r.invoiceId(), r.invoiceNumber(),
                r.description(), r.amount(), r.currency(), r.dueDate(), r.daysOverdue(),
                "MEMBERSHIP".equals(r.kind()) ? membershipLink : null)).toList();
        boolean anyInvoice = rows.stream().anyMatch(r -> "INVOICE".equals(r.kind()));
        String payAll = anyInvoice ? links.payAllLink(inst.learnerPortal(), userId, instituteId) : null;

        // The pop-up: fees due today or overdue, not while the student's reminders are held.
        List<Row> due = rows.stream().filter(r -> !r.dueDate().isAfter(today) && !r.held()).toList();
        boolean dueToday = due.stream().anyMatch(r -> r.dueDate().isEqual(today));
        boolean overdue = due.stream().anyMatch(r -> r.dueDate().isBefore(today));
        long maxOverdue = due.stream().mapToLong(Row::daysOverdue).max().orElse(0);
        String currency = rows.isEmpty() ? null : rows.get(0).currency();
        BigDecimal total = sum(rows);
        String popupText = null;
        String popupTitle = null;
        boolean showPopup = inst.settings().studentPopup() && !due.isEmpty();
        if (showPopup) {
            String key = overdue ? "POPUP_OVERDUE" : "POPUP_DUE";
            List<FeeReminderMessages.Due> list = due.stream().map(r -> new FeeReminderMessages.Due(r.invoiceNumber(),
                    r.amount(), r.currency(), r.dueDate(), r.daysOverdue())).toList();
            String link = payAll != null ? payAll : membershipLink;
            popupText = FeeReminderMessages.render(FeeReminderMessages.template(inst.settings().messages(), key),
                    FeeReminderMessages.values(list, learner.getFullName(), link, false));
            popupTitle = overdue ? "Fee payment overdue" : "Fee due today";
        }
        return new LearnerDues(items, total, currency, FeeReminderMessages.money(total, currency), dueToday, overdue,
                maxOverdue, payAll, showPopup, popupTitle, popupText);
    }

    private String membershipLink(String portal, UserDTO learner, String instituteId) {
        if (learner == null || !StringUtils.hasText(learner.getUsername())) return null;
        String base = StringUtils.hasText(portal) ? portal.trim() : "https://learner.vacademy.io";
        if (!base.startsWith("http")) base = "https://" + base;
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + "/subscriptions/" + java.net.URLEncoder.encode(learner.getUsername(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static BigDecimal sum(List<Row> rows) {
        return rows.stream().map(Row::amount).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ── Pay all (public, signed link) ────────────────────────────────────────

    /** The learner's open invoices for the "pay all" page. */
    public PayAll payAll(String reference, String instituteId) {
        String userId = links.open(reference);
        ZoneId zone = timezoneService.getZone(instituteId);
        LocalDate today = LocalDate.now(zone);
        List<Row> rows = new ArrayList<>(invoiceRows(instituteId, userId, today, today.plusYears(5), zone));
        rows.sort(Comparator.comparing(Row::dueDate));
        String currency = rows.isEmpty() ? null : rows.get(0).currency();
        List<Row> payable = rows.stream().filter(r -> currency == null || currency.equalsIgnoreCase(r.currency())).toList();
        String name = null;
        try {
            List<UserDTO> u = authService.getUsersFromAuthServiceByUserIds(List.of(userId));
            if (!u.isEmpty()) name = u.get(0).getFullName();
        } catch (Exception e) {
            log.debug("[fee-dues] name lookup failed: {}", e.getMessage());
        }
        return new PayAll(instituteId, name, payable.stream().map(r -> new LearnerItem(r.kind(), r.invoiceId(),
                r.invoiceNumber(), r.description(), r.amount(), r.currency(), r.dueDate(), r.daysOverdue(), null)).toList(),
                sum(payable), currency);
    }

    /** One payment for every open invoice on the page (same currency as the oldest). */
    public PaymentResponseDTO initiatePayAll(String reference, String instituteId, List<String> invoiceIds,
                                             PaymentInitiationRequestDTO clientData) {
        String userId = links.open(reference);
        PayAll page = payAll(reference, instituteId);
        List<String> open = page.items().stream().map(LearnerItem::invoiceId).toList();
        List<String> chosen = invoiceIds == null || invoiceIds.isEmpty() ? open
                : invoiceIds.stream().filter(open::contains).distinct().toList();
        if (chosen.isEmpty()) throw new VacademyException("Nothing is due on this link any more");
        return invoiceService.initiatePaymentForInvoices(chosen, instituteId, userId, clientData);
    }
}
