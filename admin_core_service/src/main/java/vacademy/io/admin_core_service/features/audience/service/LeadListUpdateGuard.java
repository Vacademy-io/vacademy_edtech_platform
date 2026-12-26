package vacademy.io.admin_core_service.features.audience.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.admin_core_service.core.security.InstituteStaffCheck;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.core.security.RuleMode;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.List;
import java.util.Map;

/**
 * Who may change a lead list ({@code PUT /v1/audience/campaign/{audienceId}}): someone who works in
 * the institute the list belongs to, which need not be the one the caller has selected
 * ({@link InstituteStaffCheck} says who that is), or a platform super admin. The institute is the
 * stored list's own, not one the request names. A list that does not exist is left to the route,
 * which answers for it.
 *
 * <p>{@code security.lead-list-update.mode} (env SECURITY_LEAD_LIST_UPDATE_MODE), read at startup:
 * {@code log} (default) lets every caller go on and writes
 * {@code LEAD_LIST_UPDATE_WOULD_REFUSE user=... institute=... reason=not_staff|no_institute mode=...}
 * for a caller outside the rule ({@code no_institute}: the stored list carries none);
 * {@code enforce} writes the same line and answers 403 before anything is stored; {@code off} does
 * neither. Any other value means log.
 *
 * <p>The institute is read by one statement on the list's key, on the primary database and apart
 * from what the route itself has read. When that fails, {@code log} mode changes no answer and
 * writes {@code LEAD_LIST_UPDATE_CHECK_FAILED mode=... error=...} with the class of the error; in
 * {@code enforce} mode the error is the answer.
 */
@Slf4j
@Component
public class LeadListUpdateGuard implements InitializingBean {

    public static final String PROPERTY = "security.lead-list-update.mode";

    private final InstituteStaffCheck staff;
    private final RecordInstituteResolver records;
    private final RuleMode mode;

    public LeadListUpdateGuard(InstituteStaffCheck staff, RecordInstituteResolver records,
                               @Value("${" + PROPERTY + ":log}") String mode) {
        this.staff = staff;
        this.records = records;
        this.mode = RuleMode.of(mode);
    }

    @Override
    public void afterPropertiesSet() {
        log.info("Lead lists are changed by staff of the institute they belong to: {}={}.", PROPERTY, mode);
    }

    /**
     * Call before the list is changed.
     *
     * @throws ForbiddenException (403) in enforce mode, for a caller outside the rule
     */
    public void check(CustomUserDetails user, String audienceId) {
        if (mode == RuleMode.OFF) {
            return;
        }
        String institute;
        try {
            Map<String, String> stored = records.institutesByAudience(List.of(audienceId));
            institute = stored.get(audienceId);
            if (!stored.containsKey(audienceId) || staff.worksIn(user, institute)) {
                return;
            }
        } catch (RuntimeException e) {
            if (mode == RuleMode.ENFORCE) {
                throw e;
            }
            log.warn("LEAD_LIST_UPDATE_CHECK_FAILED mode={} error={}", mode, e.getClass().getSimpleName());
            return; // log mode changes no answer, not even when a lookup fails
        }
        log.info("LEAD_LIST_UPDATE_WOULD_REFUSE user={} institute={} reason={} mode={}",
                InstituteStaffCheck.logId(user == null ? null : user.getUserId()), InstituteStaffCheck.logId(institute),
                institute == null ? "no_institute" : "not_staff", mode);
        if (mode == RuleMode.ENFORCE) {
            throw new ForbiddenException("Only staff of the institute this lead list belongs to can change it");
        }
    }
}
