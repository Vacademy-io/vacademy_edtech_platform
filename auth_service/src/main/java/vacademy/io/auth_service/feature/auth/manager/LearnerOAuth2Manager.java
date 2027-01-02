package vacademy.io.auth_service.feature.auth.manager;

import vacademy.io.auth_service.feature.auth.service.PasswordOnlyAccounts;
import vacademy.io.auth_service.feature.util.LogMask;
import vacademy.io.auth_service.feature.second_step.service.SignInContext;
import vacademy.io.auth_service.feature.second_step.service.SignInRoute;
import vacademy.io.auth_service.feature.second_step.service.SignInStepDecision;
import vacademy.io.auth_service.feature.second_step.service.SignInStepGate;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;
import vacademy.io.auth_service.feature.user.service.UserSessionService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vacademy.io.auth_service.feature.admin_core_service.dto.InstituteSignupPolicy;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.auth.constants.AuthConstants;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.service.AuthService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;
import vacademy.io.common.auth.entity.RefreshToken;
import vacademy.io.common.auth.entity.User;
import vacademy.io.common.auth.entity.UserPermission;
import vacademy.io.common.auth.entity.UserRole;
import vacademy.io.common.auth.enums.UserRoleStatus;
import vacademy.io.common.auth.repository.UserPermissionRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;

import java.util.List;
import java.util.Optional;

@Component
public class LearnerOAuth2Manager {

    private static final Logger log = LoggerFactory.getLogger(LearnerOAuth2Manager.class);

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private RefreshTokenService refreshTokenService;

    @Autowired
    private UserRoleRepository userRoleRepository;

    @Autowired
    private UserPermissionRepository userPermissionRepository;

    @Autowired
    private AuthService authService;

    @Autowired
    private InstitutePolicyService institutePolicyService;

    @Autowired
    private LearnerAuthManager learnerAuthManager;

    @Autowired
    private InstituteSettingsService instituteSettingsService;

    @Autowired
    private UserSessionService userSessionService;

    /** Optional so unit tests built with @InjectMocks behave as switched off. */
    @Autowired(required = false)
    private SignInStepGate signInStepGate;

    public JwtResponseDto loginUserByEmail(String fullName, String email, String instituteId) throws Exception {
        return loginUserByEmail(fullName, email, instituteId, null, null);
    }

    public JwtResponseDto loginUserByEmail(String fullName, String email, String instituteId, String subjectId,
            String vendorId) throws Exception {
        log.info("Attempting OAuth2 login for email={} instituteId={}", LogMask.email(email), instituteId);

        // Determine the user identifier strategy for the institute
        String userIdentifier = resolveUserIdentifier(instituteId);

        Optional<User> userOptional;
        if ("PHONE".equalsIgnoreCase(userIdentifier)) {
            userOptional = userRepository.findUserByEmailWithPhoneNotNull(
                    email,
                    List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                    AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL);
        } else {
            userOptional = userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(
                    email,
                    List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                    AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL);
        }
        log.info("User lookup result for email {}: {}", LogMask.email(email),
                userOptional.isPresent() ? "User found" : "User not found");

        if (userOptional.isPresent()) {
            User user = userOptional.get();
            // Refused rather than treated as unknown: an unknown e-mail is signed up below.
            PasswordOnlyAccounts.refuse(user);
            log.info("User found: id={}", user.getId());

            List<UserRole> userRoles = userRoleRepository.findByUserAndStatusAndRoleName(
                    user,
                    UserRoleStatus.ACTIVE.name(),
                    "STUDENT");
            log.debug("Fetched roles for user {}: {}", user.getUsername(), userRoles);

            if (userRoles.isEmpty()) {
                log.warn("User {} exists but has no STUDENT role. Checking signup policy for institute {}",
                        user.getUsername(), instituteId);
                InstituteSignupPolicy signupPolicy = institutePolicyService.fetchSignupPolicy(instituteId);
                log.debug("Signup policy fetched for institute {}: {}", instituteId, signupPolicy);

                if (signupPolicy != null) {
                    if ("manual".equalsIgnoreCase(signupPolicy.getPasswordStrategy())) {
                        log.warn("Signup policy requires manual password strategy. Cannot auto-create STUDENT role.");
                        return null;
                    }
                    log.info("Creating user with STUDENT role as per signup policy...");
                    createUserFromPolicy(signupPolicy, fullName, email, instituteId, subjectId, vendorId);
                    return loginUserByEmail(fullName, email, instituteId, subjectId, vendorId);
                }
            }

            // Google and Apple prove the e-mail; GitHub does not, so staff are asked for the second
            // step before their other logins are touched.
            String level = SignInStepGate.oneTime(signInStepGate, user);
            if ("github".equalsIgnoreCase(vendorId)) {
                SignInStepDecision step = SignInStepGate.decide(signInStepGate, user, SignInRoute.OAUTH_GITHUB,
                        SignInContext.builder().clientName("oauth2-client").instituteId(instituteId)
                                .userType("learner").build());
                if (!step.proceeds()) {
                    return step.challenge();
                }
                level = step.level();
            }
            return finishLogin(user, instituteId, level);
        }

        log.warn("No user found for email {}. Checking signup policy for institute {}", LogMask.email(email), instituteId);
        InstituteSignupPolicy signupPolicy = institutePolicyService.fetchSignupPolicy(instituteId);
        log.debug("Signup policy fetched for institute {}: {}", instituteId, signupPolicy);

        if (signupPolicy != null) {
            if ("manual".equalsIgnoreCase(signupPolicy.getPasswordStrategy())) {
                log.warn("Signup policy requires manual password strategy. Cannot auto-create user.");
                return null;
            }
            log.info("Creating new user as per institute signup policy...");
            createUserFromPolicy(signupPolicy, fullName, email, instituteId, subjectId, vendorId);
            return loginUserByEmail(fullName, email, instituteId, subjectId, vendorId);
        }

        log.error("No user found and no valid signup policy for institute {}", instituteId);
        return null;
    }

    /**
     * Issues the session of a learner OAuth sign-in (device limit included).
     *
     * @param level how the second step was met; null = not recorded
     */
    public JwtResponseDto finishLogin(User user, String instituteId, String level) {
        refreshTokenService.beforeNewLogin(user);
        List<UserRole> userRoles = userRoleRepository.findByUserAndStatusAndRoleName(
                user,
                UserRoleStatus.ACTIVE.name(),
                "STUDENT");

        // ── SESSION LIMIT CHECK (transparent when no limit configured) ──
        Optional<java.util.List<vacademy.io.auth_service.feature.auth.dto.ActiveSessionDTO>> sessionCheck = userSessionService
                .checkSessionLimit(user.getId(), instituteId);
        if (sessionCheck.isPresent()) {
            return JwtResponseDto.builder()
                    .sessionLimitExceeded(true)
                    .activeSessions(sessionCheck.get())
                    .build();
        }
        // ── END SESSION LIMIT CHECK ──

        log.info("Generating new access & refresh tokens for user {}", user.getUsername());
        RefreshToken refreshToken = SignInStepGate.createRefreshToken(refreshTokenService, user.getUsername(),
                "oauth2-client", level);
        List<String> userPermissions = userPermissionRepository.findByUserId(user.getId())
                .stream()
                .map(UserPermission::getPermissionId)
                .toList();
        log.debug("User permissions for {}: {}", user.getUsername(), userPermissions);

        String accessToken = jwtService.generateLearnerPortalToken(user, userRoles, userPermissions, refreshToken.getLoginKey());

        // Register the new session (noop for institutes without limit configured)
        userSessionService.createSession(user.getId(), instituteId, accessToken, "WEB"); // Google login usually
                                                                                         // from Web

        JwtResponseDto response = JwtResponseDto.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken.getToken())
                .build();

        log.info("Successfully logged in user {} with new JWT tokens", user.getUsername());
        return response;
    }

    // Backward compatibility method
    private void createUserFromPolicy(InstituteSignupPolicy signupPolicy, String fullName, String email,
            String instituteId) throws Exception {
        createUserFromPolicy(signupPolicy, fullName, email, instituteId, null, null);
    }

    private void createUserFromPolicy(InstituteSignupPolicy signupPolicy, String fullName, String email,
            String instituteId, String subjectId, String vendorId) throws Exception {
        log.info("Creating user from signup policy for instituteId={} email={}", instituteId, LogMask.email(email));

        UserDTO userDTO = new UserDTO();
        userDTO.setEmail(email);
        userDTO.setFullName(fullName);

        // Check if we have all required details from policy
        boolean hasCompleteDetails = true;

        if ("email".equalsIgnoreCase(signupPolicy.getUserNameStrategy())) {
            userDTO.setUsername(email);
            log.debug("Username strategy is 'email', using the e-mail as username");
        } else {
            // If username strategy is not email, we might need additional input
            log.debug("Username strategy is not 'email', may need additional details");
            hasCompleteDetails = false;
        }

        if (signupPolicy.isAllowLearnersToCreateCourses()) {
            userDTO.setRoles(List.of("STUDENT", "TEACHER"));
            log.debug("Signup policy allows learners to create courses. Assigning roles STUDENT, TEACHER");
        } else {
            userDTO.setRoles(List.of("STUDENT"));
            log.debug("Assigning role STUDENT only");
        }

        // Check if password delivery is configured (not manual)
        boolean isPasswordDeliveryConfigured = signupPolicy.getPasswordDelivery() != null &&
                !"none".equalsIgnoreCase(signupPolicy.getPasswordDelivery());

        // Use registerLearner only if we have complete details and OAuth2 data
        if (hasCompleteDetails && instituteId != null && !instituteId.isBlank() &&
                subjectId != null && vendorId != null) {
            try {
                log.info("Using registerLearner for complete OAuth2 user setup with subjectId={} vendorId={}",
                        subjectId, vendorId);

                // Create LearnerEnrollRequestDTO for registerLearner with OAuth2 data
                LearnerEnrollRequestDTO enrollRequest = new LearnerEnrollRequestDTO();
                enrollRequest.setUser(userDTO);
                enrollRequest.setInstituteId(instituteId);
                enrollRequest.setSubjectId(subjectId);
                enrollRequest.setVendorId(vendorId);
                // learnerPackageSessionEnroll is null for OAuth2 signup

                learnerAuthManager.registerLearner(enrollRequest);
                log.info("Successfully used registerLearner for complete OAuth2 user setup");
                return; // Success - user and student entity created with OAuth2 verification

            } catch (Exception e) {
                log.warn("Failed to use registerLearner with OAuth2 data, falling back to legacy authService: {}",
                        e.getMessage());
                // Fall through to legacy method
            }
        }

        // Fallback to legacy method
        log.info("Using legacy authService.createUser method");
        authService.createUser(userDTO, instituteId, isPasswordDeliveryConfigured);
        log.info("User created successfully via legacy signup policy for email={}", LogMask.email(email));
    }

    public void signUpUser(UserDTO userDTO, String instituteId, boolean sendNotification) throws Exception {
        log.info("Manually signing up user {} for institute {} with sendNotification={}", userDTO.getEmail(),
                instituteId, sendNotification);
        authService.createUser(userDTO, instituteId, sendNotification);
        log.info("User {} signed up successfully", userDTO.getEmail());
    }

    public JwtResponseDto createUserAndLogin(String fullName, String email, String instituteId) throws Exception {
        return createUserAndLogin(fullName, email, instituteId, null, null);
    }

    public JwtResponseDto createUserAndLogin(String fullName, String email, String instituteId, String subjectId,
            String vendorId) throws Exception {
        log.info("Creating new user and logging in via OAuth2 for email={} instituteId={}", LogMask.email(email), instituteId);

        InstituteSignupPolicy signupPolicy = institutePolicyService.fetchSignupPolicy(instituteId);
        log.debug("Signup policy fetched for institute {}: {}", instituteId, signupPolicy);

        if (signupPolicy == null) {
            log.error("No signup policy found for institute {}", instituteId);
            throw new RuntimeException("Institute policy not found");
        }
        if ("manual".equalsIgnoreCase(signupPolicy.getPasswordStrategy())) {
            log.error("Manual password strategy is not allowed for OAuth2 login");
            throw new RuntimeException("Manual password strategy not allowed for OAuth2");
        }

        createUserFromPolicy(signupPolicy, fullName, email, instituteId, subjectId, vendorId);
        log.info("User created successfully. Proceeding to login...");
        return loginUserByEmail(fullName, email, instituteId);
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
