package vacademy.io.admin_core_service.core.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The people a staff-made invoice is for. {@code POST /v1/invoices/admin/create} and
 * {@code /admin/preview} take their user ids from the request. The rule: each person named is
 * known in the institute the request is for.
 *
 * <p>Known in an institute means what {@link RecordInstituteResolver#ofPerson} means: an enrolment
 * row of any status, a form response of their own or about them, or, for someone with neither, a
 * lead profile. A person on record in a sub-organization that {@code institute_suborg} links under
 * the institute of the request, by a link of any status, is known in that institute as well: a
 * parent institute bills the learners of its sub-organizations. The other way round does not hold:
 * a sub-organization asking for a person who is on record in its parent only is outside the rule.
 * The enrolment row of a sub-organization's learner usually names the parent institute itself, so
 * the links are read only when somebody is not found under the institute of the request directly.
 *
 * <p>The people are looked up with one statement for the whole list
 * ({@link RecordInstituteResolver#ofPeople}), and the links with one more when they are needed. An
 * entry without text names nobody and is not counted. The rule is about the people, so it is the
 * same for every caller.
 *
 * <p>{@code security.invoice-person.mode} (env SECURITY_INVOICE_PERSON_MODE), read at startup:
 * {@code log} (default) lets every request go on and writes
 * {@code INVOICE_PERSON_OTHER_INSTITUTE route=create|preview user=... institute=... people=... nowhere=... of=... mode=...}
 * for a request that names somebody outside the rule, where {@code people} is how many of the
 * {@code of} people named are outside it and {@code nowhere} is how many of those are on record
 * in no institute at all; {@code enforce} writes the same line and answers 403
 * before anything is stored, numbered or answered; {@code off} looks nobody up. Any other value
 * means log.
 *
 * <p>A lookup that fails refuses nobody in any mode:
 * {@code INVOICE_PERSON_LOOKUP_FAILED route=... user=... institute=... of=... mode=... error=...}
 * is written with the class of the error and the request goes on.
 */
@Component
public class InvoicePersonGuard implements InitializingBean {

    public static final String PROPERTY = "security.invoice-person.mode";

    private static final Logger log = LoggerFactory.getLogger(InvoicePersonGuard.class);

    private final RecordInstituteResolver records;
    private final RuleMode mode;

    public InvoicePersonGuard(RecordInstituteResolver records, @Value("${" + PROPERTY + ":log}") String mode) {
        this.records = records;
        this.mode = RuleMode.of(mode);
    }

    @Override
    public void afterPropertiesSet() {
        log.info("A staff-made invoice is for people known in the institute it is made for: {}={}.", PROPERTY, mode);
    }

    /** True when a request outside the rule is refused. */
    public boolean enforces() {
        return mode == RuleMode.ENFORCE;
    }

    /**
     * Call before anything is stored, numbered or answered.
     *
     * @param route       {@code create} or {@code preview}, the word the line carries
     * @param instituteId the institute the request is for
     * @param personIds   the user ids the request names
     * @throws ForbiddenException (403) in enforce mode, when somebody named is not known in the institute
     */
    public void check(String route, CustomUserDetails user, String instituteId, Collection<String> personIds) {
        if (mode == RuleMode.OFF) {
            return;
        }
        Set<String> named = new LinkedHashSet<>();
        if (personIds != null) {
            for (String id : personIds) {
                if (StringUtils.hasText(id)) {
                    named.add(id);
                }
            }
        }
        String caller = user == null ? null : InstituteAccessValidator.logId(user.getUserId());
        String institute = InstituteAccessValidator.logId(instituteId);
        Outside outside;
        try {
            outside = outside(instituteId, named);
        } catch (RuntimeException e) {
            log.warn("INVOICE_PERSON_LOOKUP_FAILED route={} user={} institute={} of={} mode={} error={}", route, caller,
                    institute, named.size(), mode, e.getClass().getSimpleName());
            return;
        }
        if (outside.people() == 0) {
            return;
        }
        log.info("INVOICE_PERSON_OTHER_INSTITUTE route={} user={} institute={} people={} nowhere={} of={} mode={}",
                route, caller, institute, outside.people(), outside.nowhere(), named.size(), mode);
        if (mode == RuleMode.ENFORCE) {
            throw new ForbiddenException("Access denied: this person is not in your institute");
        }
    }

    /** The people outside the rule, and how many of them are on record in no institute at all. */
    private record Outside(int people, int nowhere) {
    }

    /** How many of these people are not known in the institute, nor in a sub-organization linked under it. */
    private Outside outside(String instituteId, Set<String> named) {
        Map<String, Set<String>> knownIn = records.ofPeople(named);
        // For each person who is not known in the institute itself, where they are on record.
        List<Set<String>> notHere = new ArrayList<>();
        Set<String> elsewhere = new LinkedHashSet<>();
        int nowhere = 0;
        for (String person : named) {
            Set<String> institutes = knownIn.get(person);
            if (!institutes.contains(instituteId)) {
                notHere.add(institutes);
                elsewhere.addAll(institutes);
                if (institutes.isEmpty()) {
                    nowhere++;
                }
            }
        }
        if (elsewhere.isEmpty()) {
            // Everybody is known here, or those who are not are on record nowhere: no link could help.
            return new Outside(notHere.size(), nowhere);
        }
        Set<String> linked = records.subOrgsLinkedUnder(instituteId, elsewhere);
        int outside = 0;
        for (Set<String> institutes : notHere) {
            if (institutes.stream().noneMatch(linked::contains)) {
                outside++;
            }
        }
        return new Outside(outside, nowhere);
    }
}
