package vacademy.io.auth_service.feature.auth.manager;

import vacademy.io.auth_service.feature.auth.service.LoginCodeCarriers;
import vacademy.io.auth_service.feature.auth.service.PasswordOnlyAccounts;
import vacademy.io.auth_service.feature.second_step.service.SignInContext;
import vacademy.io.auth_service.feature.second_step.service.SignInRoute;
import vacademy.io.auth_service.feature.second_step.service.SignInStepDecision;
import vacademy.io.auth_service.feature.second_step.service.SignInStepGate;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.auth.constants.AuthConstants;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.dto.VimotionRequestOtpRequest;
import vacademy.io.auth_service.feature.auth.dto.VimotionSignupRequest;
import vacademy.io.auth_service.feature.auth.dto.VimotionVerifyOtpRequest;
import vacademy.io.auth_service.feature.auth.dto.VimotionVerifyOtpResponse;
import vacademy.io.auth_service.feature.auth.dto.VimotionLoginRequest;
import vacademy.io.auth_service.feature.auth.dto.WhatsAppOTPVerifyRequest;
import vacademy.io.auth_service.feature.auth.service.AccountEmail;
import vacademy.io.auth_service.feature.auth.service.AuthService;
import vacademy.io.auth_service.feature.auth.service.LoginAttemptLimiter;
import vacademy.io.auth_service.feature.auth.service.VimotionSignupTokenService;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.util.UsernameGenerator;
import vacademy.io.auth_service.feature.vimotion.entity.InviteCode;
import vacademy.io.auth_service.feature.vimotion.service.InviteCodeService;
import vacademy.io.auth_service.feature.vimotion.service.WaitlistService;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.Role;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.repository.RoleRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.dto.InstituteIdAndNameDTO;
import vacademy.io.common.institute.dto.InstituteInfoDTO;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import static vacademy.io.auth_service.feature.auth.constants.AuthConstants.ADMIN_ROLE;

@Component
public class VimotionAuthManager {

    private static final String PRODUCT_VIMOTION = "vimotion";
    private static final Set<String> VALID_ACCOUNT_TYPES = Set.of("individual", "studio", "agency");

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private LoginAttemptLimiter loginAttemptLimiter;

    @Autowired
    private VimotionSignupTokenService signupTokenService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private RefreshTokenService refreshTokenService;

    @Autowired
    private AuthService authService;

    @Autowired
    private InternalClientUtils internalClientUtils;

    @Autowired
    private InviteCodeService inviteCodeService;

    @Autowired
    private WaitlistService waitlistService;

    @Value("${admin.core.service.base_url}")
    private String adminCoreServiceBaseUrl;

    @Value("${spring.application.name}")
    private String applicationName;

    @Value("${vimotion.invite-only.enabled:false}")
    private boolean inviteOnlyEnabled;

    /** Optional so unit tests built with @InjectMocks behave as switched off. */
    @Autowired(required = false)
    private SignInStepGate signInStepGate;

    public JwtResponseDto login(VimotionLoginRequest request) {
        if (request == null
                || !StringUtils.hasText(request.getEmail())
                || !StringUtils.hasText(request.getPassword())) {
            throw new VacademyException("Email and password are required");
        }

        String normalizedEmail = request.getEmail().trim().toLowerCase();
        loginAttemptLimiter.checkAllowed(normalizedEmail);
        Optional<User> found = PasswordOnlyAccounts.exclude(
                userRepository.findFirstByEmailOrderByCreatedAtDesc(normalizedEmail));
        if (found.isEmpty()) {
            loginAttemptLimiter.recordFailure(normalizedEmail);
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }
        User user = found.get();

        // App-wide PasswordEncoder is NoOp (see ApplicationSecurityConfig); plain
        // string compare matches the AuthenticationManager behavior used by
        // /login-root. If the encoder ever switches to bcrypt this will need to
        // route through PasswordEncoder.matches.
        if (user.getPassword() == null || !user.getPassword().equals(request.getPassword())) {
            loginAttemptLimiter.recordFailure(normalizedEmail);
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }
        loginAttemptLimiter.recordSuccess(normalizedEmail);

        requireRoles(user);

        SignInContext ctx = SignInContext.builder().clientName("VIMOTION-WEB").build();
        // Before the other logins are ended: a sign-in waiting for its second step changes nothing.
        SignInStepDecision step = SignInStepGate.decide(signInStepGate, user, SignInRoute.VIMOTION_PASSWORD, ctx);
        if (!step.proceeds()) {
            return step.challenge();
        }
        return finishPasswordLogin(user, ctx, step.level());
    }

    /**
     * Issues the session of a password sign-in whose credentials (and second step, when one was
     * asked) have been checked.
     *
     * @param level how the second step was met; null when the step is off
     */
    public JwtResponseDto finishPasswordLogin(User user, SignInContext ctx, String level) {
        java.util.List<UserRole> userRoles = requireRoles(user);
        refreshTokenService.beforeNewLogin(user);
        RefreshToken refreshToken = SignInStepGate.createRefreshToken(refreshTokenService,
                user.getUsername(), ctx.getClientName(), level);

        return authService.generateJwtTokenForUser(user, refreshToken, userRoles);
    }

    private static java.util.List<UserRole> requireRoles(User user) {
        if (user.getRoles() == null || user.getRoles().isEmpty()) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED,
                    "This account has no studio attached");
        }
        return user.getRoles().stream().toList();
    }

    public String requestSignupOtp(VimotionRequestOtpRequest request) {
        if (request == null || !StringUtils.hasText(request.getPhoneNumber())) {
            throw new VacademyException("Phone number is required");
        }
        if (inviteOnlyEnabled) {
            if (!StringUtils.hasText(request.getInviteCode())) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "Invite code is required");
            }
            inviteCodeService.validateByCode(request.getInviteCode());
        }
        notificationService.sendPlatformDefaultWhatsAppOtp(request.getPhoneNumber());
        return "WhatsApp OTP sent to " + request.getPhoneNumber();
    }

    public VimotionVerifyOtpResponse verifySignupOtp(VimotionVerifyOtpRequest request) {
        if (request == null
                || !StringUtils.hasText(request.getPhoneNumber())
                || !StringUtils.hasText(request.getOtp())) {
            throw new VacademyException("Phone number and OTP are required");
        }

        String inviteCodeId = null;
        if (inviteOnlyEnabled) {
            if (!StringUtils.hasText(request.getInviteCode())) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "Invite code is required");
            }
            InviteCode code = inviteCodeService.validateByCode(request.getInviteCode());
            if (StringUtils.hasText(request.getEmail())) {
                requireInviteFor(code, request.getEmail());
            }
            inviteCodeId = code.getId();
        }

        WhatsAppOTPVerifyRequest verifyRequest = WhatsAppOTPVerifyRequest.builder()
                .phoneNumber(request.getPhoneNumber())
                .otp(request.getOtp())
                .carriers(LoginCodeCarriers.PLATFORM_ONLY)
                .build();

        boolean isValid = notificationService.verifyWhatsAppOTP(verifyRequest);
        if (!isValid) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "Invalid or expired OTP");
        }

        String token = signupTokenService.issue(request.getPhoneNumber(), request.getEmail(), inviteCodeId);
        return VimotionVerifyOtpResponse.builder()
                .signupToken(token)
                .expiresAt(System.currentTimeMillis() + signupTokenService.ttlMillis())
                .build();
    }

    @Transactional
    public JwtResponseDto signup(VimotionSignupRequest request) {
        validateSignupRequest(request);

        Claims claims = signupTokenService.verify(request.getSignupToken(), request.getPhoneNumber());
        // email lock: if the token was issued for a specific email, ensure it matches
        String tokenEmail = claims.get("email", String.class);
        if (StringUtils.hasText(tokenEmail) && !tokenEmail.equalsIgnoreCase(request.getEmail())) {
            throw new VacademyException("Signup token does not match email");
        }

        // Re-validate the invite code (if any) before doing the expensive,
        // non-rollback-able institute creation. Race condition between this and
        // the redeem at the end is rare and accepted; the redeem itself is
        // atomic against used_count.
        String inviteCodeId = claims.get("invite_code_id", String.class);
        if (inviteOnlyEnabled && !StringUtils.hasText(inviteCodeId)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Invite code is required");
        }
        if (StringUtils.hasText(inviteCodeId)) {
            requireInviteFor(inviteCodeService.validateById(inviteCodeId), request.getEmail());
        }

        // Sign-up is unauthenticated and only the phone number is confirmed, so an address that
        // already has an account signs in instead. Checked before the institute is created, so a
        // refused sign-up leaves nothing behind (same rule as AuthManager.registerRootUser).
        String email = AccountEmail.normalize(request.getEmail());
        if (email == null) {
            throw new VacademyException("Email is required");
        }
        if (userRepository.findFirstByEmailOrderByCreatedAtDesc(email).isPresent()) {
            throw new VacademyException(HttpStatus.CONFLICT,
                    "An account already exists for " + email + ". Please log in instead.");
        }

        InstituteInfoDTO instituteDto = buildInstituteDto(request);
        InstituteIdAndNameDTO created = createInstitute(instituteDto);

        Role adminRole = roleRepository.findByName(ADMIN_ROLE)
                .orElseThrow(() -> new VacademyException(HttpStatus.INTERNAL_SERVER_ERROR, "Role 'ADMIN' not found"));

        UserRole userRole = new UserRole();
        userRole.setRole(adminRole);
        userRole.setInstituteId(created.getInstituteId());
        Set<UserRole> userRoles = new HashSet<>();
        userRoles.add(userRole);

        User user = createVimotionUser(request, userRoles);

        if (StringUtils.hasText(inviteCodeId)) {
            InviteCode redeemedCode = inviteCodeService.get(inviteCodeId);
            inviteCodeService.redeem(
                    inviteCodeId,
                    user.getId(),
                    created.getInstituteId(),
                    request.getEmail(),
                    request.getPhoneNumber());
            // If the code came from a waitlist invite, flip that row to
            // converted so the admin tool's funnel stats stay honest.
            waitlistService.markConvertedByWaitlistId(redeemedCode.getWaitlistId());
        }

        RefreshToken refreshToken = refreshTokenService.createRefreshToken(user.getUsername(), "VIMOTION-WEB");
        return authService.generateJwtTokenForUser(user, refreshToken, userRoles.stream().toList());
    }

    private void validateSignupRequest(VimotionSignupRequest request) {
        if (request == null) {
            throw new VacademyException("Invalid request");
        }
        if (!StringUtils.hasText(request.getSignupToken())) {
            throw new VacademyException("Missing signup token");
        }
        if (!StringUtils.hasText(request.getFullName())) {
            throw new VacademyException("Full name is required");
        }
        if (!StringUtils.hasText(request.getEmail())) {
            throw new VacademyException("Email is required");
        }
        if (!StringUtils.hasText(request.getPhoneNumber())) {
            throw new VacademyException("Phone number is required");
        }
        String accountType = request.getAccountType();
        if (!StringUtils.hasText(accountType) || !VALID_ACCOUNT_TYPES.contains(accountType.toLowerCase())) {
            throw new VacademyException("account_type must be one of: individual, studio, agency");
        }
        boolean isOrg = !"individual".equalsIgnoreCase(accountType);
        if (isOrg && !StringUtils.hasText(request.getStudioName())) {
            throw new VacademyException("studio_name is required for studio/agency accounts");
        }
    }

    private InstituteInfoDTO buildInstituteDto(VimotionSignupRequest request) {
        boolean isIndividual = "individual".equalsIgnoreCase(request.getAccountType());
        InstituteInfoDTO dto = new InstituteInfoDTO();
        dto.setInstituteName(isIndividual ? request.getFullName() : request.getStudioName());
        dto.setEmail(request.getEmail());
        dto.setPhone(request.getPhoneNumber());
        dto.setProduct(PRODUCT_VIMOTION);
        dto.setAccountType(request.getAccountType().toLowerCase());
        if (!isIndividual) {
            dto.setInstituteLogoFileId(request.getLogoFileId());
            dto.setInstituteThemeCode(request.getBrandColor());
            dto.setCompanySize(request.getCompanySize());
        }
        return dto;
    }

    private InstituteIdAndNameDTO createInstitute(InstituteInfoDTO instituteDto) {
        ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                applicationName,
                HttpMethod.POST.name(),
                adminCoreServiceBaseUrl,
                AuthConstants.CREATE_INSTITUTES_PATH,
                instituteDto);
        try {
            return new ObjectMapper().readValue(
                    response.getBody(),
                    new TypeReference<InstituteIdAndNameDTO>() {
                    });
        } catch (JsonProcessingException e) {
            throw new VacademyException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Failed to register Vimotion institute: " + e.getMessage());
        }
    }

    /** The new account for a sign-up; the caller has already refused an address with an account. */
    User createVimotionUser(VimotionSignupRequest request, Set<UserRole> roles) {
        String normalizedPhone = request.getPhoneNumber() == null
                ? null
                : request.getPhoneNumber().replaceAll("[^0-9]", "");
        String password = StringUtils.hasText(request.getPassword())
                ? request.getPassword()
                : UsernameGenerator.generatePassword(12);
        User user = userRepository.save(User.builder()
                .fullName(request.getFullName())
                .username(UsernameGenerator.generateUsername(request.getFullName()))
                .email(AccountEmail.normalize(request.getEmail()))
                .mobileNumber(normalizedPhone)
                .password(password)
                .isRootUser(true)
                .build());
        for (UserRole role : roles) {
            role.setUser(user);
        }
        user.setRoles(roles);
        return userRepository.save(user);
    }

    /** An invite sent to one address is only good for that address. */
    private static void requireInviteFor(InviteCode code, String email) {
        if (code != null && InviteCode.KIND_LOCKED.equals(code.getKind())
                && StringUtils.hasText(code.getLockedEmail())
                && !code.getLockedEmail().trim().equalsIgnoreCase(email == null ? "" : email.trim())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "This invite was sent to a different email address.");
        }
    }
}
