package vacademy.io.auth_service.feature.auth.manager;

import vacademy.io.auth_service.feature.auth.service.LoginMailPrivacy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.auth.constants.AuthConstants;
import vacademy.io.auth_service.feature.auth.service.PasswordOnlyAccounts;
import vacademy.io.auth_service.feature.auth.repository.PortalUserLookupRepository;
import vacademy.io.auth_service.feature.auth.service.LearnerPortalAccessGuard;
import vacademy.io.auth_service.feature.auth.service.LoginAttemptLimiter;
import vacademy.io.auth_service.feature.auth.service.UniformAuthResponses;
import vacademy.io.auth_service.feature.auth.service.TrustedLoginEligibility;
import vacademy.io.auth_service.feature.auth.dto.ActiveSessionDTO;
import vacademy.io.auth_service.feature.auth.dto.AuthRequestDto;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.enums.ClientNameEnum;
import vacademy.io.auth_service.feature.auth.service.AuthService;
import vacademy.io.auth_service.feature.auth.service.CheckedLogin;
import vacademy.io.auth_service.feature.user.service.MembershipRuleModes.LoginUse;
import vacademy.io.auth_service.feature.user.service.UserAccountAccessGuard;
import vacademy.io.auth_service.feature.user.service.UserSessionService;

import vacademy.io.auth_service.feature.institute.InstituteInfoDTO;
import vacademy.io.auth_service.feature.institute.InstituteInternalService;
import vacademy.io.auth_service.feature.institute.service.InstituteSettingsService;
import vacademy.io.auth_service.feature.notification.service.NotificationEmailBody;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.admin_core_service.dto.InstituteSignupPolicy;
import vacademy.io.auth_service.feature.admin_core_service.service.InstitutePolicyService;
import vacademy.io.auth_service.feature.login_link.service.LoginCodeService;
import vacademy.io.common.auth.dto.RefreshTokenRequestDTO;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.institute.InstituteChoice;
import vacademy.io.common.institute.OriginInstituteResolver;
import vacademy.io.common.auth.dto.learner.LearnerEnrollResponseDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.learner.UserWithJwtDTO;
import vacademy.io.common.auth.entity.*;
import vacademy.io.common.auth.enums.UserRoleStatus;
import vacademy.io.common.auth.repository.RoleRepository;
import vacademy.io.common.auth.repository.UserPermissionRepository;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.auth.repository.UserRoleRepository;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.auth.service.RefreshTokenService;
import vacademy.io.common.auth.service.UserRoleService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.notification.dto.GenericEmailRequest;
import vacademy.io.common.notification.dto.EmailOTPRequest;
import vacademy.io.common.exceptions.ExpiredTokenException;
import vacademy.io.common.core.internal_api_wrapper.InternalClientUtils;
import vacademy.io.common.common.dto.CustomFieldValueDTO;
import org.springframework.web.client.RestTemplate;

import vacademy.io.auth_service.feature.second_step.service.SignInContext;
import vacademy.io.auth_service.feature.second_step.service.SignInRoute;
import vacademy.io.auth_service.feature.second_step.service.SignInStepDecision;
import vacademy.io.auth_service.feature.second_step.service.SignInStepGate;

import java.util.*;

@Component
public class LearnerAuthManager {

        private static final Logger log = LoggerFactory.getLogger(LearnerAuthManager.class);

        @Autowired
        private LoginAttemptLimiter loginAttemptLimiter;

        @Autowired
        UserRepository userRepository;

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
        AuthService authService;

        @Autowired
        private InternalClientUtils internalClientUtils;

        @Autowired
        private InstitutePolicyService institutePolicyService;

        @Autowired
        private LoginCodeService loginCodeService;

        @Value("${admin.core.service.base_url}")
        private String adminCoreServiceBaseUrl;

        @Value("${spring.application.name}")
        private String applicationName;

        @Autowired
        private NotificationService notificationService;

        @Autowired
        private UserSessionService userSessionService;

        @Autowired
        private RoleRepository roleRepository;

        @Autowired
        private UserPermissionRepository userPermissionRepository;

        @Autowired
        private InstituteInternalService instituteInternalService;

        @Autowired
        private InstituteSettingsService instituteSettingsService;

        @Autowired
        private LearnerPortalAccessGuard learnerPortalAccessGuard;

        @Autowired
        private PortalUserLookupRepository portalUserLookupRepository;

        @Autowired
        private TrustedLoginEligibility trustedLoginEligibility;

        @Autowired
        private UserAccountAccessGuard accountAccessGuard;

        /** Optional so unit tests built with @InjectMocks behave as switched off. */
        @Autowired(required = false)
        private UniformAuthResponses uniformAuthResponses;

        /** Optional for the same reason: absent = the second sign-in step is off. */
        @Autowired(required = false)
        private SignInStepGate signInStepGate;

        /**
         * {@code security.register-existing-learner.mode}: what the public register form does when
         * the e-mail or phone already belongs to a plain learner account. {@code enforce} (default)
         * enrolls but answers {@code account_exists} with no tokens, so the learner signs in with
         * their own password or OTP. {@code log} signs in as it once did and writes
         * {@code REGISTER_EXISTING_LEARNER_SIGNED_IN}.
         */
        @Value("${security.register-existing-learner.mode:enforce}")
        private String registerExistingLearnerMode = "enforce";

        public JwtResponseDto registerLearner(LearnerEnrollRequestDTO learnerEnrollRequestDTO) {
                if (learnerEnrollRequestDTO == null) {
                        throw new VacademyException("Invalid Request");
                }

                UserDTO userDTO = learnerEnrollRequestDTO.getUser();
                if (userDTO == null) {
                        throw new VacademyException("User details are missing");
                }

                String instituteId = learnerEnrollRequestDTO.getInstituteId();
                log.debug("registerLearner invoked: instituteId={}, subjectId={}, vendorId={}, hasPackageEnroll={}, userEmailPresent={}",
                                instituteId,
                                learnerEnrollRequestDTO.getSubjectId(),
                                learnerEnrollRequestDTO.getVendorId(),
                                learnerEnrollRequestDTO.getLearnerPackageSessionEnroll() != null,
                                userDTO.getEmail() != null);
                AuthService.AccountResult account;
                // Custom field values sent with the enrollment, for the username strategy.
                if (learnerEnrollRequestDTO.getLearnerPackageSessionEnroll() != null) {
                        userDTO.setUsernameFieldValues(CustomFieldValueDTO.toValueMap(
                                        learnerEnrollRequestDTO.getLearnerPackageSessionEnroll().getCustomFieldValues()));
                }

                // Check institute policy if instituteId is provided
                if (instituteId != null && !instituteId.isBlank()) {
                        InstituteSignupPolicy signupPolicy = institutePolicyService.fetchSignupPolicy(instituteId);
                        log.debug("Fetched signup policy for instituteId={}: passwordStrategy={}, passwordDelivery={}, usernameStrategy={}, allowLearnersToCreateCourses={}",
                                        instituteId,
                                        signupPolicy != null ? signupPolicy.getPasswordStrategy() : null,
                                        signupPolicy != null ? signupPolicy.getPasswordDelivery() : null,
                                        signupPolicy != null ? signupPolicy.getUserNameStrategy() : null,
                                        signupPolicy != null && signupPolicy.isAllowLearnersToCreateCourses());
                        if (signupPolicy != null && signupPolicy.getUserNameStrategy() != null
                                        && signupPolicy.getUserNameStrategy().equalsIgnoreCase("email")) {
                                if (userDTO.getEmail() != null) {
                                        log.debug("usernameStrategy=email and email present. Setting username to email");
                                        userDTO.setUsername(userDTO.getEmail());
                                }
                        }
                        boolean deliverPassword = signupPolicy != null
                                        && signupPolicy.getPasswordDelivery() != null
                                        && !signupPolicy.getPasswordDelivery().equalsIgnoreCase("none");
                        boolean isOauth2Signup = learnerEnrollRequestDTO.getSubjectId() != null
                                        && learnerEnrollRequestDTO.getVendorId() != null;
                        log.debug("Resolved deliverPassword={} (policy), isOauth2Signup={}", deliverPassword,
                                        isOauth2Signup);

                        // user = authService.createUser(userDTO, instituteId, deliverPassword);
                        account = authService.createOrGetLearnerForSelfSignup(userDTO, instituteId, deliverPassword);
                        log.debug("User createUser completed: userId={}, username={} (may be null if creation failed)",
                                        account != null && account.user() != null ? account.user().getId() : null,
                                        account != null && account.user() != null ? account.user().getUsername() : null);
                } else {
                        log.debug("No instituteId provided. Creating user with notifications enabled by default");
                        // user = authService.createUser(userDTO, null, true);
                        account = authService.createOrGetLearnerForSelfSignup(userDTO, instituteId, true);
                        log.debug("User createUser (no institute) completed: userId={}, username={}",
                                        account != null && account.user() != null ? account.user().getId() : null,
                                        account != null && account.user() != null ? account.user().getUsername() : null);
                }

                User user = account != null ? account.user() : null;
                // The id handed on below is that of the account this call found or created, or none:
                // never one the request itself carries.
                userDTO.setId(user != null ? user.getId() : null);
                if (user != null) {
                        userDTO.setUsername(user.getUsername());
                }

                if (learnerEnrollRequestDTO.getLearnerPackageSessionEnroll() != null) {
                        log.debug("Proceeding with learner package session enroll via internal API: {}",
                                        AuthConstants.LEARNER_ENROLL_PATH);
                        ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                                        applicationName, HttpMethod.POST.name(),
                                        adminCoreServiceBaseUrl, AuthConstants.LEARNER_ENROLL_PATH,
                                        learnerEnrollRequestDTO);

                        try {
                                new ObjectMapper().readValue(response.getBody(),
                                                new TypeReference<LearnerEnrollResponseDTO>() {
                                                });
                        } catch (JsonProcessingException e) {
                                throw new VacademyException(HttpStatus.INTERNAL_SERVER_ERROR,
                                                "Failed to register learner: " + e.getMessage());
                        }
                } else {
                        log.debug("Proceeding with open add-learner via internal API: {}",
                                        AuthConstants.ADD_LEARNER);
                        ResponseEntity<String> response = internalClientUtils.makeHmacRequest(
                                        applicationName, HttpMethod.POST.name(),
                                        adminCoreServiceBaseUrl, AuthConstants.ADD_LEARNER,
                                        userDTO);

                        // Response might be null, handle gracefully
                        String responseInstituteId = (response != null) ? response.getBody() : null;
                        log.debug("add-learner response body instituteId={}", responseInstituteId);

                        // No package-session enrollment means this signup would otherwise be
                        // invisible to the institute admin (the learner list requires an
                        // enrollment row). Surface it as a lead instead. Best-effort: a
                        // failure here must never break signup.
                        if (StringUtils.hasText(instituteId) && user != null) {
                                try {
                                        Map<String, String> leadBody = Map.of(
                                                        "userId", user.getId(),
                                                        "instituteId", instituteId,
                                                        "name", user.getFullName() != null ? user.getFullName() : "",
                                                        "email", user.getEmail() != null ? user.getEmail() : "",
                                                        "mobile", user.getMobileNumber() != null
                                                                        ? user.getMobileNumber()
                                                                        : "");
                                        internalClientUtils.makeHmacRequest(applicationName, HttpMethod.POST.name(),
                                                        adminCoreServiceBaseUrl, AuthConstants.SELF_SIGNUP_LEAD_PATH,
                                                        leadBody);
                                } catch (Exception e) {
                                        log.warn("Self-signup lead capture failed (non-blocking) for userId={}: {}",
                                                        user.getId(), e.getMessage());
                                }
                        }
                }

                // An account that already existed and holds staff/admin access (or is a
                // super-admin) is enrolled above as usual, but is not signed in from this public
                // form, and its OAuth link is left as it is: it signs in with its own password or
                // OTP. Checked after the enrollment so a paid enrollment is never lost to it.
                // No form signs a platform account in: it opens with its password.
                boolean withholdSession = PasswordOnlyAccounts.includes(user);
                if (account != null && !account.created() && user != null) {
                        List<String> nonLearnerAccess;
                        try {
                                nonLearnerAccess = trustedLoginEligibility.nonLearnerAccess(user);
                        } catch (Exception e) {
                                // Fail open: an infrastructure error must never cost an ordinary
                                // learner the sign-in this form has always given.
                                log.error("REGISTER_EXISTING_ACCOUNT_CHECK_FAILED: user={} (treated as a learner account): {}",
                                                user.getId(), e.getMessage());
                                nonLearnerAccess = List.of();
                        }
                        if (!nonLearnerAccess.isEmpty()) {
                                withholdSession = true;
                                log.info("REGISTER_EXISTING_ACCOUNT_NO_SESSION: user={} roles={}", user.getId(),
                                                nonLearnerAccess);
                        } else {
                                // subject_id and vendor_id come from the body, and a provider's id for
                                // a person is no secret: naming one is counted but proves nothing. A
                                // learner whose provider really answered is signed in by its callback.
                                boolean providerClaimed = learnerEnrollRequestDTO.getSubjectId() != null
                                                && learnerEnrollRequestDTO.getVendorId() != null;
                                if (isEnforcing(registerExistingLearnerMode)) {
                                        withholdSession = true;
                                        log.info("REGISTER_EXISTING_LEARNER_NO_SESSION: user={} institute={} provider_claimed={}",
                                                        user.getId(), instituteId, providerClaimed);
                                } else {
                                        log.info("REGISTER_EXISTING_LEARNER_SIGNED_IN: user={} institute={} provider_claimed={}",
                                                        user.getId(), instituteId, providerClaimed);
                                }
                        }
                }

                // Which e-mail a provider identity belongs to is not recorded here: only the
                // provider's own answer may (CustomOAuth2SuccessHandler, AppleNativeAuthController).
                if (withholdSession) {
                        return JwtResponseDto.builder().accountExists(true).build();
                }

                RefreshToken refreshToken = refreshTokenService.createRefreshToken(
                                (user != null) ? user.getUsername() : null,
                                "VACADEMY-WEB");

                JwtResponseDto jwt = authService.generateJwtTokenForUser(
                                user,
                                refreshToken,
                                (user != null && user.getRoles() != null) ? user.getRoles().stream().toList()
                                                : List.of());
                log.debug("Generated JWT for userId={} (access token omitted)", user != null ? user.getId() : null);
                return jwt;
        }

        static boolean isEnforcing(String mode) {
                return mode != null && "enforce".equalsIgnoreCase(mode.trim());
        }

        public void sendWelcomeMailToUser(User user) {
                // Drives both the sender address and the branding below, so an arbitrary role
                // would welcome a learner in the wrong institute's name.
                String instituteId = InstituteChoice.forUser(originInstituteResolver, user);
                InstituteInfoDTO instituteInfoDTO = null;
                String instituteName = "Vacademy"; // Default fallback
                String theme = "#333333"; // neutral when the institute has no theme code
                String learnerLoginUrl = "https://dash.vacademy.io";
                if (StringUtils.hasText(instituteId)) {
                        instituteInfoDTO = instituteInternalService.getInstituteByInstituteId(instituteId);
                        if (instituteInfoDTO.getInstituteName() != null)
                                instituteName = instituteInfoDTO.getInstituteName();
                        if (instituteInfoDTO.getInstituteThemeCode() != null)
                                theme = instituteInfoDTO.getInstituteThemeCode();
                        if (instituteInfoDTO.getLearnerPortalUrl() != null)
                                learnerLoginUrl = instituteInfoDTO.getLearnerPortalUrl();
                }

                GenericEmailRequest emailRequest = new GenericEmailRequest();
                emailRequest.setTo(user.getEmail());
                emailRequest.setSubject("Welcome to " + instituteName);
                emailRequest.setBody(NotificationEmailBody.createWelcomeEmailBody(instituteName, user.getFullName(),
                                user.getUsername(), PasswordOnlyAccounts.passwordForMail(user), learnerLoginUrl, theme));
                notificationService.sendGenericHtmlMailViaUnified(emailRequest, instituteId,
                                LoginMailPrivacy.appliesTo(user));
        }

        /**
         * Resolves the identifier a learner typed into the username field to a canonical
         * username. Username is unique, so a direct match wins. Otherwise, if the input
         * looks like an email, the matching account is found by email — and because email
         * is NOT unique, candidates are disambiguated by the supplied password (preferring
         * an account in the requested institute, then the most recent). If nothing matches,
         * the original input is returned unchanged so authentication fails as before.
         */
        private String resolveLoginUsername(String identifier, String password, String instituteId) {
                if (!StringUtils.hasText(identifier) || !identifier.contains("@")) {
                        return identifier;
                }
                if (userRepository.findByUsername(identifier).isPresent()) {
                        return identifier;
                }
                List<User> passwordMatches = userRepository.findUserDetailsByEmail(identifier).stream()
                                .filter(u -> password != null && password.equals(u.getPassword()))
                                .toList();
                if (passwordMatches.isEmpty()) {
                        return identifier;
                }
                if (StringUtils.hasText(instituteId)) {
                        for (User candidate : passwordMatches) {
                                boolean inInstitute = userRoleRepository
                                                .findUserRolesByUserIdAndStatusesAndRoleNames(candidate.getId(),
                                                                List.of(UserRoleStatus.ACTIVE.name(),
                                                                                UserRoleStatus.INVITED.name()),
                                                                AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL)
                                                .stream()
                                                .anyMatch(role -> instituteId.equals(role.getInstituteId()));
                                if (inInstitute) {
                                        return candidate.getUsername();
                                }
                        }
                }
                // findUserDetailsByEmail is ordered by created_at desc → first is most recent
                return passwordMatches.get(0).getUsername();
        }

        public JwtResponseDto loginUser(AuthRequestDto authRequestDTO) {
                // Learners frequently type their email into the username field. Username is
                // unique, so it is tried first; if the input is an email that maps to an
                // account, resolve it to that account's real username before authenticating.
                // Counted against what was typed: the e-mail lookup below also compares passwords.
                String typedName = authRequestDTO.getUserName();
                loginAttemptLimiter.checkAllowed(typedName);
                String userName = resolveLoginUsername(typedName,
                                authRequestDTO.getPassword(), authRequestDTO.getInstituteId());
                String password = authRequestDTO.getPassword();

                Authentication authentication;
                try {
                        authentication = authenticationManager.authenticate(CheckedLogin.request(
                                        authRequestDTO.getInstituteId(), userName, password));
                } catch (BadCredentialsException | UsernameNotFoundException e) {
                        loginAttemptLimiter.recordFailure(typedName);
                        // Already the same "Bad credentials" for an unknown username and a wrong
                        // password (DaoAuthenticationProvider hides the difference); only counted here.
                        logIfUnknownUsername(userName, "learner_password_login");
                        throw e;
                }

                if (!authentication.isAuthenticated())
                        throw new UsernameNotFoundException("Invalid user request!");
                loginAttemptLimiter.recordSuccess(typedName);

                User user = userRepository.findByUsername(userName)
                                .orElseThrow(() -> new UsernameNotFoundException("Invalid user request!"));
                CheckedLogin.requireSameAccount(authentication, user);

                // Checked before the old refresh tokens are wiped: a refused login must not log the
                // real owner out.
                learnerPortalAccessGuard.assertUserBelongsToPortal(authRequestDTO.getPortalInstituteId(),
                                user.getId(), List.of(UserRoleStatus.ACTIVE.name()));

                SignInContext ctx = SignInContext.builder().clientName(authRequestDTO.getClientName())
                                .instituteId(authRequestDTO.getInstituteId())
                                .portalInstituteId(authRequestDTO.getPortalInstituteId())
                                .deviceType(authRequestDTO.getDeviceType()).userName(userName).build();
                // Staff signing in here are asked for the second step before anything changes:
                // the other logins stay, and the device limit is checked once it is passed.
                SignInStepDecision step = SignInStepGate.decide(signInStepGate, user, SignInRoute.LEARNER_PASSWORD,
                                ctx);
                if (!step.proceeds()) {
                        return step.challenge();
                }
                return finishPasswordLogin(user, ctx, step.level());
        }

        /**
         * Issues the session of a learner password sign-in whose credentials (and second step, when
         * one was asked) have been checked. Applies the device limit.
         *
         * @param level how the second step was met; null when the step is off
         */
        public JwtResponseDto finishPasswordLogin(User user, SignInContext ctx, String level) {
                String userName = ctx.getUserName() != null ? ctx.getUserName() : user.getUsername();
                refreshTokenService.beforeNewLogin(user);

                List<UserRole> roles = userRoleRepository.findUserRolesByUserIdAndStatusesAndRoleNames(user.getId(),
                                List.of(UserRoleStatus.ACTIVE.name()), AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL);
                if (roles.isEmpty())
                        throw new UsernameNotFoundException("Invalid user request!");

                // Resolve instituteId: use request value, or single-institute fallback
                String instituteId = ctx.getInstituteId();
                if (instituteId == null || instituteId.isBlank()) {
                        // Count distinct institutes from user roles
                        java.util.Set<String> instituteIds = roles.stream()
                                        .map(UserRole::getInstituteId)
                                        .filter(id -> id != null && !id.isBlank())
                                        .collect(java.util.stream.Collectors.toSet());
                        if (instituteIds.size() == 1) {
                                instituteId = instituteIds.iterator().next();
                        }
                        // If multiple institutes → instituteId stays null → skip session check
                        // Session will be checked when user selects an institute
                }

                // ── SESSION LIMIT CHECK (skip for multi-institute — checked at institute selection) ──
                if (instituteId != null) {
                        Optional<List<ActiveSessionDTO>> sessionCheck = userSessionService.checkSessionLimit(
                                        user.getId(), instituteId);
                        if (sessionCheck.isPresent()) {
                                return JwtResponseDto.builder()
                                                .sessionLimitExceeded(true)
                                                .activeSessions(sessionCheck.get())
                                                .build();
                        }
                }
                // ── END SESSION LIMIT CHECK ──

                List<String> permissions = userPermissionRepository.findByUserId(user.getId()).stream()
                                .map(UserPermission::getPermissionId).toList();

                RefreshToken refreshToken = SignInStepGate.createRefreshToken(refreshTokenService, userName,
                                ctx.getClientName(), level);

                String accessToken = jwtService.generateLearnerPortalToken(user, user.getRoles().stream().toList(),
                                permissions, refreshToken.getLoginKey());

                // Register the new session (only for single-institute; multi-institute done at selection)
                if (instituteId != null) {
                        userSessionService.createSession(
                                        user.getId(), instituteId,
                                        accessToken, ctx.getDeviceType());
                }

                return JwtResponseDto.builder()
                                .accessToken(accessToken)
                                .refreshToken(refreshToken.getToken())
                                .build();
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
                // Deliberately the CALLER-SUPPLIED institute, never the host-resolved fallback used
                // for the mail below: this selects the lookup query, and an institute configured as
                // PHONE resolves to findUserByEmailWithPhoneNotNull. Letting the fallback reach here
                // would move portals that currently answer as EMAIL (because the caller sent no
                // institute) onto the PHONE path and lock out users with no mobile number on file.
                String userIdentifier = resolveUserIdentifier(authRequestDTO.getInstituteId());

                if (authRequestDTO.getClientName() != null
                                && authRequestDTO.getClientName().equals(ClientNameEnum.ADMIN.name())) {
                        if ("PHONE".equalsIgnoreCase(userIdentifier)) {
                                user = userRepository.findUserByEmailWithPhoneNotNull(
                                                authRequestDTO.getEmail(),
                                                List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                                                AuthConstants.VALID_ROLES_FOR_ADMIN_PORTAL);
                        } else {
                                user = userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(
                                                authRequestDTO.getEmail(),
                                                List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                                                AuthConstants.VALID_ROLES_FOR_ADMIN_PORTAL);
                        }
                } else {
                        if ("PHONE".equalsIgnoreCase(userIdentifier)) {
                                user = userRepository.findUserByEmailWithPhoneNotNull(
                                                authRequestDTO.getEmail(),
                                                List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                                                AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL);
                        } else {
                                user = userRepository.findMostRecentUserByEmailAndRoleStatusAndRoleNames(
                                                authRequestDTO.getEmail(),
                                                List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                                                AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL);
                        }
                }

                user = PasswordOnlyAccounts.exclude(user);
                boolean uniform = UniformAuthResponses.isOn(uniformAuthResponses);
                if (user.isEmpty()) {
                        UniformAuthResponses.logUnknownAccount("learner_request_otp");
                        if (!uniform)
                                throw new UsernameNotFoundException("User not found!");
                } else {
                        notificationService.sendOtp(makeOtp(authRequestDTO.getEmail()),
                                        resolveInstituteIdForMail(authRequestDTO));
                }
                if (uniform) {
                        uniformAuthResponses.padSince(started);
                        return UniformAuthResponses.CODE_SENT;
                }
                return "OTP sent to " + authRequestDTO.getEmail();
        }

        /**
         * An email can front several accounts, one per institute, and the lookups above take the
         * newest of them across all institutes. On a white-label portal the learner's own account
         * is the one in that institute, so prefer it; otherwise keep what the caller found.
         */
        private User preferPortalAccount(AuthRequestDto authRequestDTO, User found, String userIdentifier) {
                String portalInstituteId = authRequestDTO.getPortalInstituteId();
                if ("PHONE".equalsIgnoreCase(userIdentifier)
                                || !learnerPortalAccessGuard.appliesTo(portalInstituteId)) {
                        return found;
                }
                return portalUserLookupRepository
                                .findMostRecentByEmailInInstitute(authRequestDTO.getEmail(), portalInstituteId,
                                                List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()),
                                                AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL)
                                .orElse(found);
        }

        public JwtResponseDto loginViaOtp(AuthRequestDto authRequestDTO) {
                if (authRequestDTO.getOtp() == null)
                        throw new UsernameNotFoundException("Invalid OTP!");

                boolean isValid = notificationService.verifyOTP(
                                EmailOTPRequest.builder().otp(authRequestDTO.getOtp()).to(authRequestDTO.getEmail())
                                                .forLogin(true).build());
                if (!isValid)
                        throw new UsernameNotFoundException("Invalid OTP!");

                // Determine the user identifier strategy for the institute
                String userIdentifier = resolveUserIdentifier(authRequestDTO.getInstituteId());

                User user;
                if ("PHONE".equalsIgnoreCase(userIdentifier)) {
                        user = userRepository
                                        .findUserByEmailWithPhoneNotNull(authRequestDTO.getEmail(),
                                                        List.of(UserRoleStatus.ACTIVE.name(),
                                                                        UserRoleStatus.INVITED.name()),
                                                        AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL)
                                        .orElseThrow(() -> unknownAfterCode());
                } else {
                        user = userRepository
                                        .findMostRecentUserByEmailAndRoleStatusAndRoleNames(authRequestDTO.getEmail(),
                                                        List.of(UserRoleStatus.ACTIVE.name(),
                                                                        UserRoleStatus.INVITED.name()),
                                                        AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL)
                                        .orElseThrow(() -> unknownAfterCode());
                }

                user = preferPortalAccount(authRequestDTO, user, userIdentifier);
                PasswordOnlyAccounts.refuse(user);
                learnerPortalAccessGuard.assertUserBelongsToPortal(authRequestDTO.getPortalInstituteId(),
                                user.getId(), List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()));

                // Resolve instituteId from request or user's roles
                String otpInstituteId = authRequestDTO.getInstituteId();
                if (otpInstituteId == null || otpInstituteId.isBlank()) {
                        List<UserRole> userRoles = user.getRoles().stream().toList();
                        if (!userRoles.isEmpty()) otpInstituteId = userRoles.get(0).getInstituteId();
                }

                // ── SESSION LIMIT CHECK (transparent when no limit configured) ──
                Optional<List<ActiveSessionDTO>> sessionCheck = userSessionService.checkSessionLimit(user.getId(),
                                otpInstituteId);
                if (sessionCheck.isPresent()) {
                        return JwtResponseDto.builder()
                                        .sessionLimitExceeded(true)
                                        .activeSessions(sessionCheck.get())
                                        .build();
                }
                // ── END SESSION LIMIT CHECK ──
                useCode(authRequestDTO);
                refreshTokenService.beforeNewLogin(user);

                List<String> permissions = userPermissionRepository.findByUserId(user.getId()).stream()
                                .map(UserPermission::getPermissionId).toList();
                // An e-mailed code is already a one-time proof: no second step.
                RefreshToken refreshToken = SignInStepGate.createRefreshToken(refreshTokenService,
                                user.getUsername(), authRequestDTO.getClientName(),
                                SignInStepGate.oneTime(signInStepGate, user));

                String accessToken = jwtService.generateLearnerPortalToken(user, user.getRoles().stream().toList(),
                                permissions, refreshToken.getLoginKey());

                // Register the new session (noop for institutes without limit configured)
                userSessionService.createSession(
                                user.getId(), otpInstituteId,
                                accessToken, authRequestDTO.getDeviceType());

                return JwtResponseDto.builder()
                                .accessToken(accessToken)
                                .refreshToken(refreshToken.getToken())
                                .build();
        }

        /**
         * One code, one sign-in: not reached when the session limit stopped it, so that retry still works.
         * Comes before the old refresh tokens are dropped, so a form sent twice cannot drop the new one.
         */
        private void useCode(AuthRequestDto authRequestDTO) {
                if (notificationService.emailOtpAlreadyUsed(authRequestDTO.getEmail(), authRequestDTO.getOtp()))
                        throw new UsernameNotFoundException("Invalid OTP!");
        }

        /**
         * Reached only with a valid code for the email, so the answer stays as it is; only counted.
         */
        private static VacademyException unknownAfterCode() {
                UniformAuthResponses.logUnknownAccount("learner_otp_login");
                return new VacademyException("User not found!!!");
        }

        public JwtResponseDto refreshToken(RefreshTokenRequestDTO refreshTokenRequestDTO) {
                return refreshTokenService.findByToken(refreshTokenRequestDTO.getToken())
                                .map(refreshTokenService::verifyExpiration)
                                .map(found -> {
                                        User user = found.getUserInfo();
                                        List<UserRole> roles = user.getRoles().stream().toList();
                                        // As in AuthManager#refreshToken: no role that still grants access in any
                                        // institute, no renewal. An account without role rows keeps renewing.
                                        // Read here, because User#getRoles leaves the ended rows out.
                                        List<UserRole> everyRole = userRoleRepository.findByUser(user);
                                        if (!everyRole.isEmpty()
                                                        && everyRole.stream().noneMatch(UserRoleService::grantsAccess)) {
                                                throw new ExpiredTokenException(
                                                                "Your access has been removed. Please contact your institute.");
                                        }
                                        List<String> permissions = userPermissionRepository.findByUserId(user.getId())
                                                        .stream()
                                                        .map(UserPermission::getPermissionId).toList();
                                        // A login the device limit counts stays that one learner portal login.
                                        boolean counted = userSessionService.countsTowardsLimit(found.getLoginKey());
                                        RefreshToken login = refreshTokenRequestDTO.isSeparate() && !counted
                                                        ? refreshTokenService.branch(found)
                                                        : refreshTokenService.renew(found, refreshTokenRequestDTO.getToken());
                                        String accessToken = counted
                                                        ? jwtService.generateLearnerPortalToken(user, roles, permissions, login.getLoginKey())
                                                        : jwtService.generateToken(user, roles, permissions, login.getLoginKey());
                                        // Always send a refresh token: the learner app stores
                                        // response.refreshToken, and a missing one would wipe its copy.
                                        return JwtResponseDto.builder()
                                                        .accessToken(accessToken)
                                                        .refreshToken(login.getToken())
                                                        .build();
                                })
                                .orElseThrow(() -> new ExpiredTokenException(
                                                "Refresh token is expired. Please log in again."));
        }

        /**
         * The institute whose sender address and branding the OTP mail should carry: the one the
         * caller supplied, or — when they supplied none — whichever institute owns the host the
         * request came from. See {@link OriginInstituteResolver} for why the fallback exists and
         * why it can only ever return null on failure.
         *
         * <p>Scoped to the mail on purpose. The fallback is a good enough guess to brand an email
         * correctly and NOT good enough to change who can log in, so it is resolved here at the
         * point of sending rather than where the authentication path would see it.
         */
        private String resolveInstituteIdForMail(AuthRequestDto authRequestDTO) {
                if (StringUtils.hasText(authRequestDTO.getInstituteId())) {
                        return authRequestDTO.getInstituteId();
                }
                return originInstituteResolver.resolveInstituteId();
        }

        private EmailOTPRequest makeOtp(String email) {
                return EmailOTPRequest.builder()
                                .to(email)
                                .service("auth-service")
                                .subject("OTP Verification")
                                .name("User")
                                .build();
        }

        public JwtResponseDto loginViaOtpForTenDays(AuthRequestDto authRequestDTO) {
                if (authRequestDTO.getOtp() == null)
                        throw new UsernameNotFoundException("Invalid OTP!");

                boolean isValid = notificationService.verifyOTP(
                                EmailOTPRequest.builder().otp(authRequestDTO.getOtp()).to(authRequestDTO.getEmail())
                                                .forLogin(true).build());
                if (!isValid)
                        throw new UsernameNotFoundException("Invalid OTP!");

                // Determine the user identifier strategy for the institute
                String userIdentifier = resolveUserIdentifier(authRequestDTO.getInstituteId());

                User user;
                if ("PHONE".equalsIgnoreCase(userIdentifier)) {
                        user = userRepository
                                        .findUserByEmailWithPhoneNotNull(authRequestDTO.getEmail(),
                                                        List.of(UserRoleStatus.ACTIVE.name(),
                                                                        UserRoleStatus.INVITED.name()),
                                                        AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL)
                                        .orElseThrow(() -> unknownAfterCode());
                } else {
                        user = userRepository
                                        .findMostRecentUserByEmailAndRoleStatusAndRoleNames(authRequestDTO.getEmail(),
                                                        List.of(UserRoleStatus.ACTIVE.name(),
                                                                        UserRoleStatus.INVITED.name()),
                                                        AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL)
                                        .orElseThrow(() -> unknownAfterCode());
                }

                user = preferPortalAccount(authRequestDTO, user, userIdentifier);
                PasswordOnlyAccounts.refuse(user);
                learnerPortalAccessGuard.assertUserBelongsToPortal(authRequestDTO.getPortalInstituteId(),
                                user.getId(), List.of(UserRoleStatus.ACTIVE.name(), UserRoleStatus.INVITED.name()));

                // Resolve instituteId from request or user's roles
                String tenDayInstituteId = authRequestDTO.getInstituteId();
                if (tenDayInstituteId == null || tenDayInstituteId.isBlank()) {
                        List<UserRole> userRoles = user.getRoles().stream().toList();
                        if (!userRoles.isEmpty()) tenDayInstituteId = userRoles.get(0).getInstituteId();
                }

                // ── SESSION LIMIT CHECK (transparent when no limit configured) ──
                Optional<List<ActiveSessionDTO>> sessionCheck = userSessionService.checkSessionLimit(user.getId(),
                                tenDayInstituteId);
                if (sessionCheck.isPresent()) {
                        return JwtResponseDto.builder()
                                        .sessionLimitExceeded(true)
                                        .activeSessions(sessionCheck.get())
                                        .build();
                }
                // ── END SESSION LIMIT CHECK ──
                useCode(authRequestDTO);
                refreshTokenService.beforeNewLogin(user);

                List<String> permissions = userPermissionRepository.findByUserId(user.getId()).stream()
                                .map(UserPermission::getPermissionId).toList();
                // An e-mailed code is already a one-time proof: no second step.
                RefreshToken refreshToken = SignInStepGate.createRefreshToken(refreshTokenService,
                                user.getUsername(), authRequestDTO.getClientName(),
                                SignInStepGate.oneTime(signInStepGate, user));

                String accessToken = jwtService.generateLearnerPortalToken(user, user.getRoles().stream().toList(),
                                permissions, 10, refreshToken.getLoginKey());

                // Register the new session (noop for institutes without limit configured)
                userSessionService.createSession(
                                user.getId(), tenDayInstituteId,
                                accessToken, authRequestDTO.getDeviceType());

                return JwtResponseDto.builder()
                                .accessToken(accessToken)
                                .refreshToken(refreshToken.getToken())
                                .build();
        }

        /** A learner's session for an institute whose own proof of who they are has been checked. */
        public UserWithJwtDTO generateTokenForUserByUserId(String userId, String instituteId) {
                return newLearnerSession(learnerToSignIn(userId, instituteId));
        }

        /**
         * A learner's session that one of our services opens for an institute: for its staff, for a
         * guardian, or right after a sign-up. The session reaches every institute the learner belongs
         * to, so it is refused where the login is kept back ({@link UserAccountAccessGuard#loginsKeptFrom}).
         *
         * @param viewerUserId the signed-in person it is opened for, or null
         */
        public UserWithJwtDTO generateTokenForInstitute(String userId, String instituteId, String viewerUserId) {
                User user = learnerToSignIn(userId, instituteId);
                if (accountAccessGuard.isLoginKeptFrom(LoginUse.LEARNER_SESSION, instituteId, viewerUserId, user.getId())) {
                        throw new VacademyException(HttpStatus.FORBIDDEN, "This person's account is managed by the "
                                        + "institute they joined first, so they need to sign in themselves");
                }
                return newLearnerSession(user);
        }

        private User learnerToSignIn(String userId, String instituteId) {
                User user = userRepository.findById(userId)
                                .orElseThrow(() -> new UsernameNotFoundException("User not found!"));

                // The minted token carries ALL of the user's roles and passes the super-admin
                // allowlist, so a platform staff account enrolled as a learner somewhere must
                // never get one from this path.
                if (SuperAdminAuthUtil.isSuperAdminUserId(user.getId())) {
                        throw new VacademyException(HttpStatus.FORBIDDEN,
                                        "Cannot generate a learner token for a platform staff account");
                }
                // The same holds for an institute's staff: staff can open a learner's portal, and must
                // not get a colleague's or an admin's account that way. They sign in themselves.
                if (userRoleRepository.findByUser(user).stream().anyMatch(UserRoleService::isLiveStaffRole)) {
                        throw new VacademyException(HttpStatus.FORBIDDEN,
                                        "This person is also staff, so they need to sign in themselves");
                }

                Optional<UserRole> userRole = userRoleRepository.findFirstByUserIdAndInstituteIdAndRoleNamesAndStatuses(
                                userId,
                                instituteId,
                                AuthConstants.VALID_ROLES_FOR_STUDENT_PORTAL,
                                List.of(UserRoleStatus.ACTIVE.name()));

                if (userRole.isEmpty()) {
                        throw new UsernameNotFoundException(
                                        "User does not have active STUDENT role for this institute!");
                }
                return user;
        }

        private UserWithJwtDTO newLearnerSession(User user) {
                refreshTokenService.beforeNewLogin(user);

                List<String> permissions = userPermissionRepository.findByUserId(user.getId()).stream()
                                .map(UserPermission::getPermissionId).toList();

                RefreshToken refreshToken = refreshTokenService.createRefreshToken(user.getUsername(), "VACADEMY-WEB");

                return new UserWithJwtDTO(new UserDTO(user),
                                jwtService.generateToken(user, user.getRoles().stream().toList(),
                                                permissions, refreshToken.getLoginKey()),
                                refreshToken.getToken());

        }

        // Sign-in from a personal link

        @Value("${security.trusted-login.enabled:false}")
        private boolean trustedLoginEnabled;

        // Username-only join links: refuse accounts with staff/admin access or super-admins.
        // On by default; either way TRUSTED_LOGIN_WOULD_BLOCK is logged for such accounts.
        @Value("${security.trusted-login.block-staff-accounts:true}")
        private boolean trustedLoginBlockStaffAccounts = true;

        // Links with a login code sign in learner accounts only: the accounts named above are
        // not signed in by a code. log (default): LINK_CODE_STAFF_ACCOUNT is written and the
        // sign-in goes on; enforce: they get the answer of a code that no longer works. Env
        // SECURITY_LINK_CODE_STAFF_MODE.
        @Value("${security.link-code-staff.mode:log}")
        private String linkCodeStaffMode = "log";

        // Last day (UTC, yyyy-MM-dd) on which a link without a login code still signs a learner
        // in. Blank = no end (links without a code keep working). Each such sign-in is logged as
        // TRUSTED_LOGIN_CODELESS. Env TRUSTED_LOGIN_CODELESS_UNTIL.
        @Value("${security.trusted-login.codeless-until:}")
        private String trustedLoginCodelessUntil;

        java.time.Clock trustedLoginClock = java.time.Clock.systemUTC();

        /**
         * Signs a learner in from a personal link. Learner accounts only; every attempt is logged.
         *
         * <p>Login codes ({@code ?lc=} on the link, see LoginCodeService): a code we issued
         * decides alone, for every institute: valid = signed in, anything else = 401, and the
         * enabled flag is not consulted. The username and institute, when sent, must match
         * the code's. An account that also has staff/admin access, or a super-admin, is not
         * signed in by a code when security.link-code-staff.mode is enforce (the same 401); in
         * log mode it is recorded as LINK_CODE_STAFF_ACCOUNT.
         *
         * <p>Without a code: a user who belongs to an institute that requires codes gets 401;
         * after the last day in security.trusted-login.codeless-until everyone does. Otherwise
         * the original username-only behaviour applies, logged as TRUSTED_LOGIN_CODELESS.
         *
         * @param username    The user's username (required unless a code is sent)
         * @param instituteId The institute ID (optional - if null, looks up by username
         *                    only)
         * @param code        Login code from the link (optional)
         * @param requestIP   The request IP address for logging
         * @return JwtResponseDto with access and refresh tokens
         */
        public JwtResponseDto loginByUsernameTrusted(String username, String instituteId, String code,
                        String requestIP) {
                return loginByUsernameTrusted(username, instituteId, code, null, requestIP);
        }

        /**
         * @param route the landing route the learner app reports (LoginLinkRoute name, optional).
         *              An institute requiring codes may exempt it; see institute_login_link_policy.
         */
        public JwtResponseDto loginByUsernameTrusted(String username, String instituteId, String code,
                        String route, String requestIP) {
                // Log all attempts for security audit
                log.warn("TRUSTED_LOGIN_ATTEMPT: username={}, instituteId={}, withCode={}, route={}, IP={}",
                                username, instituteId, code != null && !code.isBlank(), route, requestIP);

                // A code we issued is honoured for every institute: it signs in only the learner it
                // was made for, so it is never weaker than the username alone. A code we do not
                // know falls through to the username path below, as before.
                boolean codeHonoured = code != null && !code.isBlank()
                                && loginCodeService.instituteOf(code).isPresent();
                if (codeHonoured) {
                        User codeUser = loginCodeService.redeem(code, username, instituteId, requestIP)
                                        .orElseThrow(() -> {
                                                log.warn("TRUSTED_LOGIN_DENIED: invalid login code. username={}, instituteId={}, IP={}",
                                                                username, instituteId, requestIP);
                                                return new VacademyException(HttpStatus.UNAUTHORIZED,
                                                                "This login link is invalid or has expired.");
                                        });
                        String codeInstituteId = loginCodeService.instituteOf(code).orElse(instituteId);
                        if (refuseNonLearnerOnLoginCode(codeUser, codeInstituteId)) {
                                throw new VacademyException(HttpStatus.UNAUTHORIZED,
                                                "This login link is invalid or has expired.");
                        }
                        log.warn("TRUSTED_LOGIN_SUCCESS: User {} (id={}) logged in via login code from IP {}",
                                        codeUser.getUsername(), codeUser.getId(), requestIP);
                        return trustedSignIn(codeUser, codeInstituteId);
                }

                // Check if feature is enabled
                if (!trustedLoginEnabled) {
                        log.warn("TRUSTED_LOGIN_DENIED: Feature is disabled. username={}, IP={}", username, requestIP);
                        throw new VacademyException(HttpStatus.SERVICE_UNAVAILABLE,
                                        "Trusted login is currently disabled");
                }

                // Validate request - only username is required (institute_id is optional)
                if (username == null || username.isBlank()) {
                        throw new VacademyException(HttpStatus.BAD_REQUEST,
                                        "Username is required");
                }

                if (codelessWindowClosed()) {
                        log.warn("TRUSTED_LOGIN_CODELESS: allowed=false username={} instituteId={} route={} until={} IP={}",
                                        username, instituteId, route, trustedLoginCodelessUntil, requestIP);
                        throw new VacademyException(HttpStatus.UNAUTHORIZED,
                                        "This login link is invalid or has expired.");
                }

                // Find user - use institute-specific query if provided, otherwise just by
                // username
                User user;
                if (instituteId != null && !instituteId.isBlank()) {
                        // Find by username and institute
                        user = userRepository.findUserByUsernameAndInstituteId(username, instituteId)
                                        .orElseThrow(() -> {
                                                log.warn("TRUSTED_LOGIN_FAILED: User not found. username={}, instituteId={}, IP={}",
                                                                username, instituteId, requestIP);
                                                return trustedLoginUnknownUser();
                                        });
                } else {
                        // Find by username only (username is unique)
                        user = userRepository.findByUsername(username)
                                        .orElseThrow(() -> {
                                                log.warn("TRUSTED_LOGIN_FAILED: User not found. username={}, IP={}",
                                                                username, requestIP);
                                                return trustedLoginUnknownUser();
                                        });
                }

                if (loginCodeService.anyInstituteRequiresCode(user.getId(), instituteId,
                                vacademy.io.auth_service.feature.login_link.enums.LoginLinkRoute.parse(route).orElse(null))) {
                        log.warn("TRUSTED_LOGIN_DENIED: login code required. username={}, instituteId={}, route={}, IP={}",
                                        username, instituteId, route, requestIP);
                        throw new VacademyException(HttpStatus.UNAUTHORIZED,
                                        "This login link is invalid or has expired.");
                }

                if (refuseNonLearnerOnTrustedLogin(user)) {
                        throw new VacademyException(HttpStatus.UNAUTHORIZED,
                                        "This login link is invalid or has expired.");
                }

                // Counted before links without a code are switched off (see codeless-until).
                log.info("TRUSTED_LOGIN_CODELESS: allowed=true user={} instituteId={} route={} until={}",
                                user.getId(), instituteId, route,
                                trustedLoginCodelessUntil == null || trustedLoginCodelessUntil.isBlank() ? "-"
                                                : trustedLoginCodelessUntil.trim());

                // Log successful login for audit
                log.warn("TRUSTED_LOGIN_SUCCESS: User {} (id={}) logged in via trusted endpoint from IP {}",
                                username, user.getId(), requestIP);

                return trustedSignIn(user, instituteId);
        }

        /**
         * True once the last day set in security.trusted-login.codeless-until (UTC) has passed:
         * from then on only links with a login code sign in. Blank = never. A value that is not
         * a date is logged and ignored (links without a code keep working).
         */
        boolean codelessWindowClosed() {
                String until = trustedLoginCodelessUntil == null ? "" : trustedLoginCodelessUntil.trim();
                if (until.isEmpty()) {
                        return false;
                }
                java.time.LocalDate lastDay;
                try {
                        lastDay = java.time.LocalDate.parse(until);
                } catch (java.time.format.DateTimeParseException e) {
                        log.error("security.trusted-login.codeless-until={} is not a date (yyyy-MM-dd); ignored.", until);
                        return false;
                }
                return java.time.LocalDate.now(trustedLoginClock).isAfter(lastDay);
        }

        /**
         * Unknown username on the join-link sign-in. Switched off: 404 "User not found", as before.
         * Switched on: the same 401 a refused known account gets, so the two cannot be told apart.
         */
        private VacademyException trustedLoginUnknownUser() {
                UniformAuthResponses.logUnknownAccount("learner_trusted_login");
                if (UniformAuthResponses.isOn(uniformAuthResponses)) {
                        return new VacademyException(HttpStatus.UNAUTHORIZED,
                                        "This login link is invalid or has expired.");
                }
                return new VacademyException(HttpStatus.NOT_FOUND, "User not found");
        }

        /**
         * True when the username-only path must refuse this account: it has staff/admin access
         * or is a super-admin, and the block is switched on. Such accounts are logged in both
         * modes, so the effect can be measured before the switch is turned on. A failed lookup
         * never refuses (logged at ERROR), with the switch on or off.
         */
        private boolean refuseNonLearnerOnTrustedLogin(User user) {
                List<String> nonLearnerAccess;
                try {
                        nonLearnerAccess = trustedLoginEligibility.nonLearnerAccess(user);
                } catch (Exception e) {
                        log.error("TRUSTED_LOGIN_ELIGIBILITY_CHECK_FAILED: user={} enforced={} (allowed): {}",
                                        user.getId(), trustedLoginBlockStaffAccounts, e.getMessage());
                        return false;
                }
                if (nonLearnerAccess.isEmpty()) {
                        return false;
                }
                log.info("TRUSTED_LOGIN_WOULD_BLOCK: user={} roles={} enforced={}", user.getId(), nonLearnerAccess,
                                trustedLoginBlockStaffAccounts);
                return trustedLoginBlockStaffAccounts;
        }

        /**
         * True when a login code must not sign this account in: it has staff/admin access or is a
         * super-admin, and security.link-code-staff.mode is enforce. Such accounts are logged in
         * both modes as LINK_CODE_STAFF_ACCOUNT (user id, the code's institute, role names), so
         * the effect can be measured before the mode is changed. A failed lookup never refuses
         * (logged at ERROR), in either mode.
         */
        private boolean refuseNonLearnerOnLoginCode(User user, String instituteId) {
                boolean enforce = isEnforcing(linkCodeStaffMode);
                List<String> nonLearnerAccess;
                try {
                        nonLearnerAccess = trustedLoginEligibility.nonLearnerAccess(user);
                } catch (Exception e) {
                        log.error("LINK_CODE_ELIGIBILITY_CHECK_FAILED: user={} enforced={} (allowed): {}",
                                        user.getId(), enforce, e.getMessage());
                        return false;
                }
                if (nonLearnerAccess.isEmpty()) {
                        return false;
                }
                log.info("LINK_CODE_STAFF_ACCOUNT: user={} institute={} roles={} enforced={}", user.getId(),
                                instituteId, nonLearnerAccess, enforce);
                return enforce;
        }

        /**
         * Signs in the learner a link names: no device limit, so a class link goes straight on.
         * For callers that have already checked the link, its code or an emailed code.
         */
        public JwtResponseDto issueTrustedLoginTokens(User user, String instituteId) {
                // Its callers checked a one-time code (link OTP), so there is no second step.
                return issueTrustedLoginTokens(user, instituteId, SignInStepGate.oneTime(signInStepGate, user));
        }

        /**
         * A personal link or login code: a user who is also staff is asked for the second step first,
         * before their other logins are touched.
         */
        private JwtResponseDto trustedSignIn(User user, String instituteId) {
                PasswordOnlyAccounts.refuse(user);
                SignInContext ctx = SignInContext.builder().clientName("VACADEMY-WEB-TRUSTED")
                                .instituteId(instituteId).tokenDays(10).build();
                SignInStepDecision step = SignInStepGate.decide(signInStepGate, user, SignInRoute.TRUSTED_LINK, ctx);
                if (!step.proceeds()) {
                        return step.challenge();
                }
                return issueTrustedLoginTokens(user, instituteId, step.level());
        }

        /** @param level how the second step was met (see RefreshToken.secondStep); null = not recorded */
        public JwtResponseDto issueTrustedLoginTokens(User user, String instituteId, String level) {
                // Delete existing refresh tokens (same as regular login)
                refreshTokenService.beforeNewLogin(user);

                // Get user permissions
                List<String> permissions = userPermissionRepository.findByUserId(user.getId()).stream()
                                .map(UserPermission::getPermissionId).toList();

                // Create refresh token
                RefreshToken refreshToken = SignInStepGate.createRefreshToken(refreshTokenService,
                                user.getUsername(),
                                "VACADEMY-WEB-TRUSTED", // Mark the client name for audit purposes
                                level);

                // Generate JWT with 10-day expiry (same as login-otp-ten-days)
                String accessToken = jwtService.generateToken(user, user.getRoles().stream().toList(),
                                permissions, 10, refreshToken.getLoginKey());
                // Where the institute has a device limit, a login without a session row counts as ended.
                String sessionInstitute = instituteId == null || instituteId.isBlank() ? learnerInstituteOf(user)
                                : instituteId;
                if (sessionInstitute != null) {
                        userSessionService.createSession(user.getId(), sessionInstitute, accessToken, "WEB");
                }
                return JwtResponseDto.builder()
                                .accessToken(accessToken)
                                .refreshToken(refreshToken.getToken())
                                .build();
        }

        /** The institute a learner belongs to when the link names none; null when there is no such role. */
        private static String learnerInstituteOf(User user) {
                return user.getRoles().stream()
                                .filter(r -> r.getRole() != null && "STUDENT".equalsIgnoreCase(r.getRole().getName()))
                                .filter(r -> "ACTIVE".equalsIgnoreCase(r.getStatus()))
                                .map(vacademy.io.common.auth.entity.UserRole::getInstituteId)
                                .filter(id -> id != null && !id.isBlank())
                                .findFirst().orElse(null);
        }

        /**
         * Check if trusted login feature is enabled.
         * 
         * @return true if trusted login is enabled
         */
        public boolean isTrustedLoginEnabled() {
                return trustedLoginEnabled;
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
