package vacademy.io.auth_service.feature.auth.manager;

import java.util.function.Supplier;
import vacademy.io.common.core.internal_api_wrapper.ProductConfigClient;
import vacademy.io.common.product.ProductConfigDTO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import vacademy.io.auth_service.feature.auth.constants.AuthConstants;
import vacademy.io.auth_service.feature.auth.service.PasswordOnlyAccounts;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.dto.NotificationTemplateConfigDTO;
import vacademy.io.auth_service.feature.auth.dto.RegisterRequest;
import vacademy.io.auth_service.feature.auth.dto.WhatsAppOTPRequest;
import vacademy.io.auth_service.feature.auth.dto.WhatsAppOTPVerifyRequest;
import vacademy.io.auth_service.feature.auth.enums.ClientNameEnum;
import vacademy.io.auth_service.feature.auth.service.AccountEmail;
import vacademy.io.auth_service.feature.auth.service.AuthService;
import vacademy.io.auth_service.feature.auth.service.CheckedLogin;
import vacademy.io.auth_service.feature.auth.service.LearnerPortalAccessGuard;
import vacademy.io.auth_service.feature.auth.service.LoginAttemptLimiter;
import vacademy.io.auth_service.feature.auth.service.UniformAuthResponses;
import vacademy.io.auth_service.feature.notification.service.NotificationEmailBody;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.second_step.service.SignInContext;
import vacademy.io.auth_service.feature.second_step.service.SignInRoute;
import vacademy.io.auth_service.feature.second_step.service.SignInStepDecision;
import vacademy.io.auth_service.feature.second_step.service.SignInStepGate;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.common.auth.dto.RefreshTokenRequestDTO;
import vacademy.io.common.auth.entity.*;
import vacademy.io.common.auth.enums.UserRoleStatus;
import vacademy.io.common.auth.service.UserRoleService;
import vacademy.io.common.auth.repository.RoleRepository;
import vacademy.io.common.auth.repository.UserPermissionRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.exceptions.ExpiredTokenException;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.dto.InstituteIdAndNameDTO;
import vacademy.io.common.institute.dto.InstituteInfoDTO;
import vacademy.io.common.notification.dto.EmailOTPRequest;
import vacademy.io.common.notification.dto.GenericEmailRequest;
import vacademy.io.common.institute.OriginInstituteResolver;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;
import org.springframework.util.StringUtils;

import java.util.*;

import static vacademy.io.auth_service.feature.auth.constants.AuthConstants.ADMIN_ROLE;

@Component
public class AuthManager {

    @Autowired
    private LoginAttemptLimiter loginAttemptLimiter;

    @Autowired
    private ProductConfigClient productConfigClient;

    /**
     * Every WhatsApp OTP template on the platform stores the same settings: one
     * body parameter carrying the code, and the copy-code button carrying it
     * again. That is not a coincidence — it is the fixed shape of a Meta
     * AUTHENTICATION template, so a caller naming its own template needs no
     * per-institute copy of it.
     */
    private static final String AUTHENTICATION_TEMPLATE_SETTING_JSON = "{\"language_code\":\"en\","
            + "\"parameters\":{\"body\":[{\"source\":\"otp\",\"type\":\"text\"}],"
            + "\"button\":[{\"source\":\"otp\",\"type\":\"text\"}]}}";

    private static final String DEFAULT_OTP_LANGUAGE_CODE = "en";

    /** Shown on the login screen when the institute has no WhatsApp OTP template linked. */
    private static final String WHATSAPP_OTP_NOT_SET_UP_MESSAGE =
            "WhatsApp OTP login is not set up for this institute yet. "
                    + "Please sign in with Email OTP or Username & Password, or contact your administrator.";

    /** True for the refusal of an institute that has no WhatsApp message for codes. */
    public static boolean isWhatsAppOtpNotSetUp(RuntimeException failure) {
        return WHATSAPP_OTP_NOT_SET_UP_MESSAGE.equals(failure.getMessage());
    }

    /** Shown when the OTP setup could not be read (admin-core slow or down), not when it is missing. */
    private static final String WHATSAPP_OTP_TRY_AGAIN_MESSAGE =
            "Could not send the WhatsApp code right now. Please try again in a minute, "
                    + "or sign in with Email OTP or Username & Password.";

    @Autowired
    UserRepository userRepository;

    @Autowired
    vacademy.io.auth_service.feature.demo.service.TrialAccessGuard trialAccessGuard;

    @Autowired
    JwtService jwtService;

    @Autowired
    UserRoleRepository userRoleRepository;

    @Autowired
    RefreshTokenService refreshTokenService;

    @Autowired
    AuthenticationManager authenticationManager;

    @Autowired
    RestTemplate restTemplate;
    @Autowired
    OriginInstituteResolver originInstituteResolver;
    @Autowired
    LearnerPortalAccessGuard learnerPortalAccessGuard;
    @Autowired
    AuthService authService;
    @Autowired
    InternalClientUtils internalClientUtils;

    @Autowired
    RoleRepository roleRepository;

    @Value("${admin.core.service.base_url}")
    private String adminCoreServiceBaseUrl;
    @Value("${spring.application.name}")
    private String applicationName;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private UserPermissionRepository userPermissionRepository;

    @Autowired
    private InstituteSettingsService instituteSettingsService;

    @Autowired
    private vacademy.io.auth_service.feature.user.service.UserSessionService userSessionService;

    @Autowired
    private UserAccountAccessGuard accountAccessGuard;

    /** Optional so unit tests built with @InjectMocks behave as switched off. */
    @Autowired(required = false)
    private UniformAuthResponses uniformAuthResponses;

    /** Optional for the same reason: absent = the second sign-in step is off. */
    @Autowired(required = false)
    private SignInStepGate signInStepGate;

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AuthManager.class);

    public JwtResponseDto registerRootUser(RegisterRequest registerRequest) {
        return registerRootUser(registerRequest, null);
    }

    /**
     * The public admin sign-up (POST /signup-root): always a plain institute, as the sign-up page
     * creates. A product workspace, a free trial, its credits and its tags come only from the
     * self sign-up flow, which proves the email first, so a request body can never ask for them.
     */
    public JwtResponseDto registerPublicRootUser(RegisterRequest registerRequest) {
        if (registerRequest != null && registerRequest.getInstitute() != null) {
            InstituteInfoDTO institute = registerRequest.getInstitute();
            institute.setProduct(null);
            institute.setLeadTag(null);
            institute.setDemoExpiresAt(null);
            institute.setSourceQuoteId(null);
            institute.setTags(List.of());
        }
        return registerRootUser(registerRequest, null);
    }

    /** @param ownProduct set by a self sign-up only: its welcome mail goes out under that product */
    public JwtResponseDto registerRootUser(RegisterRequest registerRequest, ProductConfigDTO ownProduct) {
        if (Objects.isNull(registerRequest))
            throw new VacademyException("Invalid Request");

        // Signup is unauthenticated, so an existing email must never get this far. createUser
        // refuses it too; rejecting here first avoids leaving an orphaned institute behind.
        String email = AccountEmail.normalize(registerRequest.getEmail());
        if (email == null) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Email is required");
        }
        registerRequest.setEmail(email);
        if (userRepository.findFirstByEmailOrderByCreatedAtDesc(email).isPresent()) {
            throw new VacademyException(HttpStatus.CONFLICT,
                    "An account already exists for " + email + ". Please log in instead.");
        }

        // Only ever mint an admin here. The role list arrives in the request body, so without this
        // a caller could name any role that happens to exist in the roles table.
        registerRequest.setUserRoles(List.of(ADMIN_ROLE));

        InstituteInfoDTO instituteInfoDTO = registerRequest.getInstitute();

        // Debug logging for institute fields - to trace production issues
        log.info("[AUTH-SERVICE] registerRootUser - Institute fields before sending to admin service:");
        log.info("[AUTH-SERVICE] board: {}",
                instituteInfoDTO != null ? instituteInfoDTO.getBoard() : "null (DTO is null)");
        log.info("[AUTH-SERVICE] gstDetails: {}",
                instituteInfoDTO != null ? instituteInfoDTO.getGstDetails() : "null (DTO is null)");
        log.info("[AUTH-SERVICE] affiliationNumber: {}",
                instituteInfoDTO != null ? instituteInfoDTO.getAffiliationNumber() : "null (DTO is null)");
        log.info("[AUTH-SERVICE] staffStrength: {}",
                instituteInfoDTO != null ? instituteInfoDTO.getStaffStrength() : "null (DTO is null)");
        log.info("[AUTH-SERVICE] schoolStrength: {}",
                instituteInfoDTO != null ? instituteInfoDTO.getSchoolStrength() : "null (DTO is null)");
        log.info("[AUTH-SERVICE] Full InstituteInfoDTO: {}", instituteInfoDTO);

        ResponseEntity<String> response = internalClientUtils.makeHmacRequest(applicationName, HttpMethod.POST.name(),
                adminCoreServiceBaseUrl, AuthConstants.CREATE_INSTITUTES_PATH, instituteInfoDTO);

        ObjectMapper objectMapper = new ObjectMapper();
        InstituteIdAndNameDTO customUserDetails;

        try {
            customUserDetails = objectMapper.readValue(response.getBody(), new TypeReference<InstituteIdAndNameDTO>() {
            });

        } catch (JsonProcessingException e) {
            throw new VacademyException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Failed to register user institutes due to service unavailability: " + e.getMessage());
        }

        // Set the newly created institute ID back on the request so downstream
        // methods (e.g. welcome email) use the real ID instead of the empty placeholder
        if (instituteInfoDTO != null) {
            instituteInfoDTO.setId(customUserDetails.getInstituteId());
        }

        List<Role> allRoles = getAllUserRoles(registerRequest.getUserRoles());
        Set<UserRole> userRoleSet = new HashSet<>();

        allRoles.forEach(role -> {
            UserRole userRole = new UserRole();
            userRole.setRole(role);
            userRole.setInstituteId(customUserDetails.getInstituteId());

            userRoleSet.add(userRole);
        });
        // subject_id and vendor_id in the body are not used: which e-mail a Google, GitHub or Apple
        // identity belongs to is recorded only when that provider itself answers.
        User newUser = authService.createUser(registerRequest, userRoleSet, ownProduct);
        // Generate a refresh token
        RefreshToken refreshToken = refreshTokenService.createRefreshToken(newUser.getUsername(), "VACADEMY-WEB");

        return authService.generateJwtTokenForUser(newUser, refreshToken, userRoleSet.stream().toList());
    }

    private Role getAdminRole() {
        return roleRepository.findByName(ADMIN_ROLE)
                .orElseThrow(() -> new VacademyException(HttpStatus.INTERNAL_SERVER_ERROR, "Role 'ADMIN' not found"));
    }

    private List<Role> getAllUserRoles(List<String> userRoles) {
        return roleRepository.findByNameIn(userRoles);
    }

    public JwtResponseDto loginUser(AuthRequestDto authRequestDTO) {

        loginAttemptLimiter.checkAllowed(authRequestDTO.getUserName());
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(CheckedLogin.request(
                    authRequestDTO.getInstituteId(), authRequestDTO.getUserName(), authRequestDTO.getPassword()));
        } catch (BadCredentialsException | UsernameNotFoundException e) {
            loginAttemptLimiter.recordFailure(authRequestDTO.getUserName());
            // The answer is already the same "Bad credentials" for an unknown username and a wrong
            // password (DaoAuthenticationProvider hides the difference); only the count is added.
            logIfUnknownUsername(authRequestDTO.getUserName(), "staff_password_login");
            throw e;
        }
        if (authentication.isAuthenticated()) {
            loginAttemptLimiter.recordSuccess(authRequestDTO.getUserName());

            String username = authRequestDTO.getUserName();

            Optional<User> userOptional = userRepository.findByUsername(username);
            if (userOptional.isEmpty()) {
                throw new UsernameNotFoundException("invalid user request..!!");
            }
            CheckedLogin.requireSameAccount(authentication, userOptional.get());

            // A demo workspace stops letting anyone in once its trial lapses. Checked here rather
            // than by a scheduler so it can never drift, and so extending the date restores access
            // immediately. Nothing is deleted.
            trialAccessGuard.assertNotExpired(authRequestDTO.getInstituteId());

            User user = userOptional.get();
            // Refused before anything changes, as it always was (no staff role here = no sign-in).
            pickStaffRole(user, authRequestDTO.getInstituteId());

            SignInContext ctx = SignInContext.builder().clientName(authRequestDTO.getClientName())
                    .instituteId(authRequestDTO.getInstituteId()).userName(authRequestDTO.getUserName()).build();
            // Before the other logins are ended or an invite accepted: a sign-in waiting for its
            // second step changes nothing on the account.
            SignInStepDecision step = SignInStepGate.decide(signInStepGate, user, SignInRoute.ADMIN_PASSWORD, ctx);
            if (!step.proceeds()) {
                return step.challenge();
            }
            return finishPasswordLogin(user, ctx, step.level());

        } else {
            throw new UsernameNotFoundException("invalid user request..!!");
        }
    }

    /** The staff role this sign-in is for: the requested institute's first, else any live one. */
    private UserRole pickStaffRole(User user, String requestedInstituteId) {
        List<UserRole> allUserRoles = userRoleRepository.findByUser(user);
        List<UserRole> eligibleStaffRoles = allUserRoles.stream()
                .filter(UserRoleService::grantsAccess)
                .filter(ur -> ur.getRole() != null && ur.getRole().getName() != null
                        && !AuthConstants.STUDENT_ROLE.equals(ur.getRole().getName()))
                .toList();
        // Prefer the institute being signed into, so its invite is the one accepted.
        return eligibleStaffRoles.stream()
                .filter(ur -> requestedInstituteId != null
                        && requestedInstituteId.equals(ur.getInstituteId()))
                .findFirst()
                .or(() -> eligibleStaffRoles.stream().findFirst())
                .orElseThrow(() -> new UsernameNotFoundException("invalid user request..!!"));
    }

    /**
     * Issues the session of a staff password sign-in whose credentials (and second step, when one
     * was asked) have been checked.
     *
     * @param level how the second step was met; null when the step is off
     */
    public JwtResponseDto finishPasswordLogin(User user, SignInContext ctx, String level) {
        refreshTokenService.beforeNewLogin(user);

        UserRole nonStudentRole = pickStaffRole(user, ctx.getInstituteId());
        // Accept the pending invitation in that institute. Only INVITED rows move: the
        // old blanket update also re-activated roles an admin had disabled or deleted,
        // so "Disable access" was undone by the member's next sign-in.
        userRoleRepository.activateInvitedRolesByInstituteIdAndUserId(nonStudentRole.getInstituteId(),
                List.of(user.getId()));

        RefreshToken refreshToken = SignInStepGate.createRefreshToken(refreshTokenService,
                ctx.getUserName() != null ? ctx.getUserName() : user.getUsername(), ctx.getClientName(), level);
        List<String> userPermissions = userPermissionRepository.findByUserId(user.getId()).stream()
                .map(UserPermission::getPermissionId).toList();

        String accessToken = jwtService.generateToken(user, user.getRoles().stream().toList(), userPermissions,
                refreshToken.getLoginKey());

        return JwtResponseDto.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken.getToken()).build();
    }

    public JwtResponseDto refreshToken(RefreshTokenRequestDTO refreshTokenRequestDTO) {
        return refreshTokenService.findByToken(refreshTokenRequestDTO.getToken())
                .map(refreshTokenService::verifyExpiration).map(found -> {
                    User userInfo = found.getUserInfo();

                    List<UserRole> userRoles = userRoleRepository.findByUser(userInfo);
                    // Access revoked everywhere (disabled / removed from every team and
                    // enrolment): stop renewing, so an already signed-in session ends too.
                    // Users with no role rows at all keep the old behaviour — that is not a
                    // revocation, and some live sessions (e.g. role-less accounts) depend on it.
                    if (!userRoles.isEmpty() && userRoles.stream().noneMatch(UserRoleService::grantsAccess)) {
                        throw new ExpiredTokenException(
                                "Your access has been removed. Please contact your institute.");
                    }
                    List<String> userPermissions = userPermissionRepository.findByUserId(userInfo.getId()).stream()
                            .map(UserPermission::getPermissionId).toList();
                    // Generate new access token
                    RefreshToken login = refreshTokenRequestDTO.isSeparate() ? refreshTokenService.branch(found)
                            : refreshTokenService.renew(found, refreshTokenRequestDTO.getToken());
                    String accessToken = jwtService.generateToken(userInfo, userRoles, userPermissions, login.getLoginKey());
                    // A login with its own refresh token gets the one to use next time.
                    return JwtResponseDto.builder().accessToken(accessToken)
                            .refreshToken(login.getLoginKey() == null ? null : login.getToken()).build();
                }).orElseThrow(() -> new ExpiredTokenException(
                        "Refresh token is expired. Please make a new login..!"));

    }

    /** Counts unknown usernames on a failed password sign-in; never changes the answer. */
    private void logIfUnknownUsername(String username, String route) {
        try {
            if (!StringUtils.hasText(username) || userRepository.findByUsername(username).isEmpty()) {
                UniformAuthResponses.logUnknownAccount(route);
            }
        } catch (RuntimeException e) {
            log.debug("Unknown-account count skipped for {}: {}", route, e.getMessage());
        }
    }

    public String requestOtp(AuthRequestDto authRequestDTO) {
        long started = System.nanoTime();
        Optional<User> user = null;

        // Determine the user identifier strategy for the institute.
        // Deliberately the CALLER-SUPPLIED institute, never the host-resolved fallback used for
        // the mail below: this selects the lookup query, and an institute configured as PHONE
        // resolves to findUserByEmailWithPhoneNotNull. Letting the fallback reach here would move
        // portals that currently answer as EMAIL (because the caller sent no institute) onto the
        // PHONE path and lock out every user with no mobile number on file.
        String userIdentifier = resolveUserIdentifier(authRequestDTO.getInstituteId());

        if (authRequestDTO.getClientName() != null
                && authRequestDTO.getClientName().equals(ClientNameEnum.ADMIN.name())) {
            if ("PHONE".equalsIgnoreCase(userIdentifier)) {
                user = userRepository.findUserByEmailWithPhoneNotNull(authRequestDTO.getEmail(),
                        List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_ADMIN_PORTAL);
            } else {
                user = userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(authRequestDTO.getEmail(),
                        List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_ADMIN_PORTAL);
            }
        } else {
            if ("PHONE".equalsIgnoreCase(userIdentifier)) {
                user = userRepository.findUserByEmailWithPhoneNotNull(authRequestDTO.getEmail(),
                        List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL);
            } else {
                user = userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(authRequestDTO.getEmail(),
                        List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL);
            }
        }
        user = PasswordOnlyAccounts.exclude(user);
        boolean uniform = UniformAuthResponses.isOn(uniformAuthResponses);
        if (user.isEmpty()) {
            UniformAuthResponses.logUnknownAccount("staff_request_otp");
            if (!uniform) {
                throw new UsernameNotFoundException("invalid user request..!!");
            }
        } else {
            notificationService.sendOtp(makeOtp(authRequestDTO.getEmail(), authRequestDTO.getProduct()),
                    resolveInstituteIdForMail(authRequestDTO));
        }
        if (uniform) {
            uniformAuthResponses.padSince(started);
            return UniformAuthResponses.CODE_SENT;
        }
        return "OTP sent to " + authRequestDTO.getEmail();
    }

    /**
     * The institute whose sender address and branding the OTP mail should carry: the one the
     * caller supplied, or — when they supplied none — whichever institute owns the host the
     * request came from. See {@link OriginInstituteResolver} for why the fallback exists and why
     * it can only ever return null on failure.
     *
     * <p>Scoped to the mail on purpose. The fallback is a good enough guess to brand an email
     * correctly and NOT good enough to change who can log in, so it is resolved here at the point
     * of sending rather than at the top of the method where the authentication path would see it.
     */
    private String resolveInstituteIdForMail(AuthRequestDto authRequestDTO) {
        if (StringUtils.hasText(authRequestDTO.getInstituteId())) {
            return authRequestDTO.getInstituteId();
        }
        return originInstituteResolver.resolveInstituteId();
    }

    /**
     * Subject and display name stay institute-neutral — they were "Vacademy | Otp verification."
     * and "Vacademy User", which put the platform's name on white-labelled mail whose body and
     * sender are correctly the institute's. Matches what the learner portal already sends.
     *
     * <p>Deliberately NOT left blank: notification_service reads a blank subject as "build me a
     * branded one" and that template appends the OTP itself to the subject line. Institute-branded
     * subjects are worth having, but not at the price of putting the code in every notification
     * preview as a side effect of this fix.
     */
    private EmailOTPRequest makeOtp(String email) {
        return EmailOTPRequest.builder().to(email).service("auth-service").subject("OTP Verification")
                .name("User").build();
    }

    private EmailOTPRequest makeOtp(String email, String product) {
        return productConfigClient.get(product)
                .map(own -> EmailOTPRequest.builder().to(email).service("auth-service")
                        .subject("Your " + own.getDisplayName() + " verification code")
                        .name("there").product(own.getProductKey()).build())
                .orElseGet(() -> makeOtp(email));
    }

    public JwtResponseDto loginViaOtp(AuthRequestDto authRequestDTO) {
        validateOtp(authRequestDTO);
        User user = null;

        // Determine the user identifier strategy for the institute
        String userIdentifier = resolveUserIdentifier(authRequestDTO.getInstituteId());

        if (authRequestDTO.getClientName() != null
                && authRequestDTO.getClientName().equals(ClientNameEnum.ADMIN.name())) {
            Optional<User> userOptional;
            if ("PHONE".equalsIgnoreCase(userIdentifier)) {
                userOptional = userRepository.findUserByEmailWithPhoneNotNull(
                        authRequestDTO.getEmail(), List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_ADMIN_PORTAL);
            } else {
                userOptional = userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(
                        authRequestDTO.getEmail(), List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_ADMIN_PORTAL);
            }
            if (userOptional.isEmpty()) {
                throw new VacademyException("invalid user request..!!");
            }
            user = userOptional.get();
        } else {
            Optional<User> userOptional;
            if ("PHONE".equalsIgnoreCase(userIdentifier)) {
                userOptional = userRepository.findUserByEmailWithPhoneNotNull(
                        authRequestDTO.getEmail(), List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL);
            } else {
                userOptional = userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(
                        authRequestDTO.getEmail(), List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL);
            }
            if (userOptional.isEmpty()) {
                throw new VacademyException("invalid user request..!!");
            }
            user = userOptional.get();
        }
        return generateJwtResponse(authRequestDTO, user, false);
    }

    private void validateOtp(AuthRequestDto authRequestDTO) {
        if (authRequestDTO.getOtp() == null) {
            throw new UsernameNotFoundException("invalid user request..!!");
        }

        boolean isValidOtp = notificationService.verifyOTP(
                EmailOTPRequest.builder()
                        .otp(authRequestDTO.getOtp())
                        .to(authRequestDTO.getEmail())
                        .forLogin(true)
                        .build());
        if (!isValidOtp) {
            throw new UsernameNotFoundException("invalid user request..!!");
        }
    }

    private JwtResponseDto generateJwtResponse(AuthRequestDto authRequestDTO, User user, boolean whatsAppCode) {
        PasswordOnlyAccounts.refuse(user);
        String username = user.getUsername();

        // Resolve instituteId from request or user's roles
        String jwtInstituteId = authRequestDTO.getInstituteId();
        if (jwtInstituteId == null || jwtInstituteId.isBlank()) {
            List<vacademy.io.common.auth.entity.UserRole> userRoles = user.getRoles().stream().toList();
            // The admin email OTP form names no institute. Prefer one the user is staff in, so a
            // staff sign-in is not limited or recorded against an institute they only learn in.
            if (!userRoles.isEmpty()) jwtInstituteId = userRoles.stream().filter(UserRoleService::isLiveStaffRole)
                    .findFirst().orElse(userRoles.get(0)).getInstituteId();
        }

        // The learner portal names itself with portal_institute_id; admin callers never do. A staff
        // member signing in on the admin side is not limited, even if they also learn here.
        boolean learnerPortal = StringUtils.hasText(authRequestDTO.getPortalInstituteId());
        boolean staffSignIn = !learnerPortal && holdsRole(user, jwtInstituteId, true);

        // ── SESSION LIMIT CHECK (transparent when no limit configured) ──
        if (!staffSignIn) {
            Optional<List<vacademy.io.auth_service.feature.auth.dto.ActiveSessionDTO>> sessionCheck = userSessionService
                    .checkSessionLimit(user.getId(), jwtInstituteId);
            if (sessionCheck.isPresent()) {
                return JwtResponseDto.builder()
                        .sessionLimitExceeded(true)
                        .activeSessions(sessionCheck.get())
                        .build();
            }
        }
        // ── END SESSION LIMIT CHECK ──

        // One code, one sign-in. The session limit above returns before this, so that retry still works.
        boolean alreadyUsed = whatsAppCode
                ? notificationService.whatsAppOtpAlreadyUsed(authRequestDTO.getPhoneNumber(), authRequestDTO.getOtp())
                : notificationService.emailOtpAlreadyUsed(authRequestDTO.getEmail(), authRequestDTO.getOtp());
        if (alreadyUsed) {
            throw new UsernameNotFoundException("Invalid or expired OTP");
        }
        // After the check, so a form sent twice cannot drop the new refresh token.
        refreshTokenService.beforeNewLogin(user);

        // An e-mailed or WhatsApp code is already a one-time proof: no second step.
        RefreshToken refreshToken = SignInStepGate.createRefreshToken(refreshTokenService, username,
                authRequestDTO.getClientName(), SignInStepGate.oneTime(signInStepGate, user));
        List<String> userPermissions = userPermissionRepository.findByUserId(user.getId()).stream()
                .map(UserPermission::getPermissionId).toList();

        String accessToken = learnerPortal
                ? jwtService.generateLearnerPortalToken(user, user.getRoles().stream().toList(), userPermissions, refreshToken.getLoginKey())
                : jwtService.generateToken(user, user.getRoles().stream().toList(), userPermissions, refreshToken.getLoginKey());

        // Register the new session (noop for institutes without limit configured). A staff
        // sign-in by someone who also learns here is left out, so it takes no learner slot.
        if (!(staffSignIn && holdsRole(user, jwtInstituteId, false))) {
            userSessionService.createSession(
                    user.getId(), jwtInstituteId,
                    accessToken, authRequestDTO.getDeviceType());
        }

        return JwtResponseDto.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken.getToken())
                .build();
    }

    /** Whether the user has a live staff role ({@code staff}) or learner role in the institute. */
    private static boolean holdsRole(User user, String instituteId, boolean staff) {
        return user.getRoles().stream()
                .anyMatch(userRole -> Objects.equals(instituteId, userRole.getInstituteId())
                        && UserRoleService.grantsAccess(userRole) && userRole.getRole() != null
                        && UserRoleService.isStaffRoleName(userRole.getRole().getName()) == staff);
    }

    public String requestWhatsAppOtp(AuthRequestDto authRequestDTO) {
        long started = System.nanoTime();
        // Validate user exists with phone number
        Optional<User> user = null;

        // Determine the user identifier strategy for the institute
        String userIdentifier = resolveUserIdentifier(authRequestDTO.getInstituteId());

        if (authRequestDTO.getClientName() != null
                && authRequestDTO.getClientName().equals(ClientNameEnum.ADMIN.name())) {
            if ("EMAIL".equalsIgnoreCase(userIdentifier)) {
                user = userRepository.findUserByPhoneWithEmailNotNull(
                        authRequestDTO.getPhoneNumber(),
                        List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_ADMIN_PORTAL);
            } else {
                user = userRepository.findUserByMobileNumberAndRoleStatusAndRoleNames(
                        authRequestDTO.getPhoneNumber(),
                        List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_ADMIN_PORTAL);
            }
        } else {
            if ("EMAIL".equalsIgnoreCase(userIdentifier)) {
                user = userRepository.findUserByPhoneWithEmailNotNull(
                        authRequestDTO.getPhoneNumber(),
                        List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL);
            } else {
                user = userRepository.findUserByMobileNumberAndRoleStatusAndRoleNames(
                        authRequestDTO.getPhoneNumber(),
                        List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                        AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL);
            }
        }

        user = PasswordOnlyAccounts.exclude(user);
        boolean uniform = UniformAuthResponses.isOn(uniformAuthResponses);
        if (user.isEmpty()) {
            UniformAuthResponses.logUnknownAccount("staff_request_whatsapp_otp");
            if (uniform) {
                uniformAuthResponses.padSince(started);
                return UniformAuthResponses.CODE_SENT;
            }
            throw new UsernameNotFoundException("No user found with phone number: " + authRequestDTO.getPhoneNumber());
        }

        // Fetch template config from admin service
        NotificationTemplateConfigDTO templateConfig = notificationService
                .getTemplateConfig("OTP_REQUEST", authRequestDTO.getInstituteId(), "WHATSAPP");

        // Send WhatsApp OTP via notification service
        WhatsAppOTPRequest whatsAppOTPRequest = WhatsAppOTPRequest.builder()
                .phoneNumber(authRequestDTO.getPhoneNumber())
                .instituteId(authRequestDTO.getInstituteId())
                .templateName(templateConfig.getTemplateName())
                .languageCode(templateConfig.getLanguageCode())
                .settingJson(templateConfig.getSettingJson())
                .build();

        assertWhatsAppOtpSent(notificationService.sendWhatsAppOtp(whatsAppOTPRequest),
                authRequestDTO.getPhoneNumber());
        if (uniform) {
            uniformAuthResponses.padSince(started);
            return UniformAuthResponses.CODE_SENT;
        }
        return "WhatsApp OTP sent to " + authRequestDTO.getPhoneNumber();
    }

    public JwtResponseDto loginViaWhatsAppOtp(AuthRequestDto authRequestDTO) {
        if (authRequestDTO.getOtp() == null || authRequestDTO.getPhoneNumber() == null) {
            throw new UsernameNotFoundException("OTP or phone number is missing");
        }
        Optional<User> user = checkWhatsAppCode(authRequestDTO, findUserForWhatsAppLogin(authRequestDTO),
                () -> new UsernameNotFoundException("Invalid or expired OTP"));
        if (user.isEmpty()) {
            // Reached only with a valid code for this number, so the answer stays as it is.
            UniformAuthResponses.logUnknownAccount("staff_login_whatsapp_otp");
            throw new VacademyException("User not found with phone number: " + authRequestDTO.getPhoneNumber());
        }
        return generateJwtResponse(authRequestDTO, user.get(), true);
    }

    /** The account with this number in the institute asked for, else the newest one with it. */
    private Optional<User> findUserForWhatsAppLogin(AuthRequestDto authRequestDTO) {
        String phone = authRequestDTO.getPhoneNumber();
        String instituteId = authRequestDTO.getInstituteId();
        boolean admin = ClientNameEnum.ADMIN.name().equals(authRequestDTO.getClientName());
        boolean needsEmail = "EMAIL".equalsIgnoreCase(resolveUserIdentifier(instituteId));
        if (StringUtils.hasText(instituteId)) {
            Optional<User> here = userRepository
                    .findLatestUserByMobileNumberAndInstitute(phone.replaceAll("[^0-9]", ""), instituteId)
                    .filter(u -> holdsRole(u, instituteId, admin))
                    .filter(u -> !needsEmail || StringUtils.hasText(u.getEmail()));
            if (here.isPresent()) {
                return here;
            }
        }
        List<String> statuses = List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name());
        List<String> roles = admin ? AuthConstants.VALID_ROLES_FOR_ADMIN_PORTAL
                : AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL;
        return needsEmail ? userRepository.findUserByPhoneWithEmailNotNull(phone, statuses, roles)
                : userRepository.findUserByMobileNumberAndRoleStatusAndRoleNames(phone, statuses, roles);
    }

    /**
     * Checks the code for the account it would open. Throws {@code wrongCode} when it is wrong. Empty
     * when it is right but came through an institute whose codes do not open this account
     * ({@link UserAccountAccessGuard#codeCarriers}): such a code proves the number, not the right to
     * open the account, and is answered as "no account here".
     */
    private Optional<User> checkWhatsAppCode(AuthRequestDto authRequestDTO, Optional<User> found,
            Supplier<? extends RuntimeException> wrongCode) {
        List<String> carriers = accountAccessGuard.codeCarriers(found.orElse(null));
        if (isRightWhatsAppCode(authRequestDTO, carriers)) {
            return found;
        }
        boolean outsider = carriers != null && !carriers.contains(authRequestDTO.getInstituteId());
        if (outsider && isRightWhatsAppCode(authRequestDTO, null)) {
            log.info("LOGIN_CODE_FROM_ANOTHER_INSTITUTE user={} institute={}", found.map(User::getId).orElse(null),
                    authRequestDTO.getInstituteId());
            return Optional.empty();
        }
        throw wrongCode.get();
    }

    private boolean isRightWhatsAppCode(AuthRequestDto authRequestDTO, List<String> carriers) {
        return Boolean.TRUE.equals(notificationService.verifyWhatsAppOTP(WhatsAppOTPVerifyRequest.builder()
                .phoneNumber(authRequestDTO.getPhoneNumber())
                .otp(authRequestDTO.getOtp())
                .forLogin(true)
                .carriers(carriers)
                .build()));
    }

    /**
     * Request WhatsApp OTP without user validation.
     * Use this for generic verification scenarios (guest checkout, lead
     * verification, etc.)
     * Reuses existing notification service flow.
     */

    /**
     * Reports a WhatsApp OTP send that the provider refused.
     *
     * The notification service answers a Meta rejection with
     * {@code {"success": false, "message": ...}} and HTTP 200 — it does not
     * throw. Both callers used to discard that and tell the caller "OTP sent",
     * so a bad template, an unregistered sender or a blocked number all looked
     * identical to success and the only symptom was a code that never arrived.
     */
    private void assertWhatsAppOtpSent(String responseBody, String phoneNumber) {
        if (responseBody == null || responseBody.isBlank()) {
            return; // Nothing to read — leave the old optimistic behaviour.
        }
        try {
            com.fasterxml.jackson.databind.JsonNode node =
                    new com.fasterxml.jackson.databind.ObjectMapper().readTree(responseBody);
            if (node.has("success") && !node.path("success").asBoolean(true)) {
                String reason = node.path("message").asText("WhatsApp provider refused the message");
                log.error("WhatsApp OTP not sent to {}: {}", phoneNumber, reason);
                throw new VacademyException("Could not send the WhatsApp code: " + reason);
            }
        } catch (VacademyException e) {
            throw e;
        } catch (Exception e) {
            // Unreadable body is not proof of failure; don't block a send over it.
            log.warn("Could not read the WhatsApp OTP response: {}", e.getMessage());
        }
    }

    public String requestGenericWhatsAppOtp(AuthRequestDto authRequestDTO) {
        if (authRequestDTO.getPhoneNumber() == null || authRequestDTO.getInstituteId() == null) {
            throw new VacademyException("Phone number and Institute ID are required");
        }

        String requestedTemplate = authRequestDTO.getTemplateName() != null
                && !authRequestDTO.getTemplateName().isBlank()
                        ? authRequestDTO.getTemplateName().trim()
                        : null;

        String templateName;
        String languageCode;
        String settingJson;

        // Try the institute's OTP config first, exactly as before. A caller that
        // names its own template (a live session's, say) still takes its
        // languageCode and settingJson from here — those describe the template's
        // PARAMETERS, and substituting a generic set would send a body-only
        // template a copy-code button it does not have, which Meta rejects.
        NotificationTemplateConfigDTO templateConfig = null;
        try {
            templateConfig = notificationService
                    .getTemplateConfig("OTP_REQUEST", authRequestDTO.getInstituteId(), "WHATSAPP");
        } catch (Exception e) {
            // Only a caller that brought its own template can proceed without one.
            // The raw error is a nested inter-service dump; the person on the login
            // screen gets a sentence they can act on, the log keeps the detail.
            if (requestedTemplate == null) {
                boolean notSetUp = e.getMessage() != null
                        && e.getMessage().contains("Notification template configuration not found");
                log.error("WhatsApp OTP for institute {} failed reading OTP_REQUEST/WHATSAPP ({}): {}",
                        authRequestDTO.getInstituteId(), notSetUp ? "not set up" : "lookup error", e.getMessage());
                throw new VacademyException(notSetUp ? WHATSAPP_OTP_NOT_SET_UP_MESSAGE : WHATSAPP_OTP_TRY_AGAIN_MESSAGE);
            }
            log.warn("No OTP_REQUEST config for institute {}; using the named template '{}' with "
                    + "standard authentication-template settings", authRequestDTO.getInstituteId(),
                    requestedTemplate);
        }

        if (templateConfig != null) {
            templateName = requestedTemplate != null ? requestedTemplate : templateConfig.getTemplateName();
            languageCode = templateConfig.getLanguageCode();
            settingJson = templateConfig.getSettingJson();
        } else {
            // No institute config at all — fall back to the fixed shape of a Meta
            // AUTHENTICATION template, which is what an OTP template always is.
            templateName = requestedTemplate;
            languageCode = authRequestDTO.getLanguageCode() != null
                    && !authRequestDTO.getLanguageCode().isBlank()
                            ? authRequestDTO.getLanguageCode().trim()
                            : DEFAULT_OTP_LANGUAGE_CODE;
            settingJson = AUTHENTICATION_TEMPLATE_SETTING_JSON;
        }

        // Send WhatsApp OTP via notification service (same as login flow)
        WhatsAppOTPRequest whatsAppOTPRequest = WhatsAppOTPRequest.builder()
                .phoneNumber(authRequestDTO.getPhoneNumber())
                .instituteId(authRequestDTO.getInstituteId())
                .templateName(templateName)
                .languageCode(languageCode)
                .settingJson(settingJson)
                // The number the screen chose (a live class or a form field), else the default.
                .senderChannelId(authRequestDTO.getWhatsappSender() != null
                        && !authRequestDTO.getWhatsappSender().isBlank()
                                ? authRequestDTO.getWhatsappSender().trim() : null)
                .build();

        assertWhatsAppOtpSent(notificationService.sendWhatsAppOtp(whatsAppOTPRequest),
                authRequestDTO.getPhoneNumber());
        return "WhatsApp OTP sent to " + authRequestDTO.getPhoneNumber();
    }

    /**
     * Verify WhatsApp OTP without user validation or JWT generation.
     * Returns true if OTP is valid, false otherwise.
     * Reuses existing notification service verification.
     */
    public boolean verifyGenericWhatsAppOtp(AuthRequestDto authRequestDTO) {
        if (authRequestDTO.getOtp() == null || authRequestDTO.getPhoneNumber() == null) {
            throw new VacademyException("OTP and phone number are required");
        }

        WhatsAppOTPVerifyRequest verifyRequest = WhatsAppOTPVerifyRequest.builder()
                .phoneNumber(authRequestDTO.getPhoneNumber())
                .otp(authRequestDTO.getOtp())
                .build();

        return notificationService.verifyWhatsAppOTP(verifyRequest);
    }

    /**
     * Verify generic WhatsApp OTP and login the user.
     * Looks up the user by phone number after OTP verification
     * and returns access + refresh tokens.
     */
    public JwtResponseDto verifyGenericWhatsAppOtpAndLogin(AuthRequestDto authRequestDTO) {
        if (authRequestDTO.getOtp() == null || authRequestDTO.getPhoneNumber() == null) {
            throw new VacademyException("OTP and phone number are required");
        }

        // Find the user behind this phone number. Prefer one who holds a role in
        // the institute being logged into: a number can front several accounts,
        // and the newest of them may have no role here at all — that mints a token
        // with empty authorities, so the login "succeeds" while the portal has
        // nowhere to send the learner. Falls back to the previous behaviour when
        // no institute was supplied or none of the accounts match it.
        String phoneDigits = authRequestDTO.getPhoneNumber().replaceAll("[^0-9]", "");
        Optional<User> userOptional = Optional.empty();
        if (authRequestDTO.getInstituteId() != null && !authRequestDTO.getInstituteId().isBlank()) {
            userOptional = userRepository.findLatestUserByMobileNumberAndInstitute(
                    phoneDigits, authRequestDTO.getInstituteId());
        }
        if (userOptional.isEmpty()) {
            userOptional = userRepository.findLatestUserByMobileNumber(phoneDigits);
        }
        userOptional = checkWhatsAppCode(authRequestDTO, userOptional,
                () -> new VacademyException("Invalid or expired OTP"));

        if (userOptional.isEmpty()) {
            // Reached only with a valid code for this number, so the answer stays as it is: the
            // phone sign-in pages use it to offer sign-up.
            UniformAuthResponses.logUnknownAccount("phone_otp_login");
            throw new VacademyException("No user found with phone number: " + authRequestDTO.getPhoneNumber());
        }

        // Learner phone-login pages send their portal's institute; refuse accounts that hold no role
        // in it. Any role counts: this login never demanded a student role, and that stays true.
        // Staff/admin callers never send it, so they are untouched. Done before any token work.
        learnerPortalAccessGuard.assertUserHasAnyRoleInPortal(authRequestDTO.getPortalInstituteId(),
                userOptional.get(),
                List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()));

        return generateJwtResponse(authRequestDTO, userOptional.get(), true);
    }

    /**
     * Resolves the user identifier strategy for the given institute.
     * Returns "EMAIL" (default) if institute is not found or user_identifier is
     * null.
     */
    private String resolveUserIdentifier(String instituteId) {
        return instituteSettingsService.getUserIdentifier(instituteId);
    }
}
