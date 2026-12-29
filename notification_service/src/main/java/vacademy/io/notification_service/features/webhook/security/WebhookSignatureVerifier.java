package vacademy.io.notification_service.features.webhook.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vacademy.io.notification_service.constants.NotificationConstants;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.institute.InstituteInfoDTO;
import vacademy.io.notification_service.institute.InstituteInternalService;
import vacademy.io.notification_service.service.WhatsAppSenderAccounts;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks that an inbound WhatsApp webhook really comes from the provider.
 *
 * <ul>
 *   <li>Meta (WhatsApp Cloud API): {@code X-Hub-Signature-256 = "sha256=" + hex(HMAC-SHA256(raw body, app secret))}.
 *       The app secret is read from the institute that owns the channel
 *       ({@code WHATSAPP_SETTING.data.UTILITY_WHATSAPP.meta.app_secret}), then from the platform
 *       property {@code whatsapp.meta.app-secret} (a comma-separated list: one secret per Meta app the
 *       platform's own numbers are connected through).</li>
 *   <li>WATI and Com.bot send no signature, so a shared token is used instead: the webhook URL carries
 *       {@code ?token=...} (or the {@code X-Webhook-Token} header), compared with
 *       {@code UTILITY_WHATSAPP.wati.webhook_secret} / {@code UTILITY_WHATSAPP.combot.webhook_secret}.</li>
 * </ul>
 *
 * Rollout is staged by {@code notification.webhook-signature.mode}:
 * {@code log} only records the result, {@code enforce} (default) turns away bad or missing proof,
 * {@code off} skips the check. A channel with no secret configured is refused in {@code enforce}
 * unless {@code notification.webhook-signature.no-secret=allow}.
 * <p>
 * Every channel a body names has to pass on its own: one channel's proof says nothing about another.
 * {@code notification.webhook-signature.log-only-channels} lists channels that stay log-only in
 * {@code enforce} mode, and {@code notification.webhook-signature.url-tokens}
 * ({@code channelId:sha256,...}) gives a channel a token that is accepted in place of a signature.
 */
@Component
@Slf4j
public class WebhookSignatureVerifier {

    public static final String META_SIGNATURE_HEADER = "X-Hub-Signature-256";
    public static final String TOKEN_HEADER = "X-Webhook-Token";
    public static final String TOKEN_PARAM = "token";
    /** Stands for a part of the body that names no channel. Only a platform secret can vouch for it. */
    public static final String UNNAMED_CHANNEL = "-";
    private static final int MAX_CHANNELS = 20;
    public static final String META_CHANNEL_TYPE = "WHATSAPP_META";

    public enum Result {
        OK, BAD, MISSING, NO_SECRET;

        String label() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Mode {
        LOG, ENFORCE, OFF;

        static Mode parse(String raw) {
            if (raw == null) return LOG;
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "enforce" -> ENFORCE;
                case "off" -> OFF;
                default -> LOG;
            };
        }
    }

    /** What the owning institute has configured for one channel. */
    public record ChannelSecrets(String channelType, String metaAppSecret, String watiToken, String combotToken) {
        static final ChannelSecrets NONE = new ChannelSecrets(null, null, null, null);

        public boolean isMeta() {
            return META_CHANNEL_TYPE.equalsIgnoreCase(channelType);
        }
    }

    private static final Pattern SAFE_CHANNEL = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");

    private final ChannelToInstituteMappingRepository channelMappingRepository;
    private final InstituteInternalService instituteService;
    private final ObjectMapper objectMapper;
    private final Mode mode;
    private final boolean refuseNoSecret;
    private final List<String> platformMetaAppSecrets;
    private final List<String> metaVerifyTokens;

    /**
     * GET handshake check: {@code log} records, {@code enforce} (default) refuses, {@code off} skips.
     * Unset when the class is built by hand: the signature mode then applies.
     */
    @Value("${notification.webhook-handshake.mode:enforce}")
    private String handshakeMode;

    /** The token our own set-up screen registers webhooks with. */
    @Value("${combot.webhook.verify.token:vacademy_webhook_secret}")
    private String setupVerifyToken;

    /** Channels that are only logged in enforce mode. */
    private final Set<String> logOnlyChannels;
    /** channelId -> SHA-256 of each accepted URL token (several while a token is being replaced). */
    private final Map<String, List<byte[]>> urlTokenHashes;

    /** channelId -> secrets. Only answers that came from a real lookup are kept. */
    private final Cache<String, ChannelSecrets> secretsCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(5))
            .maximumSize(5_000)
            .build();

    @Autowired
    public WebhookSignatureVerifier(ChannelToInstituteMappingRepository channelMappingRepository,
                                    InstituteInternalService instituteService,
                                    ObjectMapper objectMapper,
                                    @Value("${notification.webhook-signature.mode:enforce}") String mode,
                                    @Value("${whatsapp.meta.app-secret:}") String platformMetaAppSecrets,
                                    @Value("${whatsapp.meta.verify-token:}") String metaVerifyToken,
                                    @Value("${notification.webhook-signature.no-secret:refuse}") String noSecretPolicy,
                                    @Value("${notification.webhook-signature.log-only-channels:}") String logOnlyChannels,
                                    @Value("${notification.webhook-signature.url-tokens:}") String urlTokens) {
        this.channelMappingRepository = channelMappingRepository;
        this.instituteService = instituteService;
        this.objectMapper = objectMapper;
        this.mode = Mode.parse(mode);
        this.platformMetaAppSecrets = splitSecrets(platformMetaAppSecrets);
        this.metaVerifyTokens = splitSecrets(metaVerifyToken);
        this.refuseNoSecret = noSecretPolicy == null
                || !"allow".equals(noSecretPolicy.trim().toLowerCase(Locale.ROOT));
        Set<String> logOnly = new LinkedHashSet<>(splitSecrets(logOnlyChannels));
        logOnly.remove(UNNAMED_CHANNEL);
        this.logOnlyChannels = Set.copyOf(logOnly);
        this.urlTokenHashes = parseUrlTokens(urlTokens);
    }

    public WebhookSignatureVerifier(ChannelToInstituteMappingRepository channelMappingRepository,
                                    InstituteInternalService instituteService,
                                    ObjectMapper objectMapper,
                                    String mode,
                                    String platformMetaAppSecrets,
                                    String metaVerifyToken) {
        this(channelMappingRepository, instituteService, objectMapper, mode, platformMetaAppSecrets,
                metaVerifyToken, "refuse", "", "");
    }

    public Mode mode() {
        return mode;
    }

    public boolean isOff() {
        return mode == Mode.OFF;
    }

    // ------------------------------------------------------------------ decisions

    /**
     * Logs one line for the channel and says whether the request may be processed. Only
     * {@code enforce} turns anything away: a bad or missing proof, and a channel with no secret
     * unless the no-secret policy is {@code allow}. Channels on the log-only list always pass.
     */
    public boolean admit(String vendor, Result result, String channelId) {
        if (mode == Mode.OFF) return true;
        boolean logOnly = mode != Mode.ENFORCE || (channelId != null && logOnlyChannels.contains(channelId));
        log.info("WEBHOOK_SIGNATURE vendor={} result={} channel={} mode={}",
                vendor, result.label(), safeChannel(channelId), logOnly ? "log" : "enforce");
        if (logOnly) return true;
        if (result == Result.NO_SECRET) return !refuseNoSecret;
        return result != Result.BAD && result != Result.MISSING;
    }

    // ------------------------------------------------------------------ Meta

    /**
     * Decides for a whole Meta-shaped request: every channel in it must be admitted, so a channel
     * that is log-only, or whose secret the sender knows, does not open the way for another one.
     */
    public boolean admitAll(byte[] rawBody, String signatureHeader, String token, Collection<String> channelIds) {
        if (mode == Mode.OFF) return true;
        List<String> channels = distinct(channelIds);
        boolean admitted = true;
        for (String channelId : channels.isEmpty() ? List.of(UNNAMED_CHANNEL) : channels) {
            boolean combot = signatureHeader == null && !secretsFor(channelId).isMeta();
            admitted &= admit(combot ? "COMBOT" : "META",
                    checkChannel(rawBody, signatureHeader, token, channelId), channelId);
        }
        return admitted;
    }

    /** One channel: a valid signature, or the channel's URL token or Com.bot token, is enough. */
    Result checkChannel(byte[] rawBody, String signatureHeader, String token, String channelId) {
        if (urlTokenMatches(token, channelId)) return Result.OK;
        Result meta = checkMeta(rawBody, signatureHeader, channelId);
        if (meta == Result.OK) return Result.OK;
        Result combot = checkCombotToken(token, channelId);
        if (combot != Result.NO_SECRET) return combot;
        if (meta == Result.NO_SECRET && urlTokenHashes.containsKey(channelId)) {
            return token == null || token.isBlank() ? Result.MISSING : Result.BAD;
        }
        return meta;
    }

    /** Constant-time comparison of the token's SHA-256 with the ones configured for the channel. */
    boolean urlTokenMatches(String token, String channelId) {
        List<byte[]> accepted = channelId == null ? null : urlTokenHashes.get(channelId);
        if (accepted == null || token == null || token.isBlank()) return false;
        byte[] given = sha256(token.trim());
        boolean match = false;
        for (byte[] hash : accepted) {
            match |= MessageDigest.isEqual(hash, given);
        }
        return match;
    }

    /** Meta signature check against the channel's own secret, then the platform secrets. */
    public Result checkMeta(byte[] rawBody, String signatureHeader, String channelId) {
        List<String> secrets = new ArrayList<>();
        String own = secretsFor(channelId).metaAppSecret();
        if (own != null) secrets.add(own);
        secrets.addAll(platformMetaAppSecrets);
        return metaResult(rawBody, signatureHeader, secrets);
    }

    /** Pure Meta signature check. */
    public static Result metaResult(byte[] rawBody, String signatureHeader, Collection<String> appSecrets) {
        List<String> secrets = appSecrets == null ? List.of()
                : appSecrets.stream().filter(s -> s != null && !s.isBlank()).distinct().toList();
        if (secrets.isEmpty()) return Result.NO_SECRET;
        if (signatureHeader == null || signatureHeader.isBlank()) return Result.MISSING;
        String header = signatureHeader.trim();
        if (!header.regionMatches(true, 0, "sha256=", 0, 7)) return Result.BAD;
        byte[] given;
        try {
            given = HexFormat.of().parseHex(header.substring(7).toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Result.BAD;
        }
        byte[] body = rawBody == null ? new byte[0] : rawBody;
        boolean match = false;
        for (String secret : secrets) {
            // Keep comparing every secret so timing does not reveal which one matched.
            match |= MessageDigest.isEqual(hmacSha256(secret, body), given);
        }
        return match ? Result.OK : Result.BAD;
    }

    /**
     * A provider's GET handshake: the token must equal one of {@code whatsapp.meta.verify-token}
     * (a comma-separated list) or the token our set-up screen registers with. NO_SECRET when none
     * is configured.
     */
    public Result checkMetaVerifyToken(String providedToken) {
        List<String> accepted = new ArrayList<>(metaVerifyTokens);
        String setup = trimToNull(setupVerifyToken);
        if (setup != null) accepted.add(setup);
        if (accepted.isEmpty()) return Result.NO_SECRET;
        if (providedToken == null || providedToken.isBlank()) return Result.MISSING;
        byte[] given = providedToken.trim().getBytes(StandardCharsets.UTF_8);
        boolean match = false;
        for (String token : accepted) {
            match |= MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), given);
        }
        return match ? Result.OK : Result.BAD;
    }

    /** Whether a GET handshake may be answered. Logs one line for each one that fails the check. */
    public boolean admitHandshake(String route, String providedToken) {
        Mode handshake = handshakeMode == null ? mode : Mode.parse(handshakeMode);
        if (handshake == Mode.OFF) return true;
        Result result = checkMetaVerifyToken(providedToken);
        if (result == Result.OK || result == Result.NO_SECRET) return true;
        boolean enforce = handshake == Mode.ENFORCE;
        log.warn("{}: route={} reason={}_token",
                enforce ? "WEBHOOK_HANDSHAKE_REFUSED" : "WEBHOOK_HANDSHAKE_WOULD_REFUSE", route, result.label());
        return !enforce;
    }

    // ------------------------------------------------------------------ WATI / Com.bot tokens

    public Result checkWatiToken(String providedToken, String channelId) {
        if (urlTokenMatches(providedToken, channelId)) return Result.OK;
        String token = secretsFor(channelId).watiToken();
        if (token == null && channelId != null && urlTokenHashes.containsKey(channelId)) {
            return providedToken == null || providedToken.isBlank() ? Result.MISSING : Result.BAD;
        }
        return tokenResult(providedToken, token == null ? List.of() : List.of(token));
    }

    /** Com.bot token check; a Meta channel is not held to it. */
    public Result checkCombotToken(String providedToken, String channelId) {
        ChannelSecrets s = secretsFor(channelId);
        return tokenResult(providedToken, s.isMeta() || s.combotToken() == null ? List.of() : List.of(s.combotToken()));
    }

    /** Pure shared-token check: every configured token must be presented (one value may match all). */
    public static Result tokenResult(String providedToken, Collection<String> expectedTokens) {
        List<String> expected = expectedTokens == null ? List.of()
                : expectedTokens.stream().filter(s -> s != null && !s.isBlank()).distinct().toList();
        if (expected.isEmpty()) return Result.NO_SECRET;
        if (providedToken == null || providedToken.isBlank()) return Result.MISSING;
        byte[] given = providedToken.trim().getBytes(StandardCharsets.UTF_8);
        boolean all = true;
        for (String token : expected) {
            all &= MessageDigest.isEqual(token.trim().getBytes(StandardCharsets.UTF_8), given);
        }
        return all ? Result.OK : Result.BAD;
    }

    // ------------------------------------------------------------------ secrets lookup

    /** Secrets configured for a channel; NONE when unknown. Never throws. */
    public ChannelSecrets secretsFor(String channelId) {
        if (channelId == null || channelId.isBlank() || UNNAMED_CHANNEL.equals(channelId)) return ChannelSecrets.NONE;
        ChannelSecrets cached = secretsCache.getIfPresent(channelId);
        if (cached != null) return cached;
        try {
            Optional<ChannelToInstituteMapping> mapping = channelMappingRepository.findById(channelId);
            if (mapping.isEmpty() || mapping.get().getInstituteId() == null) {
                secretsCache.put(channelId, ChannelSecrets.NONE);
                return ChannelSecrets.NONE;
            }
            String channelType = mapping.get().getChannelType();
            InstituteInfoDTO institute = instituteService.getInstituteByInstituteIdCached(mapping.get().getInstituteId());
            if (institute == null) {
                // Could be a passing failure: do not remember it.
                return new ChannelSecrets(channelType, null, null, null);
            }
            ChannelSecrets secrets = fromSettings(channelType, institute.getSetting(), channelId);
            secretsCache.put(channelId, secrets);
            return secrets;
        } catch (Exception e) {
            log.warn("Webhook secrets lookup failed for channel {}: {}", safeChannel(channelId), e.getClass().getSimpleName());
            return ChannelSecrets.NONE;
        }
    }

    ChannelSecrets fromSettings(String channelType, String settingJson) throws Exception {
        return fromSettings(channelType, settingJson, null);
    }

    /**
     * The secrets of the institute's WhatsApp settings. A channel that is one of its further
     * numbers ({@link WhatsAppSenderAccounts}) is checked against that number's own secret:
     * a second Meta app signs with its own app secret.
     */
    ChannelSecrets fromSettings(String channelType, String settingJson, String channelId) throws Exception {
        if (settingJson == null || settingJson.isBlank()) {
            return new ChannelSecrets(channelType, null, null, null);
        }
        JsonNode whatsapp = WhatsAppSenderAccounts.utilityNode(objectMapper.readTree(settingJson));
        JsonNode meta = whatsapp.path("meta");
        JsonNode wati = whatsapp.path("wati");
        JsonNode combot = whatsapp.path("combot");
        Optional<WhatsAppSenderAccounts.Account> number = WhatsAppSenderAccounts.byChannelId(whatsapp, channelId)
                .filter(a -> !a.primary());
        if (number.isPresent()) {
            switch (number.get().provider()) {
                case "META" -> meta = number.get().node();
                case "WATI" -> wati = number.get().node();
                case "COMBOT" -> combot = number.get().node();
                default -> { }
            }
        }
        return new ChannelSecrets(channelType,
                text(meta, "app_secret", "appSecret"),
                text(wati, "webhook_secret", "webhookSecret"),
                text(combot, "webhook_secret", "webhookSecret"));
    }

    public void evict(String channelId) {
        if (channelId != null) secretsCache.invalidate(channelId);
    }

    // ------------------------------------------------------------------ helpers

    /**
     * The phone_number_id of every change in a Meta-shaped body. Com.bot nests one more "value" and
     * the handlers may read either, so both count. A change that names no channel, a body with no
     * changes, or more channels than any real body has, adds {@link #UNNAMED_CHANNEL}.
     */
    public static List<String> phoneNumberIds(JsonNode root) {
        Set<String> ids = new LinkedHashSet<>();
        if (root != null) {
            for (JsonNode entry : root.path("entry")) {
                for (JsonNode change : entry.path("changes")) {
                    JsonNode value = change.path("value");
                    String outer = value.path("metadata").path("phone_number_id").asText("");
                    String inner = value.path("value").path("metadata").path("phone_number_id").asText("");
                    if (!outer.isBlank()) ids.add(outer);
                    if (!inner.isBlank()) ids.add(inner);
                    if ((outer.isBlank() && inner.isBlank())
                            || (value.path("value").isObject() && inner.isBlank())) ids.add(UNNAMED_CHANNEL);
                    if (ids.size() > MAX_CHANNELS) {
                        ids.add(UNNAMED_CHANNEL);
                        return new ArrayList<>(ids);
                    }
                }
            }
        }
        if (ids.isEmpty()) ids.add(UNNAMED_CHANNEL);
        return new ArrayList<>(ids);
    }

    /** {@code channelId:sha256hex,...}. An entry that does not parse is skipped, without its value in the log. */
    static Map<String, List<byte[]>> parseUrlTokens(String raw) {
        Map<String, List<byte[]>> out = new HashMap<>();
        for (String entry : splitSecrets(raw)) {
            int colon = entry.lastIndexOf(':');
            String channel = colon < 1 ? "" : entry.substring(0, colon).trim();
            String hash = entry.substring(colon + 1).trim().toLowerCase(Locale.ROOT);
            if (channel.isEmpty() || UNNAMED_CHANNEL.equals(channel) || !hash.matches("[0-9a-f]{64}")) {
                log.warn("Skipped an entry of notification.webhook-signature.url-tokens: expected channelId:sha256");
                continue;
            }
            out.computeIfAbsent(channel, c -> new ArrayList<>()).add(HexFormat.of().parseHex(hash));
        }
        return out;
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    static byte[] hmacSha256(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.trim().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(body);
        } catch (Exception e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    static String safeChannel(String channelId) {
        if (channelId == null || channelId.isBlank()) return "-";
        return SAFE_CHANNEL.matcher(channelId).matches() ? channelId : "invalid";
    }

    private static List<String> distinct(Collection<String> values) {
        if (values == null) return List.of();
        return values.stream().filter(v -> v != null && !v.isBlank()).distinct().toList();
    }

    private static String text(JsonNode node, String key, String altKey) {
        String v = node.path(key).asText(null);
        if (v == null || v.isBlank()) v = node.path(altKey).asText(null);
        return trimToNull(v);
    }

    static List<String> splitSecrets(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String v = trimToNull(part);
            if (v != null && !out.contains(v)) out.add(v);
        }
        return List.copyOf(out);
    }

    private static String trimToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
