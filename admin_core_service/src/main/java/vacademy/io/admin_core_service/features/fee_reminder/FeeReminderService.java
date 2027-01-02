package vacademy.io.admin_core_service.features.fee_reminder;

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
import vacademy.io.admin_core_service.features.enrolment_break.service.EnrolmentBreakGuard;
import vacademy.io.admin_core_service.features.institute.service.InstituteTimezoneService;
import vacademy.io.admin_core_service.features.regional_pricing.service.RegionalPriceLock;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.admin_core_service.features.workflow.enums.WorkflowTriggerEvent;
import vacademy.io.admin_core_service.features.workflow.service.WorkflowTriggerService;
import vacademy.io.common.auth.dto.UserDTO;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Sends each membership's payment reminders on the institute's own schedule
 * (FEE_REMINDER_SETTING, see {@link FeeReminderSettings}): days before the due date, on it, and
 * every N days after, plus a one-off red-list alert. The due date is the membership's end date,
 * which for a monthly member is the next payment day.
 *
 * <p>Nothing is sent directly: each step fires the workflow event MEMBERSHIP_PAYMENT_DUE (or
 * MEMBERSHIP_PAYMENT_RED_LIST), and the institute's workflow picks the channel and template.
 * The context carries the amount, currency, due date, days overdue and a pay link to the
 * learner's own subscriptions page. Each step goes out once (fee_reminder_log). Learners on a
 * break with fee reminders stopped, paused memberships, shop orders and (unless the institute
 * asks) autopay members are skipped. Institutes without the setting are never queried.
 */
@Slf4j
@Service
public class FeeReminderService {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserPlanRepository userPlanRepository;
    @Autowired private WorkflowTriggerService workflowTriggerService;
    @Autowired private InstituteTimezoneService timezoneService;
    @Autowired private AuthService authService;
    @Autowired private vacademy.io.admin_core_service.features.login_link.LoginLinkCodes loginLinkCodes;
    @Autowired(required = false) private EnrolmentBreakGuard breakGuard;
    @Autowired(required = false) private CommercePlans commercePlans;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private FeeInvoiceService feeInvoiceService;
    @Autowired private vacademy.io.admin_core_service.features.fee_dues.service.FeeDuesLinks feeDuesLinks;

    record InstituteRow(String id, FeeReminderSettings settings, String learnerPortal) {}

    /** Institutes that switched the schedule on. One query; others are never touched. */
    List<InstituteRow> institutesWithSchedule() {
        List<InstituteRow> out = new ArrayList<>();
        jdbc.query("SELECT id, setting_json, learner_portal_base_url FROM institutes "
                        + "WHERE setting_json LIKE '%" + FeeReminderSettings.SETTING_KEY + "%'",
                rs -> {
                    try {
                        JsonNode data = MAPPER.readTree(rs.getString("setting_json"))
                                .path("setting").path(FeeReminderSettings.SETTING_KEY).path("data");
                        FeeReminderSettings s = FeeReminderSettings.from(data);
                        if (s.enabled()) out.add(new InstituteRow(rs.getString("id"), s, rs.getString("learner_portal_base_url")));
                    } catch (Exception e) {
                        log.warn("[fee-reminder] unreadable setting for institute {}: {}", rs.getString("id"), e.getMessage());
                    }
                });
        return out;
    }

    /** One pass over every opted-in institute whose local send hour has come. Returns events fired. */
    public int run() {
        int fired = 0;
        for (InstituteRow inst : institutesWithSchedule()) {
            try {
                ZoneId zone = timezoneService.getZone(inst.id());
                ZonedDateTime now = ZonedDateTime.now(zone);
                if (now.getHour() < inst.settings().sendHour()) continue;
                fired += runInstitute(inst, now.toLocalDate(), zone);
            } catch (Exception e) {
                log.error("[fee-reminder] institute {} failed: {}", inst.id(), e.getMessage(), e);
            }
        }
        return fired;
    }

    int runInstitute(InstituteRow inst, LocalDate today, ZoneId zone) {
        FeeReminderSettings s = inst.settings();
        if (s.invoicesAhead()) {
            try {
                feeInvoiceService.run(inst.id(), s, today, zone);
            } catch (Exception e) {
                log.error("[fee-reminder] invoices for institute {} failed: {}", inst.id(), e.getMessage(), e);
            }
        }
        if (s.pausedOn(today)) return 0;
        boolean dueBound = workflowBound(inst.id(), WorkflowTriggerEvent.MEMBERSHIP_PAYMENT_DUE.name());
        boolean redBound = workflowBound(inst.id(), WorkflowTriggerEvent.MEMBERSHIP_PAYMENT_RED_LIST.name());
        // Nothing would reach anyone: leave the steps unused rather than mark them sent.
        if (!dueBound && !redBound) return 0;
        if (s.invoicesAhead()) return runInvoices(inst, today, zone, dueBound, redBound);
        int lookBack = s.stopAfterDays() != null ? s.stopAfterDays()
                : Math.max(400, s.redListAfterDays() == null ? 0 : s.redListAfterDays());
        Timestamp from = Timestamp.from(today.minusDays(lookBack).atStartOfDay(zone).toInstant());
        Timestamp to = Timestamp.from(today.plusDays(s.maxDaysBefore() + 1L).atStartOfDay(zone).toInstant());
        List<String> planIds = jdbc.queryForList("""
                SELECT up.id FROM user_plan up
                  JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                  LEFT JOIN payment_option po ON po.id = up.payment_option_id
                 WHERE ei.institute_id = ? AND up.status = 'ACTIVE'
                   AND up.end_date >= ? AND up.end_date < ?
                   AND (po.type IS NULL OR po.type IN ('SUBSCRIPTION', 'ONE_TIME'))
                """, String.class, inst.id(), from, to);
        if (planIds.isEmpty()) return 0;

        // Plans and their lazy price plan are read inside one short read-only transaction (the job
        // runs outside any session); everything later steps need is copied into Pending.
        List<Pending> pending = new ArrayList<>();
        readOnly().executeWithoutResult(tx -> {
            for (UserPlan plan : userPlanRepository.findAllById(planIds)) {
                if (plan.getEndDate() == null || !s.includes(plan.getUserId())) continue;
                if (commercePlans != null && commercePlans.isCommercePlan(plan)) continue;
                boolean autopay = Boolean.TRUE.equals(plan.getAutoRenewalEnabled());
                if (autopay && !s.includeAutopay()) continue;
                if (breakGuard != null && breakGuard.isFeeReminderHeld(inst.id(), plan.getUserId(), plan.getId())) continue;
                double amount = RegionalPriceLock.linePrice(plan);
                if (amount <= 0) continue;
                LocalDate due = plan.getEndDate().toInstant().atZone(zone).toLocalDate();
                long daysToDue = ChronoUnit.DAYS.between(today, due);
                PlanInfo info = new PlanInfo(plan.getId(), plan.getUserId(), plan.getEnrollInviteId(),
                        RegionalPriceLock.currency(plan, plan.getPaymentPlan() != null ? plan.getPaymentPlan().getCurrency() : null),
                        plan.getPaymentPlan() != null ? plan.getPaymentPlan().getName() : null);
                String step = s.stepFor(daysToDue);
                if (step != null) pending.add(new Pending(info, due, daysToDue, step, false, amount, autopay));
                if (s.redListAfterDays() != null && -daysToDue == s.redListAfterDays()) {
                    pending.add(new Pending(info, due, daysToDue, "RED_LIST", true, amount, autopay));
                }
            }
        });
        if (pending.isEmpty()) return 0;

        Map<String, UserDTO> users = new HashMap<>();
        try {
            authService.getUsersFromAuthServiceByUserIds(
                            pending.stream().map(p -> p.plan().userId()).distinct().toList())
                    .forEach(u -> users.put(u.getId(), u));
        } catch (Exception e) {
            log.warn("[fee-reminder] user lookup failed for institute {}: {}", inst.id(), e.getMessage());
        }

        int fired = 0;
        for (Pending p : pending) {
            if (p.redList() ? !redBound : !dueBound) continue;
            if (!claim(inst.id(), p)) continue; // already sent
            PlanInfo plan = p.plan();
            UserDTO user = users.get(plan.userId());
            Map<String, Object> ctx = new HashMap<>();
            ctx.put("userPlanId", plan.id());
            ctx.put("userId", plan.userId());
            ctx.put("enrollInviteId", plan.enrollInviteId());
            ctx.put("dueDate", p.due().toString());
            ctx.put("daysToDue", p.daysToDue());
            ctx.put("daysOverdue", Math.max(0, -p.daysToDue()));
            ctx.put("stage", p.daysToDue() > 0 ? "BEFORE" : p.daysToDue() == 0 ? "DUE" : "OVERDUE");
            ctx.put("step", p.step());
            ctx.put("amount", formatAmount(p.amount()));
            ctx.put("currency", plan.currency());
            ctx.put("planName", plan.planName());
            ctx.put("autopay", p.autopay());
            if (user != null) {
                ctx.put("learnerName", user.getFullName());
                ctx.put("learnerEmail", user.getEmail());
                ctx.put("learnerMobile", user.getMobileNumber());
            }
            String payLink = payLink(inst.learnerPortal(), user);
            if (payLink != null) ctx.put("payLink", loginLinkCodes.onLink(payLink, inst.id(), user.getId()));
            String stage = p.daysToDue() > 0 ? "BEFORE" : p.daysToDue() == 0 ? "DUE" : "OVERDUE";
            putMessage(ctx, s, stage, List.of(new FeeReminderMessages.Due(null,
                    java.math.BigDecimal.valueOf(p.amount()), plan.currency(), p.due(), Math.max(0, -p.daysToDue()))),
                    user != null ? user.getFullName() : null, (String) ctx.get("payLink"));
            String event = p.redList() ? WorkflowTriggerEvent.MEMBERSHIP_PAYMENT_RED_LIST.name()
                    : WorkflowTriggerEvent.MEMBERSHIP_PAYMENT_DUE.name();
            try {
                workflowTriggerService.handleTriggerEvents(event,
                        plan.id() + ":" + p.due() + ":" + p.step(), inst.id(), ctx);
                fired++;
            } catch (Exception e) {
                log.warn("[fee-reminder] {} for plan {} failed: {}", event, plan.id(), e.getMessage());
            }
        }
        if (fired > 0) log.info("[fee-reminder] institute {}: {} reminder event(s)", inst.id(), fired);
        return fired;
    }

    /** An institute workflow is listening for this event (else nothing would be sent). */
    boolean workflowBound(String instituteId, String event) {
        Integer n = jdbc.queryForObject("""
                SELECT COUNT(*) FROM workflow_trigger wt JOIN workflow w ON w.id = wt.workflow_id
                 WHERE wt.institute_id = ? AND wt.trigger_event_name = ?
                   AND wt.status = 'ACTIVE' AND w.status = 'ACTIVE'
                """, Integer.class, instituteId, event);
        return n != null && n > 0;
    }

    /** The ready-to-send words, for the workflow to pass on (see FeeReminderMessages). */
    static void putMessage(Map<String, Object> ctx, FeeReminderSettings s, String stage,
                           List<FeeReminderMessages.Due> dues, String learnerName, String payLink) {
        FeeReminderMessages.Filled m = FeeReminderMessages.fill(s.messages(), stage, dues, learnerName, payLink);
        ctx.put("templateKey", m.key());
        ctx.put("messageSubject", m.subject());
        ctx.put("messageText", m.text());
        ctx.put("messageHtml", m.html());
        ctx.put("whatsappTemplate", m.whatsappTemplate());
        for (int i = 0; i < m.whatsappParams().size(); i++) ctx.put("wa" + (i + 1), m.whatsappParams().get(i));
        ctx.put("invoiceCount", dues.size());
        ctx.put("invoiceList", m.values().get("invoice_list"));
        ctx.put("totalDue", m.values().get("total_due"));
        ctx.put("maxDaysOverdue", m.values().get("max_days_overdue"));
        ctx.put("invoiceNumber", m.values().get("invoice_number"));
        ctx.put("dueDateText", m.values().get("due_date"));
    }

    /** One open invoice raised ahead of its due date. */
    record OpenInvoice(String userPlanId, String userId, LocalDate due, String invoiceId, String invoiceNumber,
                       java.math.BigDecimal amount, String currency) {}

    /**
     * Invoices raised ahead: the schedule runs per invoice, but each student gets ONE message a
     * day listing all their open invoices (oldest first, its stage picks the wording). Held
     * invoices are left out; the red-list alert stays one per invoice.
     */
    int runInvoices(InstituteRow inst, LocalDate today, ZoneId zone, boolean dueBound, boolean redBound) {
        FeeReminderSettings s = inst.settings();
        int lookBack = s.stopAfterDays() != null ? s.stopAfterDays()
                : Math.max(400, s.redListAfterDays() == null ? 0 : s.redListAfterDays());
        List<OpenInvoice> rows = jdbc.query("""
                SELECT fip.user_plan_id, fip.user_id, fip.due_date, i.id, i.invoice_number, i.total_amount, i.currency
                  FROM fee_invoice_period fip
                  JOIN invoice i ON i.id = fip.invoice_id AND i.status = 'PENDING_PAYMENT'
                 WHERE fip.institute_id = ? AND fip.due_date >= ?
                 ORDER BY fip.due_date, i.invoice_number
                """, (rs, n) -> new OpenInvoice(rs.getString(1), rs.getString(2), rs.getDate(3).toLocalDate(),
                        rs.getString(4), rs.getString(5), rs.getBigDecimal(6), rs.getString(7)),
                inst.id(), Date.valueOf(today.minusDays(lookBack)));
        if (rows.isEmpty()) return 0;
        Map<String, List<OpenInvoice>> byStudent = new java.util.LinkedHashMap<>();
        for (OpenInvoice r : rows) {
            if (!s.includes(r.userId())) continue;
            if (breakGuard != null && breakGuard.isFeeReminderHeld(inst.id(), r.userId(), r.userPlanId())) continue;
            byStudent.computeIfAbsent(r.userId(), k -> new ArrayList<>()).add(r);
        }
        if (byStudent.isEmpty()) return 0;
        Map<String, UserDTO> users = new HashMap<>();
        try {
            authService.getUsersFromAuthServiceByUserIds(new ArrayList<>(byStudent.keySet()))
                    .forEach(u -> users.put(u.getId(), u));
        } catch (Exception e) {
            log.warn("[fee-reminder] user lookup failed for institute {}: {}", inst.id(), e.getMessage());
        }
        int fired = 0;
        for (Map.Entry<String, List<OpenInvoice>> e : byStudent.entrySet()) {
            List<OpenInvoice> open = e.getValue();
            UserDTO user = users.get(e.getKey());
            boolean any = false;
            for (OpenInvoice r : open) {
                long daysToDue = ChronoUnit.DAYS.between(today, r.due());
                String step = s.stepFor(daysToDue);
                // Every invoice due a reminder today is claimed, so none is reminded twice.
                if (dueBound && step != null && claimStep(inst.id(), r.userPlanId(), r.due(), step)) any = true;
                if (redBound && s.redListAfterDays() != null && -daysToDue == s.redListAfterDays()
                        && claimStep(inst.id(), r.userPlanId(), r.due(), "RED_LIST")) {
                    fired += fire(inst, WorkflowTriggerEvent.MEMBERSHIP_PAYMENT_RED_LIST.name(),
                            r.invoiceId() + ":RED_LIST", invoiceContext(inst, s, today, List.of(r), user));
                }
            }
            if (!any) continue;
            fired += fire(inst, WorkflowTriggerEvent.MEMBERSHIP_PAYMENT_DUE.name(),
                    e.getKey() + ":" + today, invoiceContext(inst, s, today, open, user));
        }
        if (fired > 0) log.info("[fee-reminder] institute {}: {} reminder event(s) from invoices", inst.id(), fired);
        return fired;
    }

    private Map<String, Object> invoiceContext(InstituteRow inst, FeeReminderSettings s, LocalDate today,
                                               List<OpenInvoice> open, UserDTO user) {
        OpenInvoice oldest = open.get(0);
        long daysToDue = ChronoUnit.DAYS.between(today, oldest.due());
        String stage = daysToDue > 0 ? "BEFORE" : daysToDue == 0 ? "DUE" : "OVERDUE";
        List<FeeReminderMessages.Due> dues = open.stream().map(r -> new FeeReminderMessages.Due(r.invoiceNumber(),
                r.amount(), r.currency(), r.due(), Math.max(0, ChronoUnit.DAYS.between(r.due(), today)))).toList();
        Map<String, Object> ctx = new HashMap<>();
        ctx.put("userId", oldest.userId());
        ctx.put("userPlanId", oldest.userPlanId());
        ctx.put("invoiceId", oldest.invoiceId());
        ctx.put("invoiceIds", open.stream().map(OpenInvoice::invoiceId).toList());
        ctx.put("dueDate", oldest.due().toString());
        ctx.put("daysToDue", daysToDue);
        ctx.put("daysOverdue", Math.max(0, -daysToDue));
        ctx.put("stage", stage);
        ctx.put("step", s.stepFor(daysToDue));
        java.math.BigDecimal total = open.stream().map(OpenInvoice::amount).filter(java.util.Objects::nonNull)
                .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
        ctx.put("amount", formatAmount(total.doubleValue()));
        ctx.put("currency", oldest.currency());
        if (user != null) {
            ctx.put("learnerName", user.getFullName());
            ctx.put("learnerEmail", user.getEmail());
            ctx.put("learnerMobile", user.getMobileNumber());
        }
        String link = feeDuesLinks.payAllLink(inst.learnerPortal(), oldest.userId(), inst.id());
        if (link != null) ctx.put("payLink", link);
        putMessage(ctx, s, stage, dues, user != null ? user.getFullName() : null, link);
        return ctx;
    }

    private int fire(InstituteRow inst, String event, String eventId, Map<String, Object> ctx) {
        try {
            workflowTriggerService.handleTriggerEvents(event, eventId, inst.id(), ctx);
            return 1;
        } catch (Exception e) {
            log.warn("[fee-reminder] {} {} failed: {}", event, eventId, e.getMessage());
            return 0;
        }
    }

    boolean claimStep(String instituteId, String userPlanId, LocalDate due, String step) {
        return jdbc.update("""
                INSERT INTO fee_reminder_log (id, institute_id, user_plan_id, due_date, step)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (user_plan_id, due_date, step) DO NOTHING
                """, UUID.randomUUID().toString(), instituteId, userPlanId, Date.valueOf(due), step) > 0;
    }

    record PlanInfo(String id, String userId, String enrollInviteId, String currency, String planName) {}

    record Pending(PlanInfo plan, LocalDate due, long daysToDue, String step, boolean redList,
                   double amount, boolean autopay) {}

    private TransactionTemplate readOnly() {
        TransactionTemplate t = new TransactionTemplate(transactionManager);
        t.setReadOnly(true);
        return t;
    }

    /** Records the step; false when it was already sent (unique key), so each step goes out once. */
    boolean claim(String instituteId, Pending p) {
        int n = jdbc.update("""
                INSERT INTO fee_reminder_log (id, institute_id, user_plan_id, due_date, step)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (user_plan_id, due_date, step) DO NOTHING
                """, UUID.randomUUID().toString(), instituteId, p.plan().id(), Date.valueOf(p.due()), p.step());
        return n > 0;
    }

    static String payLink(String learnerPortal, UserDTO user) {
        if (!StringUtils.hasText(learnerPortal) || user == null || !StringUtils.hasText(user.getUsername())) return null;
        String base = learnerPortal.trim();
        if (!base.startsWith("http")) base = "https://" + base;
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + "/subscriptions/" + java.net.URLEncoder.encode(user.getUsername(), java.nio.charset.StandardCharsets.UTF_8);
    }

    static String formatAmount(double amount) {
        return amount == Math.rint(amount) ? String.valueOf((long) amount) : String.format(java.util.Locale.ROOT, "%.2f", amount);
    }
}
