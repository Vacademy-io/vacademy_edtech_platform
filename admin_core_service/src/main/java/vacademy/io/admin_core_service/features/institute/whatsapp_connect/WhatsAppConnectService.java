package vacademy.io.admin_core_service.features.institute.whatsapp_connect;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.admin_core_service.features.audience.entity.OAuthConnectState;
import vacademy.io.admin_core_service.features.audience.repository.OAuthConnectStateRepository;
import vacademy.io.admin_core_service.features.audience.service.TokenEncryptionService;
import vacademy.io.admin_core_service.features.institute.service.setting.ConnectedWhatsAppNumber;
import vacademy.io.admin_core_service.features.institute.service.setting.WhatsAppSettingService;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.CompleteRequest;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.Connection;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.Health;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.PinRequest;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.Result;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectDtos.Status;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectMetaClient.Grant;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectMetaClient.MetaConnectException;
import vacademy.io.admin_core_service.features.institute.whatsapp_connect.WhatsAppConnectMetaClient.PhoneNumber;
import vacademy.io.common.exceptions.VacademyException;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Connects an institute's WhatsApp number to Vacademy's Meta app after Meta's sign-up window.
 *
 * <p>Order matters. Everything that can say no is asked first: whether this institute may connect at
 * all (it has no WhatsApp provider yet), whether the customer really granted this account and number,
 * and whether the number belongs to another institute. Only then is anything changed at Meta. A step
 * that fails takes back the ones before it, and the settings are saved last, so an institute is
 * either fully connected or as it was. No database transaction is open during a call to Meta.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WhatsAppConnectService {

    static final String SESSION_VENDOR = "META_WHATSAPP_CONNECT";
    private static final int PIN_SESSION_MINUTES = 30;
    private static final Duration PHONE_DATA_LIMIT = Duration.ofHours(23);
    private static final Pattern META_ID = Pattern.compile("\\d{5,32}");
    private static final Pattern PIN = Pattern.compile("\\d{6}");
    /** Longer than every call to Meta of one attempt timing out; freed as soon as the attempt ends. */
    private static final Duration ATTEMPT_LIMIT = Duration.ofMinutes(6);

    private final WhatsAppConnectProperties properties;
    private final WhatsAppConnectMetaClient meta;
    private final WhatsAppChannelClient channels;
    private final WhatsAppSettingService settings;
    private final OAuthConnectStateRepository sessions;
    private final TokenEncryptionService encryption;
    private final PlatformTransactionManager transactionManager;
    private final LockProvider lockProvider;
    private final ObjectMapper objectMapper;

    /** A granted number on its way to being connected. */
    private record Candidate(String accessToken, String accountId, PhoneNumber number, boolean onPhoneApp) {
    }

    public Status status(String instituteId) {
        ConnectedWhatsAppNumber connected = settings.connectedNumber(instituteId).orElse(null);
        if (connected != null) {
            return new Status(false, null, null, null, connectionOf(connected));
        }
        if (!properties.isOnFor(instituteId) || settings.hasAnyProvider(instituteId)) {
            return new Status(false, null, null, null, null);
        }
        return new Status(true, properties.appId(), properties.configId(), properties.origins(), null);
    }

    public Health health(String instituteId) {
        ConnectedWhatsAppNumber connected = requireConnected(instituteId);
        try {
            PhoneNumber number = meta.phoneNumber(connected.accessToken(), connected.phoneNumberId());
            if (connected.onPhoneApp() && !number.onBusinessApp()) {
                return new Health(false, number.status(), number.qualityRating(),
                        "This number is no longer linked to the WhatsApp Business app. Please disconnect and connect again");
            }
            askForPhoneData(instituteId, connected);
            if (!meta.isSubscribed(connected.accessToken(), connected.accountId(), connected.appId())) {
                return new Health(false, number.status(), number.qualityRating(),
                        "Incoming messages are not reaching Vacademy. Please disconnect and connect again");
            }
            return new Health("CONNECTED".equalsIgnoreCase(number.status()), number.status(), number.qualityRating(), null);
        } catch (MetaConnectException e) {
            return new Health(false, null, null, e.getMessage());
        }
    }

    public Result complete(String instituteId, String userId, CompleteRequest request) {
        return oneAtATime(instituteId, () -> completeLocked(instituteId, userId, request));
    }

    private Result completeLocked(String instituteId, String userId, CompleteRequest request) {
        requireMayConnect(instituteId);
        if (request == null || request.code() == null || request.code().isBlank()) {
            throw refuse(HttpStatus.BAD_REQUEST, "Meta did not confirm the sign-up. Please connect again");
        }
        Candidate candidate;
        try {
            candidate = granted(request);
        } catch (MetaConnectException e) {
            throw metaRefused(instituteId, "sign-up", e);
        }
        return connect(instituteId, userId, candidate, properties.pinFor(candidate.number().id()), null);
    }

    /** Second try for a number that already had a two-step verification PIN. */
    public Result completeWithPin(String instituteId, String userId, PinRequest request) {
        return oneAtATime(instituteId, () -> completeWithPinLocked(instituteId, userId, request));
    }

    private Result completeWithPinLocked(String instituteId, String userId, PinRequest request) {
        requireMayConnect(instituteId);
        if (request == null || request.pin() == null || !PIN.matcher(request.pin().trim()).matches()) {
            throw refuse(HttpStatus.BAD_REQUEST, "The PIN has 6 digits");
        }
        OAuthConnectState session = openSession(instituteId, request.sessionId());
        Candidate candidate;
        try {
            JsonNode saved = objectMapper.readTree(encryption.decrypt(session.getPagesJsonEnc()));
            String token = encryption.decrypt(session.getUserTokenEnc());
            PhoneNumber number = meta.phoneNumber(token, saved.path("phone_number_id").asText());
            candidate = new Candidate(token, saved.path("account_id").asText(), number, number.onBusinessApp());
        } catch (JsonProcessingException e) {
            throw refuse(HttpStatus.CONFLICT, "Please connect again");
        } catch (MetaConnectException e) {
            throw metaRefused(instituteId, "number", e);
        }
        return connect(instituteId, userId, candidate, request.pin().trim(), session.getId());
    }

    /** The institute's number stops working in Vacademy; it stays the institute's at Meta. */
    public void disconnect(String instituteId) {
        oneAtATime(instituteId, () -> {
            disconnectLocked(instituteId);
            return null;
        });
    }

    private void disconnectLocked(String instituteId) {
        ConnectedWhatsAppNumber connected = requireConnected(instituteId);
        settings.removeConnectedNumber(instituteId);
        channels.release(connected.phoneNumberId(), instituteId);
        // The institute may already have removed Vacademy at Meta: that must not keep it connected here.
        unsubscribeIfLast(instituteId, connected.accessToken(), connected.accountId(), connected.phoneNumberId());
        log.info("WhatsApp connect: institute {} disconnected number {}", instituteId, connected.phoneNumberId());
    }

    /**
     * Never fails the connection. What did not work is tried again when the settings page is opened,
     * within Meta's 24 hours. The old chats do not wait for the contacts, which we do not keep.
     */
    private void askForPhoneData(String instituteId, ConnectedWhatsAppNumber connected) {
        if (!connected.onPhoneApp() || ConnectedWhatsAppNumber.SYNC_DONE.equals(connected.phoneSync())) return;
        try {
            if (Instant.parse(connected.connectedAt()).isBefore(Instant.now().minus(PHONE_DATA_LIMIT))) return;
            boolean contacts = ConnectedWhatsAppNumber.SYNC_CONTACTS_ASKED.equals(connected.phoneSync())
                    || askFor(instituteId, connected, "smb_app_state_sync");
            if (askFor(instituteId, connected, "history")) {
                settings.savePhoneSync(instituteId, ConnectedWhatsAppNumber.SYNC_DONE);
            } else if (contacts) {
                settings.savePhoneSync(instituteId, ConnectedWhatsAppNumber.SYNC_CONTACTS_ASKED);
            }
        } catch (RuntimeException e) {
            log.warn("WhatsApp connect: phone data of institute {} not noted: {}", instituteId, e.getClass().getSimpleName());
        }
    }

    private boolean askFor(String instituteId, ConnectedWhatsAppNumber connected, String type) {
        try {
            meta.requestPhoneAppData(connected.accessToken(), connected.phoneNumberId(), type);
            return true;
        } catch (MetaConnectException e) {
            log.warn("WhatsApp connect: {} of institute {} not asked for: {}", type, instituteId, e.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------ steps

    /**
     * A second click, or a second admin, must not run beside the first: the one that loses would take
     * back what the other just connected.
     */
    private <T> T oneAtATime(String instituteId, Supplier<T> attempt) {
        Optional<SimpleLock> lock = lockProvider.lock(new LockConfiguration(Instant.now(),
                "WhatsAppConnect-" + instituteId, ATTEMPT_LIMIT, Duration.ZERO));
        if (lock.isEmpty()) {
            throw refuse(HttpStatus.CONFLICT, "WhatsApp is already being connected. Please wait a minute and reload this page");
        }
        try {
            return attempt.get();
        } finally {
            lock.get().unlock();
        }
    }

    /** The account and number the customer granted. Ids from the browser are only used when the token reaches them. */
    private Candidate granted(CompleteRequest request) {
        String token = meta.exchangeCode(properties.appId(), properties.appSecret(), request.code().trim());
        Grant grant = meta.grant(properties.appId(), properties.appSecret(), token);
        if (!grant.valid() || !properties.appId().equals(grant.appId())) {
            throw refuse(HttpStatus.BAD_REQUEST, "Meta did not confirm the sign-up. Please connect again");
        }
        String accountId = pick(request.accountId(), grant.accountIds(), "WhatsApp account");
        String phoneNumberId = pick(request.phoneNumberId(), meta.phoneNumberIds(token, accountId), "phone number");
        PhoneNumber number = meta.phoneNumber(token, phoneNumberId);
        // Either one saying so is enough: registering such a number could log the phone out of WhatsApp.
        boolean onPhoneApp = request.onPhoneApp() || number.onBusinessApp();
        if (request.wantsPhoneApp() && !onPhoneApp) {
            throw refuse(HttpStatus.CONFLICT, "Meta does not show this number as used in the WhatsApp Business app. "
                    + "Please connect again, or choose to connect a new number");
        }
        return new Candidate(token, accountId, number, onPhoneApp);
    }

    private static String pick(String wanted, List<String> granted, String what) {
        String id = wanted == null ? "" : wanted.trim();
        if (!id.isEmpty()) {
            if (!META_ID.matcher(id).matches() || !granted.contains(id)) {
                throw refuse(HttpStatus.BAD_REQUEST, "Meta did not give access to this " + what + ". Please connect again");
            }
            return id;
        }
        if (granted.size() == 1) return granted.get(0);
        throw refuse(HttpStatus.BAD_REQUEST, granted.isEmpty()
                ? "No " + what + " was chosen in Meta's window. Please connect again"
                : "More than one " + what + " was shared. Please connect again and finish every step in Meta's window");
    }

    private Result connect(String instituteId, String userId, Candidate candidate, String pin, String sessionId) {
        PhoneNumber number = candidate.number();
        refuseSharedAccount(instituteId, candidate);
        WhatsAppChannelClient.Claim claim;
        try {
            if (settings.isNumberInAnotherInstitute(instituteId, number.id())) throw usedElsewhere();
            claim = channels.claim(number.id(), instituteId, number.displayNumber());
        } catch (VacademyException e) {
            throw e;
        } catch (RuntimeException e) {
            throw ourFault(instituteId, "number not claimed", e);
        }
        if (claim == WhatsAppChannelClient.Claim.IN_USE_ELSEWHERE) {
            throw usedElsewhere();
        }
        if (claim == WhatsAppChannelClient.Claim.OLD_NUMBER_ON_RECORD) {
            throw refuse(HttpStatus.CONFLICT, "This institute still has an earlier WhatsApp number on record. "
                    + "Please ask Vacademy support to remove it, then connect again");
        }
        boolean claimedNow = claim == WhatsAppChannelClient.Claim.NEW;
        boolean subscribed = false;
        try {
            meta.subscribe(candidate.accessToken(), candidate.accountId(), properties.callbackUrl(),
                    properties.verifyToken());
            subscribed = true;
            if (!candidate.onPhoneApp()) meta.register(candidate.accessToken(), number.id(), pin);
            ConnectedWhatsAppNumber connected = new ConnectedWhatsAppNumber(candidate.accessToken(),
                    properties.appId(), candidate.accountId(), number.id(), number.displayNumber(),
                    number.verifiedName(), candidate.onPhoneApp() ? "" : pin, Instant.now().toString(),
                    candidate.onPhoneApp(), "");
            settings.saveConnectedNumber(instituteId, connected);
            channels.refresh(number.id(), instituteId);
            closeSession(sessionId);
            askForPhoneData(instituteId, connected);
            log.info("WhatsApp connect: institute {} connected number {} by {}", instituteId, number.id(), userId);
            return new Result(Result.CONNECTED, null, connectionOf(connected));
        } catch (MetaConnectException e) {
            takeBack(instituteId, candidate, claimedNow, subscribed);
            if (e.getCode() == WhatsAppConnectMetaClient.PIN_MISMATCH) {
                String next = sessionId != null ? sessionId : saveSession(instituteId, userId, candidate);
                return new Result(Result.PIN_NEEDED, next, null);
            }
            throw metaRefused(instituteId, "connect", e);
        } catch (RuntimeException e) {
            takeBack(instituteId, candidate, claimedNow, subscribed);
            throw e;
        }
    }

    /**
     * Meta sends the messages of every number in an account. If one of them already works in Vacademy
     * through its institute's own Meta app, its messages would arrive twice and be answered twice.
     */
    private void refuseSharedAccount(String instituteId, Candidate candidate) {
        boolean inUse;
        try {
            List<String> others = meta.phoneNumberIds(candidate.accessToken(), candidate.accountId()).stream()
                    .filter(id -> !id.equals(candidate.number().id())).toList();
            inUse = !others.isEmpty() && channels.anyInUse(others);
        } catch (MetaConnectException e) {
            throw metaRefused(instituteId, "number list", e);
        } catch (RuntimeException e) {
            throw ourFault(instituteId, "account not checked", e);
        }
        if (inUse) {
            throw refuse(HttpStatus.CONFLICT, "Another number in this WhatsApp account already works in Vacademy. "
                    + "Please connect again and create a new WhatsApp account in Meta's window");
        }
    }

    private void takeBack(String instituteId, Candidate candidate, boolean claimedNow, boolean subscribed) {
        if (isConnectedNow(instituteId, candidate.number().id())) {
            log.warn("WhatsApp connect: number {} is connected, nothing taken back", candidate.number().id());
            return;
        }
        if (claimedNow) channels.release(candidate.number().id(), instituteId);
        if (subscribed) {
            unsubscribeIfLast(instituteId, candidate.accessToken(), candidate.accountId(), candidate.number().id());
        }
    }

    /** The settings may have been saved although the save reported an error. Unknown counts as connected. */
    private boolean isConnectedNow(String instituteId, String phoneNumberId) {
        try {
            return settings.connectedNumber(instituteId).filter(n -> phoneNumberId.equals(n.phoneNumberId())).isPresent();
        } catch (RuntimeException e) {
            return true;
        }
    }

    /**
     * Meta sends messages per account, and a second number in it can have been set up here since: the
     * account is only let go when no other number in it is in use. Unknown counts as in use.
     */
    private void unsubscribeIfLast(String instituteId, String accessToken, String accountId, String phoneNumberId) {
        try {
            List<String> others = meta.phoneNumberIds(accessToken, accountId).stream()
                    .filter(id -> !id.equals(phoneNumberId)).toList();
            if (!others.isEmpty() && channels.anyInUse(others)) {
                log.info("WhatsApp connect: account {} stays subscribed, another number in it is in use", accountId);
                return;
            }
            meta.unsubscribe(accessToken, accountId);
        } catch (RuntimeException e) {
            log.warn("WhatsApp connect: account {} of institute {} left subscribed at Meta: {}", accountId, instituteId,
                    e instanceof MetaConnectException ? e.getMessage() : e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------ PIN session

    private String saveSession(String instituteId, String userId, Candidate candidate) {
        String ids;
        try {
            ids = objectMapper.writeValueAsString(Map.of("account_id", candidate.accountId(),
                    "phone_number_id", candidate.number().id()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        OAuthConnectState session = OAuthConnectState.builder()
                .instituteId(instituteId)
                .vendor(SESSION_VENDOR)
                .initiatedBy(userId)
                .userTokenEnc(encryption.encrypt(candidate.accessToken()))
                .pagesJsonEnc(encryption.encrypt(ids))
                .sessionStatus("AUTHORIZED")
                .expiresAt(LocalDateTime.now().plusMinutes(PIN_SESSION_MINUTES))
                .build();
        return onPrimary().execute(tx -> sessions.save(session)).getId();
    }

    private OAuthConnectState openSession(String instituteId, String sessionId) {
        OAuthConnectState session = sessionId == null || sessionId.isBlank() ? null
                : onPrimary().execute(tx -> sessions.findValidById(sessionId, LocalDateTime.now()).orElse(null));
        if (session == null || !SESSION_VENDOR.equals(session.getVendor())
                || !instituteId.equals(session.getInstituteId())) {
            throw refuse(HttpStatus.CONFLICT, "This took too long. Please connect again");
        }
        return session;
    }

    private void closeSession(String sessionId) {
        if (sessionId == null) return;
        try {
            onPrimary().executeWithoutResult(tx -> sessions.deleteById(sessionId));
        } catch (RuntimeException e) {
            // Connected already; the session runs out by itself.
            log.warn("WhatsApp connect: a finished session was not deleted: {}", e.getClass().getSimpleName());
        }
    }

    /** Read-write, so a row saved a moment ago is found: read-only work goes to the replica. */
    private TransactionTemplate onPrimary() {
        return new TransactionTemplate(transactionManager);
    }

    // ------------------------------------------------------------------ helpers

    private void requireMayConnect(String instituteId) {
        if (!properties.isOnFor(instituteId)) {
            throw refuse(HttpStatus.FORBIDDEN, "Connecting WhatsApp this way is not switched on for this institute");
        }
        if (settings.hasAnyProvider(instituteId)) {
            throw refuse(HttpStatus.CONFLICT, "This institute already has WhatsApp set up");
        }
    }

    private ConnectedWhatsAppNumber requireConnected(String instituteId) {
        return settings.connectedNumber(instituteId).orElseThrow(
                () -> refuse(HttpStatus.NOT_FOUND, "No WhatsApp number is connected this way"));
    }

    private static Connection connectionOf(ConnectedWhatsAppNumber number) {
        return new Connection(number.displayNumber(), number.verifiedName(), number.connectedAt(), number.onPhoneApp());
    }

    private static VacademyException usedElsewhere() {
        return refuse(HttpStatus.CONFLICT, "This number is already used by another institute in Vacademy");
    }

    private static VacademyException metaRefused(String instituteId, String step, MetaConnectException e) {
        log.warn("WhatsApp connect: Meta refused {} for institute {}: {}", step, instituteId, e.getMessage());
        return refuse(HttpStatus.BAD_GATEWAY, e.getMessage());
    }

    private static VacademyException ourFault(String instituteId, String what, RuntimeException e) {
        log.error("WhatsApp connect: {} for institute {}: {}", what, instituteId, e.getClass().getSimpleName());
        return refuse(HttpStatus.BAD_GATEWAY, "Something went wrong on our side. Please try again in a few minutes");
    }

    private static VacademyException refuse(HttpStatus status, String message) {
        return new VacademyException(status, message);
    }
}
