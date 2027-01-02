package vacademy.io.admin_core_service.features.payments.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.Collection;

/**
 * What a payment must agree on with the record it pays:
 * <ul>
 *   <li>institute: the institute whose gateway account takes or confirms the payment is the one the
 *       payment log belongs to;</li>
 *   <li>amount and currency: a payment for a plan that is started from a request is not lower than what
 *       is owed for the plan, and in its currency.</li>
 * </ul>
 *
 * <p>{@code security.payment-checks.mode} (env SECURITY_PAYMENT_CHECKS_MODE), read at startup: {@code log}
 * (default) lets every payment go on and writes {@code PAYMENT_CHECK_WOULD_REFUSE step=... reason=institute|amount|currency
 * institute=... owner=... mode=...}; {@code enforce} writes the same line and answers 403 before a status is
 * changed or a payment is started; {@code off} looks at nothing. Any other value means log. An owner that
 * is not known refuses nobody, and neither does a lookup that fails: {@code PAYMENT_CHECK_NOT_CHECKED} is
 * written and the payment goes on.
 */
@Slf4j
@Component
public class PaymentCheckRule implements InitializingBean {

    public static final String PROPERTY = "security.payment-checks.mode";

    static final double TOLERANCE = 0.01;

    private final RuleMode mode;

    public PaymentCheckRule(@Value("${" + PROPERTY + ":log}") String mode) {
        this.mode = RuleMode.of(mode);
    }

    @Override
    public void afterPropertiesSet() {
        log.info("A payment is taken and confirmed by the institute it belongs to, for what is owed: {}={}.",
                PROPERTY, mode);
    }

    /**
     * Runs a check with the lookups it needs.
     *
     * @throws ForbiddenException (403) in enforce mode, when the check refuses
     */
    public void check(String step, Runnable check) {
        if (mode == RuleMode.OFF) {
            return;
        }
        try {
            check.run();
        } catch (ForbiddenException refused) {
            throw refused;
        } catch (RuntimeException e) {
            log.warn("PAYMENT_CHECK_NOT_CHECKED step={} mode={} error={}", step, mode, e.getClass().getSimpleName());
        }
    }

    /** As {@link #check}, for a caller that answers a refusal itself: false when the check refuses. */
    public boolean passes(String step, Runnable check) {
        try {
            check(step, check);
            return true;
        } catch (ForbiddenException refused) {
            return false;
        }
    }

    /**
     * @param step      the word the log line uses for the place that asks
     * @param institute the institute whose gateway account is used
     * @param owners    the institutes of the payment logs; null entries are not known
     */
    public void requireSameInstitute(String step, String institute, Collection<String> owners) {
        if (!StringUtils.hasText(institute)) {
            return;
        }
        for (String owner : owners) {
            if (StringUtils.hasText(owner) && !owner.equals(institute)) {
                refuse(step, "institute", institute, owner);
                return;
            }
        }
    }

    /** {@code owed} and {@code owedCurrency} are what the plan's own records say; null when they say nothing. */
    public void requireWhatIsOwed(String step, String institute, Double asked, String askedCurrency,
                                  Double owed, String owedCurrency) {
        if (owed != null && owed > 0 && (asked == null || !(asked >= owed - TOLERANCE))) {
            refuse(step, "amount", institute, institute);
            return;
        }
        if (StringUtils.hasText(askedCurrency) && StringUtils.hasText(owedCurrency)
                && !askedCurrency.trim().equalsIgnoreCase(owedCurrency.trim())) {
            refuse(step, "currency", institute, institute);
        }
    }

    private void refuse(String step, String reason, String institute, String owner) {
        log.warn("PAYMENT_CHECK_WOULD_REFUSE step={} reason={} institute={} owner={} mode={}", step, reason,
                InstituteStaffCheck.logId(institute), InstituteStaffCheck.logId(owner), mode);
        if (mode == RuleMode.ENFORCE) {
            throw new ForbiddenException("This payment does not match the record it is for");
        }
    }
}
