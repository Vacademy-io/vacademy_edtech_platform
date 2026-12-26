package vacademy.io.common.auth.service;

import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import vacademy.io.common.auth.constants.AuthConstant;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.repository.RefreshTokenRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.util.LoginCutoff;
import vacademy.io.common.exceptions.ExpiredTokenException;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class RefreshTokenService {

    @Autowired
    RefreshTokenRepository refreshTokenRepository;

    @Autowired
    UserRepository userRepository;

    @Autowired
    JwtService jwtService;

    /**
     * On: every sign-in has its own refresh token, renewing replaces it and extends it, and access
     * tokens carry the login's key. Off: one refresh token per user, as before. Turn it on only
     * when every service knows the key (LoginCutoff.key), or a logged-out login could live on there.
     */
    @Value("${auth.logins.per-device:false}")
    private boolean perDevice;

    /** How long a login may go unused. Must outlast the access token, or it could never be renewed. */
    @Value("${auth.logins.idle-days:60}")
    private int idleDays = 60;

    /** The same for a client with short access tokens. */
    @Value("${auth.logins.idle-days-short-access:30}")
    private int idleDaysShortAccess = 30;

    private Duration idleTime() {
        return Duration.ofDays(JwtService.accessIsLimited() ? idleDaysShortAccess : idleDays);
    }

    /** More than anyone uses; stops a script that signs in on every run from piling up rows. */
    private static final int MAX_LOGINS_PER_USER = 25;

    private static final SecureRandom RANDOM = new SecureRandom();

    public boolean isPerDevice() {
        return perDevice;
    }

    private Instant newExpiry() {
        return Instant.now().plus(idleTime());
    }

    private String mint(User user) {
        return mint(user, new HashMap<>());
    }

    private String mint(User user, Map<String, Object> moreDetails) {
        moreDetails.put("user", user.getId());
        // Two tokens of one second would otherwise be the same string.
        moreDetails.put("jti", Long.toHexString(RANDOM.nextLong()));
        return jwtService.generateRefreshToken(moreDetails, user, idleTime());
    }

    private static String newLoginKey() {
        return LoginCutoff.LOGIN_KEY_PREFIX + String.format("%015x", RANDOM.nextLong() & 0x0fffffffffffffffL);
    }

    /** Called before a sign-in makes its token. The user's other devices keep theirs when logins are per device. */
    @Transactional
    public void beforeNewLogin(User user) {
        if (!perDevice) {
            refreshTokenRepository.deleteAllByUserInfo(user);
        }
    }

    public RefreshToken createRefreshToken(String username, String clientName) {
        return createRefreshToken(username, clientName, null);
    }

    /** @param secondStep how the second sign-in step was met (see RefreshToken.secondStep); null = not recorded */
    public RefreshToken createRefreshToken(String username, String clientName, String secondStep) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException("User not found with username: " + username));

        List<RefreshToken> existing = refreshTokenRepository.findAllByUserInfo(user);
        RefreshToken refreshToken;
        if (perDevice) {
            dropStale(existing);
            refreshToken = RefreshToken.builder().userInfo(user).loginKey(newLoginKey()).build();
        } else {
            refreshToken = existing.isEmpty() ? RefreshToken.builder().userInfo(user).build() : existing.get(0);
            existing.stream().skip(1).forEach(refreshTokenRepository::delete);
            refreshToken.setLoginKey(null);
            refreshToken.setPreviousToken(null);
        }
        refreshToken.setToken(mint(user));
        refreshToken.setExpiryDate(newExpiry());
        refreshToken.setClientName(clientName);
        refreshToken.setSecondStep(secondStep);
        RefreshToken saved = refreshTokenRepository.save(refreshToken);
        stampSignIn(user);
        return saved;
    }

    /** A new login for the holder of a valid one; see RefreshTokenRequestDTO.separate. */
    public RefreshToken branch(RefreshToken login) {
        if (!perDevice) {
            return login;
        }
        User user = login.getUserInfo();
        dropStale(refreshTokenRepository.findAllByUserInfo(user));
        return refreshTokenRepository.save(RefreshToken.builder().userInfo(user).loginKey(newLoginKey())
                .clientName(login.getClientName())
                // A login made from another keeps the level that one was signed in with.
                .secondStep(login.getSecondStep())
                // Tells its holder that this login is already its own, so it asks for one only once.
                .token(mint(user, new HashMap<>(Map.of("own", true)))).expiryDate(newExpiry()).build());
    }

    private void dropStale(List<RefreshToken> existing) {
        Instant now = Instant.now();
        List<RefreshToken> live = new ArrayList<>();
        for (RefreshToken token : existing) {
            if (token.getExpiryDate() == null || token.getExpiryDate().isBefore(now)) {
                refreshTokenRepository.delete(token);
            } else {
                live.add(token);
            }
        }
        live.sort(Comparator.comparing(RefreshToken::getExpiryDate).reversed());
        live.stream().skip(MAX_LOGINS_PER_USER - 1L).forEach(refreshTokenRepository::delete);
    }

    /**
     * Extends a login that is being renewed and replaces its token. The answer holds the token the
     * client should keep. A client still holding the previous token gets the current one.
     */
    public RefreshToken renew(RefreshToken login, String presented) {
        if (!perDevice) {
            return login;
        }
        if (login.getExpiryDate() != null && !login.getToken().equals(presented)) {
            // A client that keeps the token it first got still counts as use.
            login.setExpiryDate(newExpiry());
            return refreshTokenRepository.save(login);
        }
        String loginKey = login.getLoginKey() == null ? newLoginKey() : login.getLoginKey();
        String current = login.getToken();
        String next = mint(login.getUserInfo());
        if (refreshTokenRepository.rotate(login.getId(), current, next, newExpiry(), loginKey) == 0) {
            // Another tab renewed first: keep what it got.
            return refreshTokenRepository.findById(login.getId())
                    .orElseThrow(() -> new ExpiredTokenException("Refresh token is expired. Please log in again."));
        }
        login.setPreviousToken(current);
        login.setToken(next);
        login.setLoginKey(loginKey);
        return login;
    }

    /**
     * Every sign-in (password, email / WhatsApp OTP, Google, trusted login, sign-up) mints its
     * refresh token here, and a token refresh does not — so this is the one place that sees
     * each login exactly once. users.last_login_time is also bumped by JwtAuthFilter on
     * authenticated auth-service requests; stamping it here as well means a member counts as
     * "signed in" the moment they log in, whatever the client calls next. The Teams page reads
     * it as "has this member ever signed in". Best effort: it must never fail a login.
     */
    private void stampSignIn(User user) {
        try {
            userRepository.updateLastLoginTime(user.getId());
        } catch (Exception ignored) {
            // The JwtAuthFilter stamp still lands on the next authenticated request.
        }
    }



    public Optional<RefreshToken> findByToken(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return refreshTokenRepository.findByCurrentOrPreviousToken(token).stream().findFirst();
    }

    @Transactional
    public void deleteRefreshToken(RefreshToken token) {
        refreshTokenRepository.delete(token);
    }

    @Transactional
    public void deleteAllRefreshToken(User user) {
        refreshTokenRepository.deleteAllByUserInfo(user);
    }

    /** Drops every login of the user but the one named. */
    @Transactional
    public void deleteAllExcept(User user, String keptLoginKey) {
        refreshTokenRepository.findAllByUserInfo(user).stream()
                .filter(token -> keptLoginKey == null || !keptLoginKey.equals(token.getLoginKey()))
                .forEach(refreshTokenRepository::delete);
    }

    @Transactional
    public void deleteLogin(User user, String loginKey) {
        refreshTokenRepository.findAllByUserInfo(user).stream()
                .filter(token -> loginKey.equals(token.getLoginKey()))
                .forEach(refreshTokenRepository::delete);
    }

    /** For a login without a key: drops the user's keyless token when it was made no later than {@code latest}. */
    @Transactional
    public void deleteIfIssuedBy(User user, Instant latest) {
        refreshTokenRepository.findAllByUserInfo(user).stream()
                .filter(token -> token.getLoginKey() == null && !issuedAt(token).isAfter(latest))
                .forEach(refreshTokenRepository::delete);
    }

    /** From the token itself, so changing the lifetime setting does not shift it. */
    private static Instant issuedAt(RefreshToken token) {
        try {
            return JwtService.parseSignedClaims(token.getToken()).getIssuedAt().toInstant();
        } catch (RuntimeException e) {
            return token.getExpiryDate().minusSeconds(AuthConstant.refreshTokenExpiryInSecs);
        }
    }

    public RefreshToken verifyExpiration(RefreshToken token) {
        if (token.getExpiryDate().compareTo(Instant.now()) < 0) {
            throw new ExpiredTokenException("Refresh token is expired. Please make a new login..!");
        }
        return token;
    }

}
