package vacademy.io.auth_service.feature.login_link.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.auth.dto.ActiveSessionDTO;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.login_link.dto.LinkOtpRequest;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.user.service.UserSessionService;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserPermission;
import vacademy.io.common.auth.repository.UserPermissionRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.EmailOTPRequest;

import java.util.List;
import java.util.Optional;

/**
 * For a passwordless learner link that is no longer accepted by itself (sent without a login
 * code, or its code has expired): the learner gets a one-time code by email and is signed in to
 * the account the link names. Whoever opened the link sees only a masked address.
 *
 * <p>Codes are the ordinary email codes of notification-service, with its limits on how many are
 * sent to an address and how often one may be tried.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LinkOtpLoginService {

    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final UserSessionService userSessionService;
    private final RefreshTokenService refreshTokenService;
    private final UserPermissionRepository userPermissionRepository;
    private final JwtService jwtService;

    /** @return the address the code went to, masked */
    public String sendCode(String username, String instituteId) {
        User user = learner(username, instituteId);
        String email = emailOf(user);
        notificationService.sendOtp(EmailOTPRequest.builder().to(email).service("auth-service")
                .subject("OTP Verification").name("User").build(), StringUtils.hasText(instituteId) ? instituteId : null);
        log.info("LINK_OTP_SENT user={} institute={}", user.getId(), instituteId);
        return mask(email);
    }

    public JwtResponseDto login(LinkOtpRequest request) {
        User user = learner(request.username(), request.instituteId());
        String email = emailOf(user);
        if (!StringUtils.hasText(request.otp()) || !Boolean.TRUE.equals(notificationService.verifyOTP(
                EmailOTPRequest.builder().to(email).otp(request.otp().trim()).build()))) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Invalid OTP!");
        }
        // From here on the same as LearnerAuthManager.loginViaOtpForTenDays, for this exact account.
        String instituteId = StringUtils.hasText(request.instituteId()) ? request.instituteId()
                : user.getRoles().iterator().next().getInstituteId();
        Optional<List<ActiveSessionDTO>> sessions = userSessionService.checkSessionLimit(user.getId(), instituteId);
        log.info("LINK_OTP_LOGIN user={} institute={} session_limit={}", user.getId(), instituteId, sessions.isPresent());
        if (sessions.isPresent()) {
            return JwtResponseDto.builder().sessionLimitExceeded(true).activeSessions(sessions.get()).build();
        }
        refreshTokenService.deleteAllRefreshToken(user);
        List<String> permissions = userPermissionRepository.findByUserId(user.getId()).stream()
                .map(UserPermission::getPermissionId).toList();
        String refreshToken = refreshTokenService.createRefreshToken(user.getUsername(), request.clientName()).getToken();
        String accessToken = jwtService.generateLearnerPortalToken(user, user.getRoles().stream().toList(), permissions, 10);
        userSessionService.createSession(user.getId(), instituteId, accessToken, request.deviceType());
        return JwtResponseDto.builder().accessToken(accessToken).refreshToken(refreshToken).build();
    }

    private User learner(String username, String instituteId) {
        if (!StringUtils.hasText(username)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Username is required");
        }
        // Same lookup as the username-only link sign-in.
        Optional<User> user = StringUtils.hasText(instituteId)
                ? userRepository.findUserByUsernameAndInstituteId(username, instituteId)
                : userRepository.findByUsername(username);
        return user.filter(LinkOtpLoginService::isLearner).orElseThrow(() -> new VacademyException(HttpStatus.NOT_FOUND, "User not found"));
    }

    private static boolean isLearner(User user) {
        return user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> r.getRole() != null && "STUDENT".equalsIgnoreCase(r.getRole().getName()));
    }

    private static String emailOf(User user) {
        String email = user.getEmail() == null ? "" : user.getEmail().trim();
        if (email.indexOf('@') < 1) {
            throw new VacademyException(HttpStatus.CONFLICT, "This account has no email address");
        }
        return email;
    }

    /** {@code ravi@example.co.in} becomes {@code r***@e***.in}. */
    static String mask(String email) {
        int at = email.lastIndexOf('@');
        String domain = email.substring(at + 1);
        int dot = domain.lastIndexOf('.');
        return email.charAt(0) + "***@" + (domain.isEmpty() ? "" : domain.charAt(0) + "***")
                + (dot > 0 ? domain.substring(dot) : "");
    }
}
