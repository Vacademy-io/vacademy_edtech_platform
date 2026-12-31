package vacademy.io.auth_service.feature.second_step.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.service.PasswordOnlyAccounts;
import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.auth.service.UserRoleService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides whether a sign-in that has just passed its first factor needs a second step.
 *
 * <p>Called by each password-like route after the credential check and before anything that
 * changes the account (accepting an invite, ending other logins, the device limit), so a sign-in
 * that is asked or refused here leaves the user's other devices signed in.
 *
 * <p>Only users with a live staff role are ever asked; learners and parents pass straight on in
 * every mode. No parameter of a request skips the step: a client that does not say it can show the
 * step is refused, never let through. The one exception is set by the operator, not by a request:
 * staff who belong only to the demo institutes named in {@code security.two-step.demo-institutes}
 * (sample data, logins handed to visitors) are not asked.
 */
@Service
public class SignInStepGate {

    private static final Logger log = LoggerFactory.getLogger(SignInStepGate.class);

    /** Sent by clients that can show the second step. */
    public static final String CLIENT_HEADER = "X-Client-Sign-In-Step";
    /** A remembered device's value (device_trust from an earlier passed step). */
    public static final String DEVICE_HEADER = "X-Sign-In-Device";
    /** Set by the OAuth success handler when the sign-in state says the client can show the step. */
    public static final String CLIENT_ATTRIBUTE = "signInStepClient";

    public static final Duration CHALLENGE_LIFE = Duration.ofMinutes(10);

    private final SecondStepStore store;
    private final UserRoleRepository userRoleRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SignInStepMode mode;
    /** From this instant LOG acts as ENFORCE; null = no date. */
    private final Instant enforceFrom;
    /** Staff who belong only to these institutes are asked while the mode is still LOG. */
    private final Set<String> earlyInstitutes;
    /** Staff who belong only to these institutes are never asked: demo accounts with sample data. */
    private final Set<String> demoInstitutes;
    Clock clock = Clock.systemUTC();
    /** Absent in unit tests that do not set it: support sign-in is then not offered. */
    @Autowired(required = false)
    SupportSignInSettings support;

    /** Without a demo list: nobody is left out. */
    public SignInStepGate(SecondStepStore store, UserRoleRepository userRoleRepository, String mode,
                          String enforceFrom, String earlyInstitutes) {
        this(store, userRoleRepository, mode, enforceFrom, earlyInstitutes, "");
    }

    @Autowired
    public SignInStepGate(SecondStepStore store, UserRoleRepository userRoleRepository,
                          @Value("${security.two-step.mode:off}") String mode,
                          @Value("${security.two-step.enforce-from:}") String enforceFrom,
                          @Value("${security.two-step.early-institutes:}") String earlyInstitutes,
                          @Value("${security.two-step.demo-institutes:}") String demoInstitutes) {
        this.store = store;
        this.userRoleRepository = userRoleRepository;
        this.mode = SignInStepMode.parse(mode);
        this.enforceFrom = parseDate(enforceFrom);
        this.earlyInstitutes = ids(earlyInstitutes);
        this.demoInstitutes = ids(demoInstitutes);
        log.info("security.two-step.mode={} enforce-from={} early-institutes={} demo-institutes={}", this.mode,
                this.enforceFrom == null ? "none" : this.enforceFrom, this.earlyInstitutes.size(),
                this.demoInstitutes.size());
        if (this.mode == SignInStepMode.OFF && this.enforceFrom != null) {
            log.warn("security.two-step.enforce-from is set but has no effect while security.two-step.mode is off");
        }
    }

    private static Set<String> ids(String list) {
        return Arrays.stream((list == null ? "" : list).split(","))
                .map(String::trim).filter(id -> !id.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    /** Blank or unreadable = no date, so a mistyped value never starts the step. */
    private static Instant parseDate(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return Instant.parse(value.trim());
        } catch (DateTimeParseException e) {
            log.error("security.two-step.enforce-from is not an ISO-8601 instant such as 2030-01-31T18:30:00Z; "
                    + "no date is set");
            return null;
        }
    }

    /** The configured mode. What applies to one person now is {@link #effectiveMode}. */
    public SignInStepMode mode() {
        return mode;
    }

    /** The configured start date; empty when there is none or the mode is off. */
    public Optional<Instant> enforceFrom() {
        return mode == SignInStepMode.OFF ? Optional.empty() : Optional.ofNullable(enforceFrom);
    }

    /**
     * The mode that applies now to a person with these live staff institutes. LOG becomes ENFORCE
     * for everyone at the start date, and before it for staff whose institutes are all on the early list.
     */
    public SignInStepMode effectiveMode(Collection<String> staffInstitutes) {
        if (mode != SignInStepMode.LOG) {
            return mode;
        }
        boolean started = enforceFrom != null && !clock.instant().isBefore(enforceFrom);
        boolean early = !staffInstitutes.isEmpty() && earlyInstitutes.containsAll(staffInstitutes);
        return started || early ? SignInStepMode.ENFORCE : SignInStepMode.LOG;
    }

    /**
     * True for staff who are never asked: every institute where they hold a live staff role is a
     * named demo institute. One role anywhere else, or a platform account, and the person is asked
     * like everyone. Always false while the step is off.
     */
    public boolean demoOnly(User user, Collection<String> staffInstitutes) {
        return mode != SignInStepMode.OFF && !staffInstitutes.isEmpty()
                && demoInstitutes.containsAll(staffInstitutes) && !PasswordOnlyAccounts.includes(user);
    }

    /** The mode that applies now to this person: {@link #effectiveMode(Collection)}, but LOG for demo-only staff. */
    public SignInStepMode effectiveMode(User user, Collection<String> staffInstitutes) {
        return demoOnly(user, staffInstitutes) ? SignInStepMode.LOG : effectiveMode(staffInstitutes);
    }

    /**
     * The level a one-time-proof sign-in records, or null (nothing recorded) when the step is off.
     * An account that only opens with its password is refused here whatever the mode, so a route
     * that takes a code or an outside identity as full proof can never open one.
     */
    public static String oneTime(SignInStepGate gate, User user) {
        PasswordOnlyAccounts.refuse(user);
        return gate == null || gate.mode == SignInStepMode.OFF ? null : SecondStepLevel.ONE_TIME;
    }

    /** Makes the login's refresh token, recording the level only when there is one. */
    public static RefreshToken createRefreshToken(RefreshTokenService refreshTokenService, String username,
                                                  String clientName, String level) {
        return level == null ? refreshTokenService.createRefreshToken(username, clientName)
                : refreshTokenService.createRefreshToken(username, clientName, level);
    }

    /** For callers whose gate may be absent (unit tests built with @InjectMocks): absent = off. */
    public static SignInStepDecision decide(SignInStepGate gate, User user, SignInRoute route, SignInContext ctx) {
        return gate == null ? SignInStepDecision.proceed(null) : gate.decide(user, route, ctx);
    }

    public SignInStepDecision decide(User user, SignInRoute route, SignInContext ctx) {
        if (mode == SignInStepMode.OFF) {
            return SignInStepDecision.proceed(null);
        }
        List<String> staffInstitutes = staffInstitutes(user);
        // A platform account is asked even when it holds no staff role anywhere.
        if (staffInstitutes.isEmpty() && !PasswordOnlyAccounts.includes(user)) {
            return SignInStepDecision.proceed(SecondStepLevel.NOT_ASKED);
        }
        boolean clientCanAsk = route.showsStep() && clientCanAsk();
        String inst = ctx == null ? null : ctx.getInstituteId();
        String client = ctx == null ? null : ctx.getClientName();
        if (demoOnly(user, staffInstitutes)) {
            event("DEMO_NOT_ASKED", user.getId(), inst, route, client, clientCanAsk, null);
            return SignInStepDecision.proceed(SecondStepLevel.NOT_ASKED);
        }
        if (effectiveMode(staffInstitutes) == SignInStepMode.LOG || !route.asks()) {
            event("WOULD_ASK", user.getId(), inst, route, client, clientCanAsk, null);
            return SignInStepDecision.proceed(SecondStepLevel.NOT_ASKED);
        }

        if (route.showsStep() && rememberedDevice(user.getId())) {
            event("DEVICE_ACCEPTED", user.getId(), inst, route, client, clientCanAsk, "DEVICE");
            return SignInStepDecision.proceed(SecondStepLevel.DEVICE);
        }
        Instant now = clock.instant();
        if (!staffInstitutes.isEmpty() && store.pausedInstitutes(staffInstitutes, now).containsAll(staffInstitutes)) {
            event("PASSED", user.getId(), inst, route, client, clientCanAsk, SecondStepLevel.PAUSED);
            return SignInStepDecision.proceed(SecondStepLevel.PAUSED);
        }
        List<String> methods = methods(user);
        if (methods.isEmpty()) {
            event("NO_CHANNEL", user.getId(), inst, route, client, clientCanAsk, null);
            return SignInStepDecision.proceed(SecondStepLevel.NO_CHANNEL);
        }
        if (!clientCanAsk) {
            if (route.showsStep()) {
                event("OLD_CLIENT_REFUSED", user.getId(), inst, route, client, false, null);
            }
            throw new SignInStepRefusedException(HttpStatus.UNAUTHORIZED, SignInStepRefusedException.UNSUPPORTED_CLIENT,
                    "This app needs an update to sign in. Please refresh the page or update the app.");
        }

        String challenge = SecondStepCrypto.newOpaqueValue();
        store.createChallenge(SecondStepCrypto.sha256Hex(challenge), user.getId(), route.name(), toJson(ctx),
                now.plus(CHALLENGE_LIFE));
        event("ASKED", user.getId(), inst, route, client, true, String.join(",", methods));
        return SignInStepDecision.ask(JwtResponseDto.builder()
                .secondStepRequired(true)
                .challenge(challenge)
                .methods(methods)
                .emailHint(hasEmail(user) ? emailHint(user.getEmail()) : null)
                .phoneHint(hasPhone(user) ? phoneHint(user.getMobileNumber()) : null)
                .expiresIn((int) CHALLENGE_LIFE.toSeconds())
                .supportSignIn(support != null && support.on() && SupportSignInService.offeredOn(route) ? true : null)
                .build());
    }

    /** Institutes where the user holds a live staff role (any ACTIVE / INVITED role but STUDENT / PARENT). */
    public List<String> staffInstitutes(User user) {
        List<UserRole> roles = userRoleRepository.findByUser(user);
        if (roles == null) {
            return List.of();
        }
        return roles.stream().filter(UserRoleService::isLiveStaffRole).map(UserRole::getInstituteId)
                .filter(Objects::nonNull).distinct().collect(Collectors.toList());
    }

    /** The ways this user can meet the step, in the order a client should offer them. */
    public List<String> methods(User user) {
        List<String> methods = new ArrayList<>();
        Optional<SecondStepStore.UserStep> step = store.findUserStep(user.getId());
        if (step.isPresent() && step.get().totpEnabled()) {
            methods.add("TOTP");
        }
        if (hasEmail(user)) {
            methods.add("EMAIL");
        }
        if (hasPhone(user)) {
            methods.add("WHATSAPP");
        }
        if (!methods.isEmpty() && !store.unusedRecoveryCodes(user.getId()).isEmpty()) {
            methods.add("RECOVERY");
        }
        return methods;
    }

    private boolean rememberedDevice(String userId) {
        String value = currentRequest().map(r -> r.getHeader(DEVICE_HEADER)).orElse(null);
        if (!StringUtils.hasText(value) || value.length() > 200) {
            return false;
        }
        Optional<SecondStepStore.Device> device = store.findDevice(SecondStepCrypto.sha256Hex(value.trim()));
        if (device.isEmpty() || !deviceStillValid(device.get(), userId)) {
            return false;
        }
        store.touchDevice(device.get().id(), clock.instant());
        return true;
    }

    /** Not revoked, not past its fixed 30 days, and made after the user last ended all logins. */
    boolean deviceStillValid(SecondStepStore.Device device, String userId) {
        Instant now = clock.instant();
        if (!userId.equals(device.userId()) || device.revokedAt() != null || !device.expiresAt().isAfter(now)) {
            return false;
        }
        Optional<Instant> cutoff = store.loginCutoff(userId);
        return cutoff.isEmpty() || cutoff.get().isBefore(device.createdAt());
    }

    /** The header (HTTP routes) or the OAuth state flag (redirect sign-ins, which cannot send headers). */
    private static boolean clientCanAsk() {
        Optional<HttpServletRequest> request = currentRequest();
        if (request.isEmpty()) {
            return false;
        }
        if ("1".equals(trim(request.get().getHeader(CLIENT_HEADER)))) {
            return true;
        }
        return Boolean.TRUE.equals(request.get().getAttribute(CLIENT_ATTRIBUTE));
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    static Optional<HttpServletRequest> currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return Optional.of(attributes.getRequest());
        }
        return Optional.empty();
    }

    private String toJson(SignInContext ctx) {
        try {
            return objectMapper.writeValueAsString(ctx == null ? new SignInContext() : ctx);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static boolean hasEmail(User user) {
        return user.getEmail() != null && user.getEmail().trim().indexOf('@') > 0;
    }

    static boolean hasPhone(User user) {
        return user.getMobileNumber() != null && user.getMobileNumber().replaceAll("\\D", "").length() >= 8;
    }

    static String emailHint(String email) {
        String e = email.trim();
        int at = e.indexOf('@');
        String local = e.substring(0, at);
        String domain = e.substring(at + 1);
        int dot = domain.lastIndexOf('.');
        String domainHead = dot > 0 ? domain.substring(0, dot) : domain;
        String tld = dot > 0 ? domain.substring(dot) : "";
        return local.substring(0, Math.min(2, local.length())) + "***@"
                + domainHead.substring(0, Math.min(1, domainHead.length())) + "***" + tld;
    }

    static String phoneHint(String phone) {
        String digits = phone.replaceAll("\\D", "");
        return "******" + digits.substring(digits.length() - 4);
    }

    /** One log line per step event. Never carries a code, a challenge, an e-mail or a secret. */
    static void event(String name, String userId, String inst, SignInRoute route, String client, Boolean hdr,
                      String method) {
        log.warn("TWO_STEP_{} user={} inst={} route={} factor={} client={} hdr={} method={}", name, userId, inst,
                route == null ? null : route.name(), route == null ? null : route.factor(), client, hdr, method);
    }
}
