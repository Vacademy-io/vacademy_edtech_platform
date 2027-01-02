package vacademy.io.auth_service.feature.second_step.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.second_step.store.SecondStepStore;
import vacademy.io.common.auth.entity.User;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A signed-in user's own second-step settings: authenticator app, recovery codes, remembered
 * devices. Anything that adds or removes a way to sign in needs a fresh code first.
 */
@Service
public class SecondStepSelfService {

    private static final Logger log = LoggerFactory.getLogger(SecondStepSelfService.class);

    public static final int RECOVERY_CODE_COUNT = 10;
    static final Duration PENDING_TOTP_LIFE = Duration.ofMinutes(10);
    static final Duration OWN_CODE_GAP = Duration.ofSeconds(30);

    private final SecondStepStore store;
    private final SignInStepGate gate;
    private final SecondStepFactors factors;
    private final String issuer;
    Clock clock = Clock.systemUTC();

    public SecondStepSelfService(SecondStepStore store, SignInStepGate gate, SecondStepFactors factors,
                                 @Value("${security.two-step.totp-issuer:Vacademy}") String issuer) {
        this.store = store;
        this.gate = gate;
        this.factors = factors;
        this.issuer = issuer;
    }

    public Map<String, Object> status(User user) {
        Map<String, Object> status = new LinkedHashMap<>();
        List<String> staffInstitutes = gate.staffInstitutes(user);
        Optional<SecondStepStore.UserStep> step = store.findUserStep(user.getId());
        // Staff of demo institutes only are never asked, so they are told of no start date.
        boolean demoOnly = gate.demoOnly(user, staffInstitutes);
        status.put("mode", gate.effectiveMode(user, staffInstitutes).name());
        if (!demoOnly) {
            gate.enforceFrom().ifPresent(date -> status.put("enforce_from", date.toString()));
        }
        status.put("applies", !staffInstitutes.isEmpty());
        status.put("totp_enabled", step.map(SecondStepStore.UserStep::totpEnabled).orElse(false));
        status.put("recovery_codes_left", store.unusedRecoveryCodes(user.getId()).size());
        status.put("remembered_devices", store.listDevices(user.getId(), clock.instant()).size());
        status.put("methods", gate.methods(user));
        if (SignInStepGate.hasEmail(user)) {
            status.put("email_hint", SignInStepGate.emailHint(user.getEmail()));
        }
        if (SignInStepGate.hasPhone(user)) {
            status.put("phone_hint", SignInStepGate.phoneHint(user.getMobileNumber()));
        }
        boolean emailConfirmed = factors.addressConfirmed(user, SecondStepFactors.EMAIL);
        status.put("email_confirmed", emailConfirmed);
        status.put("phone_confirmed", factors.addressConfirmed(user, SecondStepFactors.WHATSAPP));
        // Said only to staff who are, or will be, asked for a code and have not received one yet.
        if (!staffInstitutes.isEmpty() && !demoOnly && !emailConfirmed && SignInStepGate.hasEmail(user)
                && (gate.enforceFrom().isPresent() || gate.effectiveMode(staffInstitutes) == SignInStepMode.ENFORCE)
                && Boolean.FALSE.equals(factors.emailTakesMail(user))) {
            status.put("email_takes_mail", false);
        }
        return status;
    }

    /** Sends a code to the user's own e-mail or WhatsApp, to prove a change. */
    public Map<String, Object> sendOwnCode(User user, String requestedChannel, String instituteId) {
        factors.assertNotHeld(user.getId());
        String channel = SecondStepFactors.normaliseMethod(requestedChannel);
        if (!StringUtils.hasText(channel)) {
            channel = SignInStepGate.hasEmail(user) ? SecondStepFactors.EMAIL : SecondStepFactors.WHATSAPP;
        }
        if (!SecondStepFactors.hasAddress(user, channel)) {
            throw new SignInStepRefusedException(HttpStatus.BAD_REQUEST, SignInStepRefusedException.METHOD_UNAVAILABLE,
                    "That way of receiving a code is not available for this account.");
        }
        factors.assertMaySend(user.getId());
        if (store.countEvents(user.getId(), SecondStepFactors.EVENT_SENT, clock.instant().minus(OWN_CODE_GAP)) > 0) {
            throw new SignInStepRefusedException(HttpStatus.TOO_MANY_REQUESTS,
                    SignInStepRefusedException.TOO_MANY_SENDS, "Please wait a little before asking for another code.");
        }
        String institute = StringUtils.hasText(instituteId) ? instituteId
                : gate.staffInstitutes(user).stream().findFirst().orElse(null);
        factors.sendCode(user, channel, institute);
        SignInStepGate.event("SENT", user.getId(), institute, null, null, null, channel);
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("sent", true);
        answer.put("channel", channel);
        return answer;
    }

    /** Confirms, with a code from {@link #sendOwnCode}, that the user's e-mail or phone receives codes. */
    public Map<String, Object> confirmAddress(User user, String requestedMethod, String code) {
        String method = SecondStepFactors.normaliseMethod(requestedMethod);
        if (!SecondStepFactors.hasAddress(user, method)) {
            throw new SignInStepRefusedException(HttpStatus.BAD_REQUEST, SignInStepRefusedException.METHOD_UNAVAILABLE,
                    "That way of receiving a code is not available for this account.");
        }
        requireFreshProof(user, method, code);
        factors.recordAddressConfirmed(user, method);
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("confirmed", true);
        answer.put("method", method);
        return answer;
    }

    /** A fresh code (e-mail, WhatsApp, authenticator or recovery) proving the change is the owner's. */
    void requireFreshProof(User user, String requestedMethod, String code) {
        factors.assertNotHeld(user.getId());
        String method = SecondStepFactors.normaliseMethod(requestedMethod);
        if (method == null || factors.check(user, method, code) == null) {
            if (StringUtils.hasText(code)) {
                factors.recordWrongAnswer(user, method);
            }
            throw new SignInStepRefusedException(HttpStatus.UNAUTHORIZED,
                    SignInStepRefusedException.FRESH_CODE_REQUIRED, "Please confirm with a fresh code.");
        }
    }

    /** Starts authenticator set-up. The secret is shown once and only kept encrypted. */
    public Map<String, Object> startTotp(User user, String method, String code) {
        if (!factors.canStoreSecrets()) {
            log.error("TWO_STEP_TOTP_UNAVAILABLE: no key is set for storing authenticator secrets");
            throw new SignInStepRefusedException(HttpStatus.SERVICE_UNAVAILABLE,
                    SignInStepRefusedException.METHOD_UNAVAILABLE, "Authenticator apps are not available yet.");
        }
        requireFreshProof(user, method, code);
        byte[] secret = SecondStepCrypto.randomBytes(20);
        store.savePendingTotp(user.getId(), factors.encryptSecret(secret), clock.instant());
        String base32 = SecondStepCrypto.base32Encode(secret);
        String account = StringUtils.hasText(user.getEmail()) ? user.getEmail().trim() : user.getUsername();
        String label = URLEncoder.encode(issuer + ":" + account, StandardCharsets.UTF_8).replace("+", "%20");
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("secret", base32);
        answer.put("otpauth_uri", "otpauth://totp/" + label + "?secret=" + base32 + "&issuer="
                + URLEncoder.encode(issuer, StandardCharsets.UTF_8).replace("+", "%20")
                + "&algorithm=SHA1&digits=" + SecondStepCrypto.TOTP_DIGITS + "&period="
                + SecondStepCrypto.TOTP_PERIOD_SECONDS);
        answer.put("expires_in", PENDING_TOTP_LIFE.toSeconds());
        return answer;
    }

    /** Finishes set-up with a code from the app. Gives recovery codes when the user has none. */
    public Map<String, Object> confirmTotp(User user, String code) {
        factors.assertNotHeld(user.getId());
        SecondStepStore.UserStep step = store.findUserStep(user.getId())
                .filter(s -> s.totpPendingEnc() != null && s.totpPendingAt() != null
                        && s.totpPendingAt().plus(PENDING_TOTP_LIFE).isAfter(clock.instant()))
                .orElseThrow(() -> new SignInStepRefusedException(HttpStatus.BAD_REQUEST,
                        SignInStepRefusedException.METHOD_UNAVAILABLE, "Please start the set-up again."));
        byte[] secret = factors.decryptSecret(step.totpPendingEnc());
        long matched = secret == null ? -1 : SecondStepCrypto.matchTotp(secret, code, clock.instant().getEpochSecond());
        if (matched < 0) {
            factors.recordWrongAnswer(user, SecondStepFactors.TOTP);
            throw new SignInStepRefusedException(HttpStatus.UNAUTHORIZED, SignInStepRefusedException.WRONG_CODE,
                    "That code is not right.");
        }
        store.enableTotp(user.getId(), step.totpPendingEnc(), matched, clock.instant());
        store.audit(user.getId(), user.getId(), null, "TOTP_ADDED", null, clock.instant());
        factors.notify(user, null, "Authenticator app added",
                "An authenticator app was added to your account for signing in. If this was not you, "
                        + "contact your institute.");
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("totp_enabled", true);
        if (store.unusedRecoveryCodes(user.getId()).isEmpty()) {
            answer.put("recovery_codes", newRecoveryCodes(user));
        }
        return answer;
    }

    public void removeTotp(User user, String method, String code) {
        requireFreshProof(user, method, code);
        store.clearTotp(user.getId());
        store.audit(user.getId(), user.getId(), null, "TOTP_REMOVED", null, clock.instant());
        factors.notify(user, null, "Authenticator app removed",
                "The authenticator app was removed from your account. If this was not you, contact your institute.");
    }

    /** New recovery codes; the old ones stop working. Shown once. */
    public List<String> regenerateRecoveryCodes(User user, String method, String code) {
        requireFreshProof(user, method, code);
        return newRecoveryCodes(user);
    }

    List<String> newRecoveryCodes(User user) {
        List<String> plain = new ArrayList<>();
        List<SecondStepStore.RecoveryCode> stored = new ArrayList<>();
        for (int i = 0; i < RECOVERY_CODE_COUNT; i++) {
            String code = SecondStepCrypto.newRecoveryCode();
            String salt = SecondStepCrypto.newSalt();
            plain.add(code.substring(0, 5) + "-" + code.substring(5));
            stored.add(new SecondStepStore.RecoveryCode(UUID.randomUUID().toString(), salt,
                    SecondStepCrypto.recoveryHash(salt, code)));
        }
        store.replaceRecoveryCodes(user.getId(), stored, clock.instant());
        store.audit(user.getId(), user.getId(), null, "RECOVERY_REGENERATED", null, clock.instant());
        return plain;
    }

    public List<Map<String, Object>> devices(User user) {
        List<Map<String, Object>> list = new ArrayList<>();
        Instant now = clock.instant();
        for (SecondStepStore.Device device : store.listDevices(user.getId(), now)) {
            if (!gate.deviceStillValid(device, user.getId())) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", device.id());
            row.put("label", device.label());
            row.put("created_at", device.createdAt());
            row.put("expires_at", device.expiresAt());
            row.put("last_used_at", device.lastUsedAt());
            list.add(row);
        }
        return list;
    }

    /**
     * Forgets one remembered device, or all of them. Needs no code: it only takes access away,
     * and the device simply asks for the step again next time.
     */
    public int forgetDevices(User user, String deviceId) {
        int revoked = store.revokeDevices(user.getId(), deviceId, clock.instant());
        store.audit(user.getId(), user.getId(), null, "DEVICES_FORGOTTEN", deviceId == null ? "all" : deviceId,
                clock.instant());
        return revoked;
    }
}
