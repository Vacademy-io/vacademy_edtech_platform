package vacademy.io.admin_core_service.features.fee_reminder;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.commerce.common.CommercePlans;
import vacademy.io.admin_core_service.features.enrolment_break.service.EnrolmentBreakGuard;
import vacademy.io.admin_core_service.features.institute.service.setting.PaymentSettingService;
import vacademy.io.admin_core_service.features.invoice.dto.AdminCreateInvoiceRequestDTO;
import vacademy.io.admin_core_service.features.invoice.dto.AdminInvoiceLineItemRequestDTO;
import vacademy.io.admin_core_service.features.invoice.dto.AdminInvoicePaymentLinkResponseDTO;
import vacademy.io.admin_core_service.features.invoice.dto.InvoiceProductLinkDTO;
import vacademy.io.admin_core_service.features.invoice.service.InvoiceService;
import vacademy.io.admin_core_service.features.regional_pricing.service.RegionalPriceLock;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.admin_core_service.features.user_subscription.util.BillingPeriod;
import vacademy.io.admin_core_service.features.user_subscription.util.PlanValidityResolver;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Raises each month's invoice ahead of its due date (FEE_REMINDER_SETTING.invoice_days_before),
 * as a proforma: the real invoice number is drawn only when it is paid.
 *
 * <p>One invoice per membership and billing period (fee_invoice_period). The first period is the
 * membership's current due date (its end date); while that stays unpaid, the next month's invoice
 * is still raised on time, so a student who misses months has one open invoice per month. Paying
 * an invoice adds exactly one period to the membership (InvoiceProductLinkDTO.onePeriod), so the
 * due date follows the oldest unpaid month.
 *
 * <p>Left alone: autopay members (charged automatically), paused memberships (no billing while
 * paused), shop orders, free plans, and memberships lapsed more than {@link #CATCH_UP_DAYS} days
 * (staff decide those). Holds stop reminders only, so held students still get invoices.
 *
 * <p>When a month is paid some other way (a gateway renewal on the student's memberships page,
 * or staff renewing by hand), its open invoice is cancelled so nobody is asked to pay twice.
 */
@Slf4j
@Service
public class FeeInvoiceService {

    /** Months whose due date is further back than this are not invoiced. */
    static final int CATCH_UP_DAYS = 90;
    private static final int MAX_PERIODS_PER_RUN = 4;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserPlanRepository userPlanRepository;
    @Autowired private InvoiceService invoiceService;
    @Autowired private PaymentSettingService paymentSettingService;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired(required = false) private EnrolmentBreakGuard breakGuard;
    @Autowired(required = false) private CommercePlans commercePlans;

    record Period(String userPlanId, String userId, LocalDate due, BigDecimal amount, String currency, String label) {}

    /** Raises what is due for one institute and cancels months paid another way. Returns invoices raised. */
    public int run(String instituteId, FeeReminderSettings s, LocalDate today, ZoneId zone) {
        if (!s.invoicesAhead()) return 0;
        cancelPaidElsewhere(instituteId, zone);
        int raised = 0;
        for (Period p : periodsDue(instituteId, s, today, zone)) {
            try {
                if (raise(instituteId, p)) raised++;
            } catch (Exception e) {
                log.warn("[fee-invoice] plan {} due {} failed: {}", p.userPlanId(), p.due(), e.getMessage());
            }
        }
        if (raised > 0) log.info("[fee-invoice] institute {}: {} invoice(s) raised", instituteId, raised);
        return raised;
    }

    /** The billing periods that should have an invoice by today. */
    List<Period> periodsDue(String instituteId, FeeReminderSettings s, LocalDate today, ZoneId zone) {
        int daysBefore = s.invoiceDaysBefore();
        Timestamp from = Timestamp.from(today.minusDays(CATCH_UP_DAYS).atStartOfDay(zone).toInstant());
        Timestamp to = Timestamp.from(today.plusDays(daysBefore + 1L).atStartOfDay(zone).toInstant());
        List<String> planIds = jdbc.queryForList("""
                SELECT up.id FROM user_plan up
                  JOIN enroll_invite ei ON ei.id = up.enroll_invite_id
                  JOIN payment_option po ON po.id = up.payment_option_id
                 WHERE ei.institute_id = ? AND up.status = 'ACTIVE' AND po.type = 'SUBSCRIPTION'
                   AND up.end_date >= ? AND up.end_date < ?
                """, String.class, instituteId, from, to);
        List<Period> out = new ArrayList<>();
        if (planIds.isEmpty()) return out;
        boolean calendar = paymentSettingService.isCalendarMonthBilling(instituteId);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        tx.executeWithoutResult(t -> {
            for (UserPlan plan : userPlanRepository.findAllById(planIds)) {
                if (plan.getEndDate() == null || !s.includes(plan.getUserId())) continue;
                if (commercePlans != null && commercePlans.isCommercePlan(plan)) continue;
                if (Boolean.TRUE.equals(plan.getAutoRenewalEnabled())) continue;
                if (breakGuard != null && breakGuard.isPlanPaused(plan.getId())) continue;
                double price = RegionalPriceLock.linePrice(plan);
                if (price <= 0) continue;
                String currency = RegionalPriceLock.currency(plan,
                        plan.getPaymentPlan() != null ? plan.getPaymentPlan().getCurrency() : null);
                String name = plan.getPaymentPlan() != null && plan.getPaymentPlan().getName() != null
                        ? plan.getPaymentPlan().getName() : "Membership fee";
                int validity = PlanValidityResolver.resolveValidityDays(plan);
                java.util.Date d = plan.getEndDate();
                for (int i = 0; i < MAX_PERIODS_PER_RUN && validity > 0; i++) {
                    LocalDate due = d.toInstant().atZone(zone).toLocalDate();
                    if (due.minusDays(daysBefore).isAfter(today)) break;
                    if (!due.isBefore(today.minusDays(CATCH_UP_DAYS))) {
                        out.add(new Period(plan.getId(), plan.getUserId(), due,
                                BigDecimal.valueOf(price).setScale(2, RoundingMode.HALF_UP), currency,
                                name + " · " + due.format(MONTH)));
                    }
                    d = BillingPeriod.add(d, validity, calendar, zone);
                }
            }
        });
        return out;
    }

    /** Claims the period, then raises its invoice; false when it already has one. */
    boolean raise(String instituteId, Period p) {
        String claimId = UUID.randomUUID().toString();
        int claimed = jdbc.update("""
                INSERT INTO fee_invoice_period (id, institute_id, user_id, user_plan_id, due_date)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (user_plan_id, due_date) DO NOTHING
                """, claimId, instituteId, p.userId(), p.userPlanId(), Date.valueOf(p.due()));
        if (claimed == 0) return false;
        try {
            AdminCreateInvoiceRequestDTO req = new AdminCreateInvoiceRequestDTO();
            req.setUserIds(List.of(p.userId()));
            req.setInstituteId(instituteId);
            req.setCurrency(p.currency());
            req.setDueDate(p.due().atTime(23, 59, 59));
            req.setForceProforma(true);
            AdminInvoiceLineItemRequestDTO line = new AdminInvoiceLineItemRequestDTO();
            line.setDescription(p.label());
            line.setQuantity(1);
            line.setUnitPrice(p.amount());
            line.setItemType("PLAN");
            req.setLineItems(List.of(line));
            InvoiceProductLinkDTO link = new InvoiceProductLinkDTO();
            link.setType(InvoiceProductLinkDTO.TYPE_RENEWAL);
            link.setUserPlanId(p.userPlanId());
            link.setOnePeriod(true);
            link.setPeriodDueDate(p.due().toString());
            req.setProductLink(link);
            // Silent: the reminder schedule decides when the student hears about it.
            List<AdminInvoicePaymentLinkResponseDTO> made = invoiceService.createAdminInvoices(req, null, false);
            if (made.isEmpty()) throw new IllegalStateException("no invoice was created");
            jdbc.update("UPDATE fee_invoice_period SET invoice_id = ? WHERE id = ?", made.get(0).getInvoiceId(), claimId);
            return true;
        } catch (RuntimeException e) {
            // Free the period so the next run tries again.
            jdbc.update("DELETE FROM fee_invoice_period WHERE id = ? AND invoice_id IS NULL", claimId);
            throw e;
        }
    }

    /**
     * Open invoices for months the membership already covers, paid some other way. Not when a
     * later month's invoice was paid first: then this month is still owed.
     */
    int cancelPaidElsewhere(String instituteId, ZoneId zone) {
        List<String> ids = jdbc.queryForList("""
                SELECT fip.invoice_id FROM fee_invoice_period fip
                  JOIN invoice i ON i.id = fip.invoice_id AND i.status = 'PENDING_PAYMENT'
                  JOIN user_plan up ON up.id = fip.user_plan_id
                 WHERE fip.institute_id = ?
                   AND fip.due_date < CAST((up.end_date AT TIME ZONE 'UTC') AT TIME ZONE ? AS DATE)
                   AND NOT EXISTS (SELECT 1 FROM fee_invoice_period later
                                     JOIN invoice li ON li.id = later.invoice_id AND li.status = 'PAID'
                                    WHERE later.user_plan_id = fip.user_plan_id AND later.due_date > fip.due_date)
                """, String.class, instituteId, zone.getId());
        int n = 0;
        for (String id : ids) {
            try {
                invoiceService.rejectInvoice(id, instituteId, "This month was paid another way", null);
                n++;
            } catch (Exception e) {
                log.warn("[fee-invoice] could not cancel invoice {}: {}", id, e.getMessage());
            }
        }
        if (n > 0) log.info("[fee-invoice] institute {}: {} invoice(s) cancelled, paid another way", instituteId, n);
        return n;
    }
}
