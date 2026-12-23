package vacademy.io.common.auth.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.common.auth.constants.AuthConstant;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.core.i18n.LocaleRegistry;
import vacademy.io.common.logging.SentrySensitiveDataScrubber;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

@Component
public class JwtService implements InitializingBean {

    public static final String SECRET_KEY_ENV = "JWT_SECRET_KEY";

    /**
     * Claim carried by tokens from a learner portal sign-in. The concurrent session limit
     * applies to these even when the user is also staff of the institute.
     */
    public static final String PORTAL_CLAIM = "portal";
    public static final String LEARNER_PORTAL = "LEARNER";

    // SHA-256 (hex) of the platform signing key used before the rotation. The key itself is
    // not in the code: only this digest, so a configured key can be recognised as the old one.
    static final String LEGACY_KEY_SHA256 = "f427300fbad3130cc5b6fcd1325b3da830b543bc7b2a43a731fd4b8b7e6887e8";

    // Optional second key that is accepted for verification only, never for signing. Unset
    // (the default) means one key, exactly as before. Used to change JWT_SECRET_KEY without
    // signing anyone out: tokens signed with the other key keep verifying while it is set.
    public static final String PREVIOUS_SECRET_KEY_ENV = "JWT_SECRET_KEY_PREVIOUS";

    /**
     * Whether tokens that verify only with the old (pre-rotation) key are still accepted.
     * Default true: today's behaviour. Each use logs JWT_LEGACY_KEY_ACCEPTED so the remaining
     * sessions can be counted before it is turned off. Env: SECURITY_JWT_ACCEPT_LEGACY_KEY.
     */
    public static final String ACCEPT_LEGACY_KEY_PROPERTY = "security.jwt.accept-legacy-key";

    /**
     * What to do with a token that verifies only with the old (pre-rotation) key:
     * accept (accepted, no per-use line), log (accepted, JWT_LEGACY_KEY_ACCEPTED per use: the
     * default) or refuse (rejected like a bad signature, JWT_LEGACY_KEY_REFUSED per use; the
     * apps then get 403 TOKEN_INVALID and renew their session with the refresh token, which
     * is looked up in the database and does not depend on the signing key). Blank = follow
     * security.jwt.accept-legacy-key (true = log, false = refuse). Env:
     * SECURITY_JWT_LEGACY_KEY_MODE. Read at startup.
     */
    public static final String LEGACY_KEY_MODE_PROPERTY = "security.jwt.legacy-key-mode";

    public enum LegacyKeyMode {
        ACCEPT, LOG, REFUSE;

        /** Parses accept|log|refuse (any case); blank or unknown falls back to the boolean setting. */
        static LegacyKeyMode resolve(String mode, boolean acceptLegacyFallback) {
            String value = mode == null ? "" : mode.trim().toLowerCase(java.util.Locale.ROOT);
            switch (value) {
                case "accept":
                    return ACCEPT;
                case "log":
                    return LOG;
                case "refuse":
                case "enforce":
                    return REFUSE;
                default:
                    if (!value.isEmpty()) {
                        LoggerFactory.getLogger(JwtService.class).warn(
                                "{}={} is not one of accept|log|refuse; using {}={}.", LEGACY_KEY_MODE_PROPERTY,
                                value, ACCEPT_LEGACY_KEY_PROPERTY, acceptLegacyFallback);
                    }
                    return acceptLegacyFallback ? LOG : REFUSE;
            }
        }
    }

    /**
     * What to do with a token that verifies but is not written exactly as it was issued
     * ({@link TokenText#isExact}; the parser also reads other spellings of one token, such as
     * whitespace around a part or padding after the last one): log (accepted as before,
     * TOKEN_TEXT_NOT_EXACT written on use: the default) or enforce (not a valid token: rejected
     * with MalformedJwtException, as a text that is not a JWT is, so every caller answers as it
     * does for one). Only enforce (any case) enforces; blank and any other value are log. A
     * token that does not verify, or that has run out, is not looked at. Env:
     * SECURITY_JWT_TOKEN_TEXT_MODE. Read at startup; the mode in force is written to the log
     * then. The TOKEN_TEXT_NOT_EXACT line is written at most once per user in five minutes: the
     * lines show whether such tokens are in use, not how often.
     */
    public static final String TOKEN_TEXT_MODE_PROPERTY = "security.jwt.token-text.mode";

    /** First word of the line written for a verified token whose text is not exact. */
    public static final String TOKEN_TEXT_NOT_EXACT = "TOKEN_TEXT_NOT_EXACT";

    public enum TokenTextMode {
        LOG, ENFORCE;

        /** enforce (any case, trimmed) is ENFORCE; null, blank, log and any other value are LOG. */
        static TokenTextMode resolve(String mode) {
            String value = mode == null ? "" : mode.trim().toLowerCase(java.util.Locale.ROOT);
            if ("enforce".equals(value)) {
                return ENFORCE;
            }
            if (!value.isEmpty() && !"log".equals(value)) {
                LoggerFactory.getLogger(JwtService.class).warn("{}={} is not one of log|enforce; using log.",
                        TOKEN_TEXT_MODE_PROPERTY, value);
            }
            return LOG;
        }
    }

    /**
     * What to do with a token that verifies but is not an access token ({@link #isAccessToken}),
     * such as a refresh token, where a request is to be made in the name of its holder: log
     * (accepted, TOKEN_KIND_NOT_ACCESS written on use: the default) or enforce (nobody is signed
     * in with it; the request is answered as one with a token that is not valid). Only enforce
     * (any case) enforces; blank and any other value are log. Asked by the two sign-in filters
     * ({@link #signsIn}) and by the streams that take a token in the query string
     * ({@link #parseSignInClaims}). A token that does not verify, or that has run out, is not
     * looked at. Env: SECURITY_JWT_TOKEN_KIND_MODE. Read at startup; the mode in force is written
     * to the log then. The TOKEN_KIND_NOT_ACCESS line is written at most once per user in an
     * hour: the lines show who sends such tokens, not how often.
     */
    public static final String TOKEN_KIND_MODE_PROPERTY = "security.jwt.token-kind.mode";

    /** First word of the line written for a verified token that is not an access token. */
    public static final String TOKEN_KIND_NOT_ACCESS = "TOKEN_KIND_NOT_ACCESS";

    public enum TokenKindMode {
        LOG, ENFORCE;

        /** enforce (any case, trimmed) is ENFORCE; null, blank, log and any other value are LOG. */
        static TokenKindMode resolve(String mode) {
            String value = mode == null ? "" : mode.trim().toLowerCase(java.util.Locale.ROOT);
            if ("enforce".equals(value)) {
                return ENFORCE;
            }
            if (!value.isEmpty() && !"log".equals(value)) {
                LoggerFactory.getLogger(JwtService.class).warn("{}={} is not one of log|enforce; using log.",
                        TOKEN_KIND_MODE_PROPERTY, value);
            }
            return LOG;
        }
    }

    /**
     * Local development only: start without JWT_SECRET_KEY, signing with a random key made for
     * this process. Default false: a service without JWT_SECRET_KEY refuses to start.
     * Env: SECURITY_JWT_ALLOW_EPHEMERAL_KEY.
     */
    public static final String ALLOW_EPHEMERAL_KEY_PROPERTY = "security.jwt.allow-ephemeral-key";

    // Whether JWT_SECRET_KEY was set when the class loaded.
    static final boolean secretKeyConfigured = isSet(System.getenv(SECRET_KEY_ENV));

    // Read once at class load. Also read directly by LiveActivityStreamTokenService, so it
    // follows the same key. Other token code signs with signingKey() and verifies with
    // parseSignedClaims(). When JWT_SECRET_KEY is unset this is a random key for this process
    // only; the startup check then stops the service unless the development flag is on.
    public static final String secretKey = resolveSecretKey(System.getenv(SECRET_KEY_ENV));

    // null when JWT_SECRET_KEY_PREVIOUS is unset, blank, or the same as the signing key.
    static final String previousSecretKey =
            resolvePreviousSecretKey(System.getenv(PREVIOUS_SECRET_KEY_ENV), secretKey);

    static final boolean previousKeyIsLegacy = previousSecretKey != null && isLegacyKey(previousSecretKey);

    // Set from configuration when the bean starts; the defaults keep today's behaviour.
    static volatile boolean acceptLegacyKey = true;
    static volatile LegacyKeyMode legacyKeyMode = LegacyKeyMode.LOG;
    static volatile String serviceName = "unknown";
    // LOG until the bean has started, and for code that calls the static methods without one.
    static volatile TokenTextMode tokenTextMode = TokenTextMode.LOG;
    static volatile TokenKindMode tokenKindMode = TokenKindMode.LOG;

    @Value("${" + ACCEPT_LEGACY_KEY_PROPERTY + ":true}")
    private boolean acceptLegacyKeySetting = true;

    @Value("${" + LEGACY_KEY_MODE_PROPERTY + ":}")
    private String legacyKeyModeSetting = "";

    @Value("${" + TOKEN_TEXT_MODE_PROPERTY + ":log}")
    private String tokenTextModeSetting = "log";

    @Value("${" + TOKEN_KIND_MODE_PROPERTY + ":log}")
    private String tokenKindModeSetting = "log";

    @Value("${" + ALLOW_EPHEMERAL_KEY_PROPERTY + ":false}")
    private boolean allowEphemeralKeySetting;

    @Value("${spring.application.name:unknown}")
    private String applicationName = "unknown";

    // One INFO line per user per hour when a token verifies only with the previous key, so
    // the remaining sessions on it can be counted before that key is removed.
    private static final long PREVIOUS_KEY_LOG_INTERVAL_MS = 60 * 60 * 1000L;
    private static final int PREVIOUS_KEY_LOG_MAX_ENTRIES = 50_000;
    private static final Map<String, Long> previousKeyLoggedAt = new ConcurrentHashMap<>();

    // JWT_LEGACY_KEY_ACCEPTED is logged on use, at most once per user per five minutes, so a
    // single open browser tab does not write a line for every request.
    private static final long LEGACY_KEY_LOG_INTERVAL_MS = 5 * 60 * 1000L;
    static final Map<String, Long> legacyKeyLoggedAt = new ConcurrentHashMap<>();
    private static final Map<String, Long> legacyKeyRefusedLoggedAt = new ConcurrentHashMap<>();

    // TOKEN_TEXT_NOT_EXACT is written on use, at most once per user per five minutes: one
    // request reads its token several times, and a client sends the same text with every request.
    // The user only keys this map and is not written. Not private: tests start from an empty map.
    private static final long TOKEN_TEXT_LOG_INTERVAL_MS = 5 * 60 * 1000L;
    static final Map<String, Long> tokenTextLoggedAt = new ConcurrentHashMap<>();

    // TOKEN_KIND_NOT_ACCESS is written on use, at most once per user per hour. Not private: tests
    // start from an empty map.
    private static final long TOKEN_KIND_LOG_INTERVAL_MS = 60 * 60 * 1000L;
    static final Map<String, Long> tokenKindLoggedAt = new ConcurrentHashMap<>();

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);

    @Override
    public void afterPropertiesSet() {
        serviceName = applicationName == null || applicationName.isBlank() ? "unknown" : applicationName.trim();
        legacyKeyMode = LegacyKeyMode.resolve(legacyKeyModeSetting, acceptLegacyKeySetting);
        acceptLegacyKey = legacyKeyMode != LegacyKeyMode.REFUSE;
        tokenTextMode = TokenTextMode.resolve(tokenTextModeSetting);
        tokenKindMode = TokenKindMode.resolve(tokenKindModeSetting);
        checkSigningKeyAtStartup(secretKeyConfigured, allowEphemeralKeySetting, secretKey, previousKeyIsLegacy,
                acceptLegacyKey, serviceName);
        if (previousKeyIsLegacy) {
            log.info("Old-key tokens: {}={} on service={}.", LEGACY_KEY_MODE_PROPERTY,
                    legacyKeyMode.name().toLowerCase(java.util.Locale.ROOT), serviceName);
        }
        log.info("Token text: {}={} on service={}.", TOKEN_TEXT_MODE_PROPERTY,
                tokenTextMode.name().toLowerCase(java.util.Locale.ROOT), serviceName);
        log.info("Token kind: {}={} on service={}.", TOKEN_KIND_MODE_PROPERTY,
                tokenKindMode.name().toLowerCase(java.util.Locale.ROOT), serviceName);
    }

    /**
     * Startup check. Throws (the service does not start) when JWT_SECRET_KEY is unset and the
     * development flag is off. Logs SIGNING_KEY_DEFAULT_IN_USE when the configured key is the
     * old public one. Never logs a key.
     */
    static void checkSigningKeyAtStartup(boolean configured, boolean allowEphemeral, String currentKey,
                                         boolean previousIsLegacy, boolean acceptLegacy, String service) {
        Logger log = LoggerFactory.getLogger(JwtService.class);
        if (!configured) {
            if (!allowEphemeral) {
                String message = SECRET_KEY_ENV + " is not set for service " + service + ". Set it to the platform "
                        + "signing key (the same value on every service and ai_service). For local development "
                        + "only, SECURITY_JWT_ALLOW_EPHEMERAL_KEY=true starts with a random key for this process.";
                log.error(message);
                throw new IllegalStateException(message);
            }
            log.warn("{} is not set; {} is on, so service={} signs with a random key made for this process. "
                    + "Tokens from other services will not verify here.", SECRET_KEY_ENV, ALLOW_EPHEMERAL_KEY_PROPERTY,
                    service);
        } else if (isLegacyKey(currentKey)) {
            log.error("SIGNING_KEY_DEFAULT_IN_USE service={} ({} is the old public key; set a new one on every "
                    + "service together).", service, SECRET_KEY_ENV);
        }
        if (previousIsLegacy) {
            log.warn("{} is the old public key; tokens signed with it are {} on service={} ({}={}).",
                    PREVIOUS_SECRET_KEY_ENV, acceptLegacy ? "accepted" : "refused", service,
                    ACCEPT_LEGACY_KEY_PROPERTY, acceptLegacy);
        }
    }

    public String extractUsername(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }


    public String generateRefreshToken(Map<String, Object> extraClaims, User userDetails, java.time.Duration lifetime) {
        return Jwts
                .builder()
                .setClaims(extraClaims)
                .setSubject(userDetails.getUsername())
                .setIssuedAt(new Date(System.currentTimeMillis()))
                .setExpiration(new Date(System.currentTimeMillis() + lifetime.toMillis()))
                .signWith(getSignInKey(), SignatureAlgorithm.HS256)
                .compact();
    }

    public long getExpirationTime() {
        return AuthConstant.jwtTokenExpiryInMillis;
    }

    /**
     * Upper limit for new access tokens, in milliseconds; auth_service sets it. Applied only to a
     * token that names its login, because only that login is sure to be able to renew it.
     */
    private static volatile java.util.function.LongSupplier accessLimit = () -> Long.MAX_VALUE;

    public static void limitAccessTokens(java.util.function.LongSupplier limitMillis) {
        accessLimit = limitMillis;
    }

    /** Whether the client being answered gets short access tokens, and so renews them often. */
    static boolean accessIsLimited() {
        return accessLimit.getAsLong() < AuthConstant.jwtTokenExpiryInMillis;
    }

    private String buildAccessToken(Map<String, Object> extraClaims, User userDetails, long expiration, String loginKey) {
        if (loginKey == null) {
            return buildToken(extraClaims, userDetails, expiration);
        }
        extraClaims.put(vacademy.io.common.auth.util.LoginCutoff.LOGIN_CLAIM, loginKey);
        return buildToken(extraClaims, userDetails, Math.min(expiration, accessLimit.getAsLong()));
    }

    private String buildToken(
            Map<String, Object> extraClaims,
            User userDetails,
            long expiration
    ) {
        return Jwts
                .builder()
                .setClaims(extraClaims)
                .setSubject(userDetails.getUsername())
                .setIssuedAt(new Date(System.currentTimeMillis()))
                .setExpiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(getSignInKey(), SignatureAlgorithm.HS256)
                .compact();
    }

    public boolean isTokenValid(String token, UserDetails userDetails) {
        final String username = extractUsername(token);
        return (username.equals(userDetails.getUsername()));
    }

    public boolean isTokenExpired(String token) {
        return extractExpiration(token).before(new Date());
    }

    private Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    private Claims extractAllClaims(String token) {
        return parseSignedClaims(token);
    }

    private Key getSignInKey() {
        return signingKey();
    }

    /** The key every platform token is signed with (JWT_SECRET_KEY). */
    public static Key signingKey() {
        return keyFor(secretKey);
    }

    /**
     * Verifies a platform-signed token and returns its claims. Accepts the signing key and,
     * when JWT_SECRET_KEY_PREVIOUS is set, that key too. Throws what the jjwt parser throws
     * (ExpiredJwtException, SignatureException, MalformedJwtException, ...). A token that
     * verifies in another spelling than the issued one is logged or rejected as malformed, see
     * {@link #TOKEN_TEXT_MODE_PROPERTY}.
     */
    public static Claims parseSignedClaims(String token) {
        return parseSignedClaims(token, secretKey, previousSecretKey);
    }

    /**
     * As {@link #parseSignedClaims(String)}, for a token that has to show who makes the request.
     * One that does not sign its holder in ({@link #signsIn}) is rejected with
     * MalformedJwtException, as a text that is not a JWT is, so every caller answers as it does
     * for one.
     */
    public static Claims parseSignInClaims(String token) {
        Claims claims = parseSignedClaims(token);
        if (!signsIn(claims)) {
            throw new MalformedJwtException("JWT is not an access token.");
        }
        return claims;
    }

    /**
     * Whether a request may be made in the name of the user these verified claims belong to. With
     * an access token it always may. Any other token writes TOKEN_KIND_NOT_ACCESS and is accepted
     * or not by {@link #TOKEN_KIND_MODE_PROPERTY}. Reads the claims only: no lookup, no call.
     */
    public static boolean signsIn(Claims claims) {
        if (isAccessToken(claims)) {
            return true;
        }
        boolean enforce = tokenKindMode == TokenKindMode.ENFORCE;
        noteTokenKindNotAccess(claims, enforce);
        return !enforce;
    }

    /**
     * Whether these verified claims are those of an access token, the token a request signs in
     * with: they hold {@code authorities}, the roles of the account by institute, as a JSON
     * object. Every access token is issued with it; for an account without a role the object is
     * empty. A refresh token and a sign-up token are issued without it.
     */
    public static boolean isAccessToken(Claims claims) {
        return claims.get("authorities") instanceof Map<?, ?>;
    }

    static Claims parseSignedClaims(String token, String currentKey, String previousKey) {
        return parseSignedClaims(token, currentKey, previousKey,
                previousKey != null && (previousKey == previousSecretKey ? previousKeyIsLegacy : isLegacyKey(previousKey)),
                legacyKeyMode);
    }

    static Claims parseSignedClaims(String token, String currentKey, String previousKey,
                                    boolean previousIsLegacy, boolean acceptLegacy) {
        return parseSignedClaims(token, currentKey, previousKey, previousIsLegacy,
                acceptLegacy ? LegacyKeyMode.LOG : LegacyKeyMode.REFUSE);
    }

    static Claims parseSignedClaims(String token, String currentKey, String previousKey,
                                    boolean previousIsLegacy, LegacyKeyMode mode) {
        return parseSignedClaims(token, currentKey, previousKey, previousIsLegacy, mode, tokenTextMode);
    }

    /**
     * Every other form ends here. Once the token has verified, its text is compared with the
     * way a token is issued ({@link TokenText#isExact}). Another spelling writes
     * TOKEN_TEXT_NOT_EXACT and, when textMode is ENFORCE, is rejected with
     * MalformedJwtException. A token that does not verify, or that has run out, throws before
     * that as it always did and writes nothing here.
     */
    static Claims parseSignedClaims(String token, String currentKey, String previousKey,
                                    boolean previousIsLegacy, LegacyKeyMode mode, TokenTextMode textMode) {
        Claims claims = verifySignedClaims(token, currentKey, previousKey, previousIsLegacy, mode);
        if (!TokenText.isExact(token)) {
            boolean enforce = textMode == TokenTextMode.ENFORCE;
            noteTokenTextNotExact(claims, enforce);
            if (enforce) {
                throw new MalformedJwtException("JWT text is not written the way a token is issued.");
            }
        }
        return claims;
    }

    /**
     * previousIsLegacy: the previous key is the old public key. Then a token that verifies only
     * with it is accepted in modes accept and log (log writes JWT_LEGACY_KEY_ACCEPTED) and
     * rejected as a bad signature in mode refuse (logged as JWT_LEGACY_KEY_REFUSED).
     */
    private static Claims verifySignedClaims(String token, String currentKey, String previousKey,
                                             boolean previousIsLegacy, LegacyKeyMode mode) {
        try {
            return parseWith(token, currentKey);
        } catch (SignatureException signedWithAnotherKey) {
            if (previousKey == null) {
                throw signedWithAnotherKey;
            }
            if (previousIsLegacy && mode == LegacyKeyMode.REFUSE) {
                Claims refused;
                try {
                    refused = parseWith(token, previousKey);
                } catch (RuntimeException notLegacyOrExpired) {
                    throw signedWithAnotherKey;
                }
                if (dueForLog(legacyKeyRefusedLoggedAt, userIdOf(refused), LEGACY_KEY_LOG_INTERVAL_MS)) {
                    LoggerFactory.getLogger(JwtService.class).info(
                            "JWT_LEGACY_KEY_REFUSED user={} service={} kind={} exp={}",
                            userIdOf(refused), serviceName, tokenKind(refused), expiryDay(refused));
                }
                throw signedWithAnotherKey;
            }
            Claims claims;
            try {
                claims = parseWith(token, previousKey);
            } catch (SignatureException alsoNotPrevious) {
                throw signedWithAnotherKey;
            }
            if (previousIsLegacy) {
                if (mode == LegacyKeyMode.LOG) {
                    noteLegacyKeyUse(claims);
                }
            } else {
                notePreviousKeyUse(claims);
            }
            return claims;
        }
    }

    private static Claims parseWith(String token, String key) {
        return Jwts.parserBuilder().setSigningKey(keyFor(key)).build().parseClaimsJws(token).getBody();
    }

    private static Key keyFor(String key) {
        return Keys.hmacShaKeyFor(Decoders.BASE64.decode(key));
    }

    private static String userIdOf(Claims claims) {
        Object user = claims.get("user");
        return user == null ? "-" : user.toString();
    }

    private static void notePreviousKeyUse(Claims claims) {
        String userId = userIdOf(claims);
        if (!dueForLog(previousKeyLoggedAt, userId, PREVIOUS_KEY_LOG_INTERVAL_MS)) {
            return;
        }
        LoggerFactory.getLogger(JwtService.class)
                .info("Token verified with {} (user={})", PREVIOUS_SECRET_KEY_ENV, userId);
    }

    private static void noteLegacyKeyUse(Claims claims) {
        String userId = userIdOf(claims);
        if (!dueForLog(legacyKeyLoggedAt, userId, LEGACY_KEY_LOG_INTERVAL_MS)) {
            return;
        }
        LoggerFactory.getLogger(JwtService.class)
                .info("JWT_LEGACY_KEY_ACCEPTED user={} service={} kind={} exp={}", userId, serviceName,
                        tokenKind(claims), expiryDay(claims));
    }

    /**
     * Writes TOKEN_TEXT_NOT_EXACT with the service, the mode and the request path. Nothing of
     * the token is written: the user it names only spaces the lines out.
     */
    private static void noteTokenTextNotExact(Claims claims, boolean enforce) {
        if (!dueForLog(tokenTextLoggedAt, userIdOf(claims), TOKEN_TEXT_LOG_INTERVAL_MS)) {
            return;
        }
        LoggerFactory.getLogger(JwtService.class).warn("{} service={} mode={} path={}", TOKEN_TEXT_NOT_EXACT,
                serviceName, enforce ? "enforce" : "log", requestPath());
    }

    /**
     * Writes TOKEN_KIND_NOT_ACCESS with the service, the kind, the id of the user the token names
     * and the mode. Nothing else of the token is written.
     */
    private static void noteTokenKindNotAccess(Claims claims, boolean enforce) {
        String userId = loggable(userIdOf(claims), MAX_LOGGED_ID_LENGTH);
        // A page sends several requests at once: the lock lets one of them write the line.
        synchronized (tokenKindLoggedAt) {
            if (!dueForLog(tokenKindLoggedAt, userId, TOKEN_KIND_LOG_INTERVAL_MS)) {
                return;
            }
        }
        LoggerFactory.getLogger(JwtService.class).warn("{} service={} kind={} user={} mode={}", TOKEN_KIND_NOT_ACCESS,
                serviceName, tokenKind(claims), userId, enforce ? "enforce" : "log");
    }

    private static final int MAX_LOGGED_PATH_LENGTH = 150;
    private static final int MAX_LOGGED_ID_LENGTH = 64;

    /**
     * The path of the request being answered, as the request log writes it and without the
     * query string; "-" when no request is bound to this thread.
     */
    private static String requestPath() {
        try {
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
                String path = SentrySensitiveDataScrubber.redactPathToken(attributes.getRequest().getRequestURI());
                if (path != null && !path.isEmpty()) {
                    return loggablePath(path);
                }
            }
        } catch (RuntimeException e) {
            // The line is written without the path.
        }
        return "-";
    }

    /** One line, bounded, visible ASCII only: the value comes from the request. */
    static String loggablePath(String path) {
        return loggable(path, MAX_LOGGED_PATH_LENGTH);
    }

    private static String loggable(String value, int maxLength) {
        int length = Math.min(value.length(), maxLength);
        StringBuilder out = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            char c = value.charAt(i);
            out.append(c > ' ' && c < 127 ? c : '_');
        }
        return out.toString();
    }

    /**
     * The kind of a verified token, for the log: "access" for an access token
     * ({@link #isAccessToken}), "refresh" for one shaped like the ones RefreshTokenService stores
     * (it names its user and holds no authorities and no permissions), "other" for the rest, such
     * as a sign-up token, which names no user.
     */
    static String tokenKind(Claims claims) {
        if (isAccessToken(claims)) {
            return "access";
        }
        return claims.get("user") != null && claims.get("authorities") == null && claims.get("permissions") == null
                ? "refresh" : "other";
    }

    /** Expiry day (UTC, yyyy-MM-dd) of the token, "-" when it has none. */
    static String expiryDay(Claims claims) {
        Date exp = claims.getExpiration();
        return exp == null ? "-" : exp.toInstant().toString().substring(0, 10);
    }

    private static boolean dueForLog(Map<String, Long> loggedAt, String userId, long intervalMs) {
        long now = System.currentTimeMillis();
        Long last = loggedAt.get(userId);
        if (last != null && now - last < intervalMs) {
            return false;
        }
        if (loggedAt.size() >= PREVIOUS_KEY_LOG_MAX_ENTRIES) {
            loggedAt.clear();
        }
        loggedAt.put(userId, now);
        return true;
    }

    /** True when the key is the old public signing key (compared by SHA-256, never logged). */
    static boolean isLegacyKey(String key) {
        return key != null && LEGACY_KEY_SHA256.equals(sha256Hex(key.trim()));
    }

    static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static boolean isSet(String value) {
        return value != null && !value.trim().isEmpty();
    }

    /**
     * JWT_SECRET_KEY_PREVIOUS when it is set and differs from the signing key; null otherwise.
     * Validated like JWT_SECRET_KEY: a set but unusable value fails startup. Never logs the value.
     */
    static String resolvePreviousSecretKey(String fromEnv, String currentKey) {
        Logger log = LoggerFactory.getLogger(JwtService.class);
        String candidate = fromEnv == null ? "" : fromEnv.trim();
        if (candidate.isEmpty()) {
            return null;
        }
        try {
            Keys.hmacShaKeyFor(Decoders.BASE64.decode(candidate));
        } catch (RuntimeException e) {
            log.error("{} is set but is not a usable HS256 key ({}); refusing to start.",
                    PREVIOUS_SECRET_KEY_ENV, e.getClass().getSimpleName());
            throw new IllegalStateException(PREVIOUS_SECRET_KEY_ENV + " is set but is not a usable HS256 key ("
                    + e.getClass().getSimpleName() + ")");
        }
        if (candidate.equals(currentKey)) {
            log.info("{} equals {}; verifying with one key.", PREVIOUS_SECRET_KEY_ENV, SECRET_KEY_ENV);
            return null;
        }
        log.info("Also accepting tokens signed with the key from {} (verification only).", PREVIOUS_SECRET_KEY_ENV);
        return candidate;
    }

    /**
     * JWT_SECRET_KEY when it is set. When it is unset or blank: a random key for this process
     * only (never a built-in value); the startup check then refuses to start unless the local
     * development flag is on. A value that is set but not usable as an HS256 key (same BASE64
     * decoding as getSignInKey, at least 256 bits) FAILS STARTUP. Never logs the value.
     */
    static String resolveSecretKey(String fromEnv) {
        Logger log = LoggerFactory.getLogger(JwtService.class);
        String candidate = fromEnv == null ? "" : fromEnv.trim();
        if (candidate.isEmpty()) {
            log.warn("{} is not set; using a random key for this process only.", SECRET_KEY_ENV);
            return randomKey();
        }
        try {
            Keys.hmacShaKeyFor(Decoders.BASE64.decode(candidate));
        } catch (RuntimeException e) {
            log.error("{} is set but is not a usable HS256 key ({}); refusing to start. It must be BASE64 "
                    + "(hex works) of at least 32 bytes, e.g. `openssl rand -hex 32`.",
                    SECRET_KEY_ENV, e.getClass().getSimpleName());
            throw new IllegalStateException(SECRET_KEY_ENV + " is set but is not a usable HS256 key ("
                    + e.getClass().getSimpleName() + ")");
        }
        log.info("Signing JWTs with the key from {}.", SECRET_KEY_ENV);
        return candidate;
    }

    // 32 random bytes as 64 hex characters: valid for Decoders.BASE64 and HS256, like the
    // configured keys.
    static String randomKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        StringBuilder hex = new StringBuilder(64);
        for (byte b : bytes) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }


    public String generateToken(User userDetails, List<UserRole> userRoles, List<String> userPermissions) {
        return generateToken(userDetails, userRoles, userPermissions, (String) null);
    }

    /** @param loginKey the login this token belongs to (RefreshToken.loginKey), or null */
    public String generateToken(User userDetails, List<UserRole> userRoles, List<String> userPermissions, String loginKey) {
        // Create a map to hold extra claims (payload for the JWT)
        Map<String, Object> extraClaims = new HashMap<>();

        // Add user details to the claims
        extraClaims.put("user", userDetails.getId());
        extraClaims.put("fullname", userDetails.getFullName());
        extraClaims.put("username", userDetails.getUsername());
        extraClaims.put("email", userDetails.getEmail());
        extraClaims.put("is_root_user", userDetails.isRootUser());  // Indicate if it's a root user
        extraClaims.put("authorities", UserRoleService.createInstituteRoleMap(userRoles));
        extraClaims.put("permissions", userPermissions);
        addLocaleClaim(extraClaims, userDetails);
        return buildAccessToken(extraClaims, userDetails, AuthConstant.jwtTokenExpiryInMillis, loginKey);
    }

    public String generateToken(User userDetails,
                                List<UserRole> userRoles,
                                List<String> userPermissions,
                                int days) {
        return generateToken(userDetails, userRoles, userPermissions, days, null);
    }

    public String generateToken(User userDetails,
                                List<UserRole> userRoles,
                                List<String> userPermissions,
                                int days,
                                String loginKey) {

        // Create a map to hold extra claims (payload for the JWT)
        Map<String, Object> extraClaims = new HashMap<>();

        // Add user details to the claims
        extraClaims.put("user", userDetails.getId());
        extraClaims.put("fullname", userDetails.getFullName());
        extraClaims.put("username", userDetails.getUsername());
        extraClaims.put("email", userDetails.getEmail());
        extraClaims.put("is_root_user", userDetails.isRootUser());  // Indicate if it's a root user
        extraClaims.put("authorities", UserRoleService.createInstituteRoleMap(userRoles));
        extraClaims.put("permissions", userPermissions);
        addLocaleClaim(extraClaims, userDetails);

        // convert days → milliseconds
        long expirationMillis = days * 24L * 60L * 60L * 1000L;

        return buildAccessToken(extraClaims, userDetails, expirationMillis, loginKey);
    }

    /** As {@link #generateToken}, for a sign-in made on the learner portal. */
    public String generateLearnerPortalToken(User userDetails, List<UserRole> userRoles, List<String> userPermissions) {
        return generateLearnerPortalToken(userDetails, userRoles, userPermissions, (String) null);
    }

    public String generateLearnerPortalToken(User userDetails, List<UserRole> userRoles, List<String> userPermissions,
                                             String loginKey) {
        return buildLearnerPortalToken(userDetails, userRoles, userPermissions, AuthConstant.jwtTokenExpiryInMillis,
                loginKey);
    }

    public String generateLearnerPortalToken(User userDetails, List<UserRole> userRoles, List<String> userPermissions,
                                             int days, String loginKey) {
        return buildLearnerPortalToken(userDetails, userRoles, userPermissions, days * 24L * 60L * 60L * 1000L, loginKey);
    }

    private String buildLearnerPortalToken(User userDetails, List<UserRole> userRoles, List<String> userPermissions,
                                           long expirationMillis, String loginKey) {
        Map<String, Object> extraClaims = new HashMap<>();
        extraClaims.put("user", userDetails.getId());
        extraClaims.put("fullname", userDetails.getFullName());
        extraClaims.put("username", userDetails.getUsername());
        extraClaims.put("email", userDetails.getEmail());
        extraClaims.put("is_root_user", userDetails.isRootUser());
        extraClaims.put("authorities", UserRoleService.createInstituteRoleMap(userRoles));
        extraClaims.put("permissions", userPermissions);
        extraClaims.put(PORTAL_CLAIM, LEARNER_PORTAL);
        addLocaleClaim(extraClaims, userDetails);
        return buildAccessToken(extraClaims, userDetails, expirationMillis, loginKey);
    }

    // Add the user's preferred locale as a "locale" claim (i18n Phase 0).
    // Omitted when the user has no explicit preference — resolution then falls
    // back to Accept-Language / default in LocaleResolutionFilter. Institute-
    // default resolution at token time is a documented follow-up.
    private void addLocaleClaim(Map<String, Object> extraClaims, User userDetails) {
        if (userDetails.getPreferredLocale() != null) {
            extraClaims.put("locale", LocaleRegistry.normalize(userDetails.getPreferredLocale()));
        }
    }
}