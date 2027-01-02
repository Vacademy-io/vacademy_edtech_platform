package vacademy.io.admin_core_service.features.invoice.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.GuardedChild;
import vacademy.io.admin_core_service.core.security.GuardianAccessGuard;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.centre.service.CentreScopeGuard;
import vacademy.io.admin_core_service.features.invoice.entity.Invoice;
import vacademy.io.admin_core_service.features.invoice.repository.InvoiceRepository;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Locale;

/**
 * Who may start the payment of an invoice from a signed-in session
 * ({@code POST /v1/invoices/{invoiceId}/initiate-payment}):
 * <ul>
 *   <li>the person the invoice is for, known from the sign-in alone (no {@code clientId} needed);</li>
 *   <li>a guardian linked to that person, as the fee receipt routes decide it
 *       ({@link GuardianAccessGuard#requireLinkedChild}, signed in to the invoice's institute);</li>
 *   <li>staff of the institute the invoice belongs to, or a platform super admin
 *       ({@link InstituteAccessValidator#isStaffOfInstitute}); staff limited to a centre only
 *       for an invoice of their centre ({@link CentreScopeGuard#requireRecord}).</li>
 * </ul>
 * The institute is always the invoice's own, never one the request names. An invoice id that
 * does not exist is left to the route, which answers it as it always has.
 *
 * <p>{@code security.invoice-pay-start.mode} (env SECURITY_INVOICE_PAY_START_MODE): {@code log}
 * (default) starts the payment for everyone and writes
 * {@code INVOICE_PAY_START_OTHER_PERSON user=... institute=... reason=not_payer_or_staff|outside_centre}
 * for a caller outside the rule; {@code enforce} answers that caller 403. When the caller could
 * not be checked, {@code INVOICE_PAY_START_LOOKUP_FAILED} is written: {@code log} starts the
 * payment, {@code enforce} answers 503 so the caller can try again. Any other value means log.
 * Only ids are logged.
 *
 * <p>The payment page that opens from a link without a login has its own route
 * ({@code OpenInvoiceController}) and does not come through here.
 */
@Slf4j
@Component
public class InvoicePaymentStartGuard {

    static final String NOT_PAYER_OR_STAFF = "not_payer_or_staff";
    static final String OUTSIDE_CENTRE = "outside_centre";

    private final InvoiceRepository invoiceRepository;
    private final InstituteAccessValidator instituteAccessValidator;
    private final GuardianAccessGuard guardianAccessGuard;
    private final CentreScopeGuard centreScopeGuard;
    private final boolean enforce;

    public InvoicePaymentStartGuard(InvoiceRepository invoiceRepository,
                                    InstituteAccessValidator instituteAccessValidator,
                                    GuardianAccessGuard guardianAccessGuard,
                                    CentreScopeGuard centreScopeGuard,
                                    @Value("${security.invoice-pay-start.mode:log}") String mode) {
        this.invoiceRepository = invoiceRepository;
        this.instituteAccessValidator = instituteAccessValidator;
        this.guardianAccessGuard = guardianAccessGuard;
        this.centreScopeGuard = centreScopeGuard;
        this.enforce = "enforce".equals(mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Call before the payment of {@code invoiceId} is started for {@code user}. Returns when the
     * caller may start it, when the invoice does not exist, and always in log mode.
     *
     * @throws ForbiddenException (403) in enforce mode, for a caller outside the rule
     * @throws VacademyException  (503) in enforce mode, when the caller could not be checked
     */
    public void check(CustomUserDetails user, String invoiceId) {
        String institute = null;
        Refusal refusal;
        try {
            Invoice invoice = invoiceRepository.findById(invoiceId).orElse(null);
            if (invoice == null) {
                return; // not an invoice: the route's own lookup answers
            }
            institute = invoice.getInstituteId();
            refusal = refusal(user, invoice);
        } catch (RuntimeException e) {
            log.warn("INVOICE_PAY_START_LOOKUP_FAILED user={} institute={} error={} mode={}",
                    user != null ? logId(user.getUserId()) : null, logId(institute),
                    e.getClass().getSimpleName(), enforce ? "enforce" : "log");
            if (enforce) {
                throw new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Your access could not be checked just now. Please try again.");
            }
            return;
        }
        if (refusal == null) {
            return;
        }
        log.info("INVOICE_PAY_START_OTHER_PERSON user={} institute={} reason={} mode={}",
                user != null ? logId(user.getUserId()) : null, logId(institute), refusal.reason(),
                enforce ? "enforce" : "log");
        if (enforce) {
            throw refusal.answer();
        }
    }

    /** Why a caller is outside the rule, and the answer they get in enforce mode. */
    private record Refusal(String reason, ForbiddenException answer) {
    }

    /**
     * Null when the caller may start this invoice's payment. A caller is outside the rule only
     * when every part of it could be read and none admits them: a lookup that failed is thrown
     * on, unless another part has already admitted the caller.
     */
    private Refusal refusal(CustomUserDetails user, Invoice invoice) {
        // The person the invoice is for.
        if (user != null && StringUtils.hasText(user.getUserId()) && user.getUserId().equals(invoice.getUserId())) {
            return null;
        }
        String institute = invoice.getInstituteId();
        ForbiddenException outsideCentre = null;
        RuntimeException notChecked = null;
        // Staff of the invoice's institute; staff limited to a centre, for that centre's invoices.
        try {
            if (instituteAccessValidator.isStaffOfInstitute(user, institute)) {
                centreScopeGuard.requireRecord(user, institute, invoice.getSubOrgId(), invoice.getUserId());
                return null;
            }
        } catch (ForbiddenException e) {
            outsideCentre = e;
        } catch (RuntimeException e) {
            notChecked = e;
        }
        // A guardian linked to the person the invoice is for.
        try {
            if (isLinkedGuardian(user, invoice)) {
                return null;
            }
        } catch (RuntimeException e) {
            notChecked = e;
        }
        if (notChecked != null) {
            throw notChecked;
        }
        if (outsideCentre != null) {
            return new Refusal(OUTSIDE_CENTRE, outsideCentre);
        }
        return new Refusal(NOT_PAYER_OR_STAFF, new ForbiddenException(
                "Access denied: only the person this invoice is for, their guardian or institute staff can pay it"));
    }

    /**
     * The guardian rule of the fee receipt routes: linked to the person, the person enrolled in
     * the {@code clientId} institute, and that institute is the invoice's. Only a PARENT
     * principal can pass it, so nobody else is looked up.
     */
    private boolean isLinkedGuardian(CustomUserDetails user, Invoice invoice) {
        if (!InstituteAccessValidator.hasAnyAuthority(user, "PARENT")) {
            return false;
        }
        try {
            GuardedChild child = guardianAccessGuard.requireLinkedChild(user, invoice.getUserId());
            return child != null && invoice.getInstituteId() != null
                    && invoice.getInstituteId().equals(child.instituteId());
        } catch (ForbiddenException e) {
            return false;
        }
    }

    /** An id as the lines above write it: letters, digits, {@code _} and {@code -}; else {@code invalid}. */
    private static String logId(String id) {
        if (id == null) {
            return null;
        }
        return id.matches("[A-Za-z0-9_-]{1,64}") ? id : "invalid";
    }
}
