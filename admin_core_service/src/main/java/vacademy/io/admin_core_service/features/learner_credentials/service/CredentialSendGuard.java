package vacademy.io.admin_core_service.features.learner_credentials.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.RecordInstituteResolver;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.learner.service.LearnerProfileEditGuard;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.tracing.MdcTaskDecorator;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Rules for the dashboard routes that send, show or export a person's login in an institute's
 * name: learner credentials, the password-reset mail and link, the learner portal's login mail,
 * a guardian's credentials and the guardian credential file; and for the routes that choose the
 * template of the first two.
 * <ul>
 *   <li>{@link #requireStaff}: the caller is staff of the named institute
 *       ({@link InstituteAccessValidator#isStaffOfInstitute}: the {@code clientId} header names
 *       it and the caller holds a staff role there).</li>
 *   <li>{@link #requirePersonOfInstitute}: the person named in the request is known in the named
 *       institute: an enrolment row of any status or a form response
 *       ({@link RecordInstituteResolver#ofLearnerOrLead}), or a role there that is not deleted
 *       ({@link LearnerProfileEditGuard#belongsTo}: guardians, staff, custom roles).</li>
 *   <li>{@link #requireOwnTemplates}: a template used for the message, or chosen for later ones,
 *       is the named institute's own or a platform template ({@value #PLATFORM_TEMPLATES}).</li>
 *   <li>{@link #loginToSend}, {@link #guardianLoginToSend}, {@link #requireVisibleLogin} and
 *       {@link #loginsToExport}: the caller may see the login. auth-service is asked in the
 *       caller's name ({@link AuthService#getUsersCredentialsForViewer}) and leaves out every
 *       person whose login the caller may not see, with every value of its
 *       {@code security.list-logins.mode}. One person it leaves out is still sent their login:
 *       the one the request names, when they hold no role in any institute (a lead).</li>
 * </ul>
 * A platform super admin passes all of them.
 *
 * <p>{@code security.credential-sends.mode} (env SECURITY_CREDENTIAL_SENDS_MODE):
 * <ul>
 *   <li>{@code off}: nothing is checked, and logins are fetched without naming the caller.</li>
 *   <li>{@code log} (default, and any other value): every request is answered as with
 *       {@code off}. The look-ups of the last three rules run beside the request, which does not
 *       wait for them. A request outside a rule is written as
 *       {@code CREDENTIAL_SEND_WOULD_REFUSE route=... user=... institute=... target=... owner=... reason=not_staff|not_member|other_institute_template|login_withheld mode=log}.</li>
 *   <li>{@code enforce}: such a request is answered 403 and the same line is written with
 *       {@code mode=enforce}. The credential file is still given; the logins withheld from the
 *       caller stay empty in it.</li>
 * </ul>
 * In the line {@code target} is the person the request names and {@code owner} the person whose
 * login it is: the same person, or the guardian found through a student ({@code -} until found).
 * For the file both are {@code -} and {@code withheld=... of=...} follow. When a rule could not
 * be checked, {@code CREDENTIAL_SEND_LOOKUP_FAILED} is written and {@code enforce} answers 503.
 * Only ids are logged.
 */
@Slf4j
@Component
public class CredentialSendGuard {

    public static final String LEARNER_CREDENTIALS_SEND = "learnerCredentials.send";
    public static final String LEARNER_CREDENTIALS_GET_TEMPLATE = "learnerCredentials.getTemplateConfig";
    public static final String LEARNER_CREDENTIALS_SET_TEMPLATE = "learnerCredentials.setTemplateConfig";
    public static final String LEARNER_CREDENTIALS_CLEAR_TEMPLATE = "learnerCredentials.clearTemplateConfig";
    public static final String PASSWORD_RESET_SEND = "learnerPasswordReset.send";
    public static final String PASSWORD_RESET_LINK = "learnerPasswordReset.link";
    public static final String PASSWORD_RESET_SET_TEMPLATE = "learnerPasswordReset.setTemplateConfig";
    public static final String LEARNER_PORTAL_SEND_CRED = "learnerPortal.sendCred";
    public static final String GUARDIAN_SHARE_CREDENTIALS = "parentLink.shareCredentials";
    public static final String GUARDIAN_EXPORT_CREDENTIALS = "parentLink.exportCredentials";
    public static final String GUARDIAN_SET_TEMPLATE = "parentLink.setCredentialTemplate";

    static final String NOT_STAFF = "not_staff";
    static final String NOT_MEMBER = "not_member";
    static final String OTHER_INSTITUTE_TEMPLATE = "other_institute_template";
    static final String LOGIN_WITHHELD = "login_withheld";

    /** The owner of the templates every institute may use. */
    static final String PLATFORM_TEMPLATES = "DEFAULT";

    private enum Mode {
        OFF("off"), LOG("log"), ENFORCE("enforce");

        private final String word;

        Mode(String word) {
            this.word = word;
        }
    }

    /** What the lines name: the route, the caller, the institute, the person named and the login's owner. */
    private record Asked(String route, String user, String instituteId, String target, String owner) {
    }

    private final InstituteAccessValidator instituteAccessValidator;
    private final RecordInstituteResolver recordInstituteResolver;
    private final LearnerProfileEditGuard learnerProfileEditGuard;
    private final AuthService authService;
    private final Mode mode;

    /**
     * Runs the look-ups of {@code log}. Small and bounded: when it is full a check is given up
     * and written as failed, never run or queued on the request's thread.
     */
    private Executor besideTheRequest = lookups();

    public CredentialSendGuard(InstituteAccessValidator instituteAccessValidator,
                               RecordInstituteResolver recordInstituteResolver,
                               LearnerProfileEditGuard learnerProfileEditGuard,
                               AuthService authService,
                               @Value("${security.credential-sends.mode:log}") String mode) {
        this.instituteAccessValidator = instituteAccessValidator;
        this.recordInstituteResolver = recordInstituteResolver;
        this.learnerProfileEditGuard = learnerProfileEditGuard;
        this.authService = authService;
        String value = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        this.mode = "off".equals(value) ? Mode.OFF : "enforce".equals(value) ? Mode.ENFORCE : Mode.LOG;
        log.info("security.credential-sends.mode={}", this.mode.word);
    }

    /**
     * The caller is staff of {@code instituteId}, or a platform super admin.
     *
     * @param target the person the request names, for the line; null when it names none
     * @throws ForbiddenException (403) in enforce mode, for any other caller
     */
    public void requireStaff(String route, CustomUserDetails caller, String instituteId, String target) {
        if (mode == Mode.OFF || instituteAccessValidator.isStaffOfInstitute(caller, instituteId)) {
            return;
        }
        refuse(asked(route, caller, instituteId, target), NOT_STAFF, "Only staff of this institute can do this");
    }

    /**
     * {@code personId} is known in {@code instituteId}. The server's own tables are read first;
     * the person's roles are asked of auth-service only when those do not place them there.
     *
     * @throws ForbiddenException (403) in enforce mode, for a person of no tie to the institute
     * @throws VacademyException  (503) in enforce mode, when that could not be read
     */
    public void requirePersonOfInstitute(String route, CustomUserDetails caller, String instituteId, String personId) {
        if (passesUnchecked(caller)) {
            return;
        }
        Asked asked = asked(route, caller, instituteId, personId);
        check(asked, () -> {
            boolean belongs;
            try {
                belongs = recordInstituteResolver.ofLearnerOrLead(personId).contains(instituteId)
                        || learnerProfileEditGuard.belongsTo(personId, instituteId);
            } catch (RuntimeException e) {
                couldNotCheck(asked, e);
                return;
            }
            if (!belongs) {
                refuse(asked, NOT_MEMBER, "This person does not belong to this institute");
            }
        });
    }

    /**
     * Every template the message would use, or the one chosen for later messages, is the
     * institute's own or a platform template. An id that names no template is left to the send,
     * which finds nothing to send with it.
     *
     * @param target      the person the request names, for the line; null when it names none
     * @param templateIds the ids, read only when the rule is checked; blank entries are skipped
     * @throws ForbiddenException (403) in enforce mode, for a template of another institute
     * @throws VacademyException  (503) in enforce mode, when that could not be read
     */
    public void requireOwnTemplates(String route, CustomUserDetails caller, String instituteId, String target,
                                    Supplier<? extends Collection<String>> templateIds) {
        if (passesUnchecked(caller)) {
            return;
        }
        Asked asked = asked(route, caller, instituteId, target);
        check(asked, () -> {
            boolean ofAnotherInstitute;
            try {
                ofAnotherInstitute = anyOfAnotherInstitute(templateIds.get(), instituteId);
            } catch (RuntimeException e) {
                couldNotCheck(asked, e);
                return;
            }
            if (ofAnotherInstitute) {
                refuse(asked, OTHER_INSTITUTE_TEMPLATE, "This template does not belong to this institute");
            }
        });
    }

    private boolean anyOfAnotherInstitute(Collection<String> templateIds, String instituteId) {
        for (String id : templateIds == null ? Set.<String>of() : new LinkedHashSet<>(templateIds)) {
            if (!StringUtils.hasText(id)) {
                continue;
            }
            List<String> owners = recordInstituteResolver.ofTemplate(id);
            if (!owners.isEmpty() && !owners.contains(instituteId) && !owners.contains(PLATFORM_TEMPLATES)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The login of the person the request names, for the message the caller asked to send: the
     * entry auth-service holds for it (its password may be empty), or null when it holds none.
     *
     * @throws ForbiddenException (403) in enforce mode, when the caller may not see the login
     * @throws VacademyException  (503) in enforce mode, when that could not be read
     */
    public UserCredentials loginToSend(String route, CustomUserDetails caller, String instituteId, String personId) {
        return login(caller, new Asked(route, idOf(caller), instituteId, personId, personId), true);
    }

    /**
     * {@link #loginToSend} for the guardian found through the student the request names. A
     * guardian whose login the caller may not see is refused, also one who holds no role.
     */
    public UserCredentials guardianLoginToSend(String route, CustomUserDetails caller, String instituteId,
                                               String studentId, String guardianId) {
        return login(caller, new Asked(route, idOf(caller), instituteId, studentId, guardianId), false);
    }

    /**
     * The rule of {@link #loginToSend} before a mail this service does not write itself:
     * auth-service's own login mail, or what a workflow of the institute sends.
     *
     * @throws ForbiddenException (403) in enforce mode, when the caller may not see the login
     * @throws VacademyException  (503) in enforce mode, when that could not be read
     */
    public void requireVisibleLogin(String route, CustomUserDetails caller, String instituteId, String personId) {
        if (passesUnchecked(caller)) {
            return;
        }
        Asked asked = new Asked(route, idOf(caller), instituteId, personId, personId);
        check(asked, () -> seenLogin(asked, true));
    }

    private UserCredentials login(CustomUserDetails caller, Asked asked, boolean ownerIsNamed) {
        if (!passesUnchecked(caller)) {
            if (mode == Mode.ENFORCE) {
                UserCredentials seen = seenLogin(asked, ownerIsNamed);
                if (seen != null) {
                    return seen;
                }
            } else {
                check(asked, () -> seenLogin(asked, ownerIsNamed));
            }
        }
        List<UserCredentials> stored = authService.getUsersCredentials(List.of(asked.owner()));
        return stored == null || stored.isEmpty() ? null : stored.get(0);
    }

    /**
     * The login as auth-service gives it to the caller. Null when the login may be sent although
     * auth-service leaves it out: its owner is named in the request and holds no role anywhere.
     * With {@code log} null also after a line was written.
     */
    private UserCredentials seenLogin(Asked asked, boolean ownerIsNamed) {
        UserCredentials seen;
        boolean lead;
        try {
            seen = seenLogins(asked.user(), Set.of(asked.owner()), false).get(asked.owner());
            lead = seen == null && ownerIsNamed && authService.getRoleMembershipsStrict(asked.owner()).isEmpty();
        } catch (RuntimeException e) {
            couldNotCheck(asked, e);
            return null;
        }
        if (seen == null && !lead) {
            refuse(asked, LOGIN_WITHHELD, "You cannot send this person's login details");
        }
        return seen;
    }

    /**
     * The logins of {@code ownerIds} for a file the caller asked for. With {@code enforce} only
     * those the caller may see; the file is still given. Whenever some are withheld one line with
     * the counts is written. A login without a stored password is not withheld.
     *
     * @throws VacademyException (503) in enforce mode, when that could not be read
     */
    public List<UserCredentials> loginsToExport(String route, CustomUserDetails caller, String instituteId,
                                                List<String> ownerIds) {
        if (!passesUnchecked(caller)) {
            Asked asked = new Asked(route, idOf(caller), instituteId, null, null);
            if (mode == Mode.ENFORCE) {
                return seenLoginsOf(asked, ownerIds);
            }
            check(asked, () -> seenLoginsOf(asked, ownerIds));
        }
        return authService.getUsersCredentials(ownerIds);
    }

    private List<UserCredentials> seenLoginsOf(Asked asked, List<String> ownerIds) {
        Set<String> owners = new LinkedHashSet<>();
        for (String id : ownerIds == null ? List.<String>of() : ownerIds) {
            if (StringUtils.hasText(id)) {
                owners.add(id);
            }
        }
        Map<String, UserCredentials> seen;
        try {
            seen = seenLogins(asked.user(), owners, true);
        } catch (RuntimeException e) {
            couldNotCheck(asked, e);
            return List.of();
        }
        int withheld = owners.size() - seen.size();
        if (withheld > 0) {
            write(asked, LOGIN_WITHHELD, " withheld=" + withheld + " of=" + owners.size());
        }
        return new ArrayList<>(seen.values());
    }

    /**
     * By owner, the logins auth-service gives {@code viewerId}; a person it leaves out is not in the map.
     *
     * @param shown the viewer reads them, rather than having them sent to their owners
     */
    private Map<String, UserCredentials> seenLogins(String viewerId, Set<String> ownerIds, boolean shown) {
        Map<String, UserCredentials> seen = new LinkedHashMap<>();
        if (!StringUtils.hasText(viewerId) || ownerIds.isEmpty()) {
            return seen;
        }
        for (UserCredentials login : shown ? authService.getUsersCredentialsShownTo(List.copyOf(ownerIds), viewerId)
                : authService.getUsersCredentialsForViewer(List.copyOf(ownerIds), viewerId)) {
            if (login != null && login.getUserId() != null && ownerIds.contains(login.getUserId())) {
                seen.putIfAbsent(login.getUserId(), login);
            }
        }
        return seen;
    }

    private boolean passesUnchecked(CustomUserDetails caller) {
        return mode == Mode.OFF || instituteAccessValidator.isPlatformSuperAdmin(caller);
    }

    /** Checks a rule: with {@code enforce} in the request, which its refusal ends; with {@code log} beside it. */
    private void check(Asked asked, Runnable rule) {
        if (mode == Mode.ENFORCE) {
            rule.run();
            return;
        }
        try {
            besideTheRequest.execute(MdcTaskDecorator.wrap(rule));
        } catch (RejectedExecutionException e) {
            writeCouldNotCheck(asked, e);
        }
    }

    private static Executor lookups() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(500),
                task -> {
                    Thread thread = new Thread(task, "credential-send-check");
                    thread.setDaemon(true);
                    return thread;
                });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    private static String idOf(CustomUserDetails caller) {
        return caller == null ? null : caller.getUserId();
    }

    /** For a rule that comes before the login: its owner is the person named, but a guardian is not found yet. */
    private static Asked asked(String route, CustomUserDetails caller, String instituteId, String target) {
        return new Asked(route, idOf(caller), instituteId, target,
                GUARDIAN_SHARE_CREDENTIALS.equals(route) ? null : target);
    }

    /** Writes the line; in enforce mode answers 403 with {@code message}. */
    private void refuse(Asked asked, String reason, String message) {
        write(asked, reason, "");
        if (mode == Mode.ENFORCE) {
            throw new ForbiddenException(message);
        }
    }

    private void write(Asked asked, String reason, String counts) {
        log.info("CREDENTIAL_SEND_WOULD_REFUSE route={} user={} institute={} target={} owner={} reason={} mode={}{}",
                asked.route(), logId(asked.user()), logId(asked.instituteId()), logId(asked.target()),
                logId(asked.owner()), reason, mode.word, counts);
    }

    /** Writes the failed check; in enforce mode answers 503 so the caller can try again. */
    private void couldNotCheck(Asked asked, RuntimeException e) {
        writeCouldNotCheck(asked, e);
        if (mode == Mode.ENFORCE) {
            throw new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                    "This request could not be checked just now. Please try again.");
        }
    }

    private void writeCouldNotCheck(Asked asked, RuntimeException e) {
        log.warn("CREDENTIAL_SEND_LOOKUP_FAILED route={} user={} institute={} target={} owner={} error={} mode={}",
                asked.route(), logId(asked.user()), logId(asked.instituteId()), logId(asked.target()),
                logId(asked.owner()), NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName(),
                mode.word);
    }

    /** An id as the lines above write it: letters, digits, {@code _} and {@code -}; {@code -} when there is none; else {@code invalid}. */
    private static String logId(String id) {
        if (!StringUtils.hasText(id)) {
            return "-";
        }
        return id.matches("[A-Za-z0-9_-]{1,64}") ? id : "invalid";
    }
}
