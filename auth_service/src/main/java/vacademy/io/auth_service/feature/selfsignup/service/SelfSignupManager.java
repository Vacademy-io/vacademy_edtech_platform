package vacademy.io.auth_service.feature.selfsignup.service;

import vacademy.io.auth_service.feature.auth.service.LoginCodeCarriers;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import vacademy.io.auth_service.feature.auth.dto.JwtResponseDto;
import vacademy.io.auth_service.feature.auth.dto.RegisterRequest;
import vacademy.io.auth_service.feature.auth.manager.AuthManager;
import vacademy.io.common.notification.dto.EmailOTPRequest;
import vacademy.io.auth_service.feature.notification.service.NotificationService;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupConfigResponse;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupDemoRequest;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupOtpRequest;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupRequest;
import vacademy.io.auth_service.feature.selfsignup.dto.SelfSignupVerifyResponse;
import vacademy.io.auth_service.feature.util.UsernameGenerator;
import vacademy.io.common.auth.repository.UserRepository;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.core.internal_api_wrapper.ProductConfigClient;
import vacademy.io.common.institute.dto.InstituteInfoDTO;
import vacademy.io.common.product.ProductConfigDTO;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A visitor creates their own workspace and starts a trial: email proven by an OTP or by Google,
 * then the same institute and root admin that a signup or demo provisioning creates.
 *
 * <p>The trial is not written to {@code institute_trial}: that table stops login when it lapses,
 * and these users must still reach their reports and upgrade. Its end date lives in
 * {@code institutes.demo_expires_at}, which the AI credit gate in ai_service reads.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SelfSignupManager {

    private static final String LEAD_TAG_TRIAL = "FREE_TRIAL";
    /** Read by admin-core when it creates the institute: open with the demo-portal credit amount. */
    public static final String DEMO_PORTAL_TAG = "signup:demo_portal";
    /** Read by admin-core: a "Buy <plan>" account opens with no credits. */
    public static final String BUY_TAG = "signup:buy";
    /** A "Buy <plan>" account until it pays: an existing super-admin lead tag, so no new value. */
    private static final String LEAD_TAG_BUYING = "LEAD";
    private static final Pattern PLAN_KEY = Pattern.compile("^[a-z0-9_-]{1,32}$");
    /** The assessment module: everything Evalezy runs on. */
    private static final String ASSESS_MODULE_ID = "1";
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$");
    private static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9._-]{4,40}$");
    private static final int MIN_PHONE_DIGITS = 10;
    private static final int MAX_PHONE_DIGITS = 15;
    private static final Set<String> INSTITUTE_TYPES =
            Set.of("school", "coaching", "college", "university", "company", "other");

    private final NotificationService notificationService;
    private final UserRepository userRepository;
    private final AuthManager authManager;
    private final SelfSignupTokenService tokenService;
    private final SelfSignupAlertClient alertClient;
    private final SelfSignupRateLimiter rateLimiter;
    private final ProductConfigClient productConfigClient;
    private final SelfSignupRulesClient rulesClient;

    public String requestOtp(SelfSignupOtpRequest request, String ip) {
        ProductConfigDTO product = requireProduct(request.getProduct());
        String email = requireEmail(request.getEmail());
        // The demo refuses these addresses at the end anyway: say so before a code is mailed.
        if (Boolean.TRUE.equals(request.getDemo())) {
            assertDemoEmailAllowed(email);
        }
        rateLimiter.checkOtp(email, ip);
        assertEmailIsFree(email);
        notificationService.sendOtp(EmailOTPRequest.builder()
                .to(email)
                .service("auth-service")
                .subject("Your " + product.getDisplayName() + " verification code")
                .name("there")
                .product(product.getProductKey())
                .build(), "");
        reportStart(product, email, request);
        return "OTP sent to " + email;
    }

    /**
     * Who started signing up, from the first screen (name, phone, institute), so the team can reach
     * someone who does not finish. Only when the page sent any of it; never in the way of the code.
     */
    private void reportStart(ProductConfigDTO product, String email, SelfSignupOtpRequest request) {
        try {
            if (!StringUtils.hasText(request.getFullName()) && !StringUtils.hasText(request.getPhone())
                    && !StringUtils.hasText(request.getInstituteName())) {
                return;
            }
            java.util.Map<String, Object> event = new java.util.HashMap<>();
            event.put("email", email);
            event.put("full_name", emptyToNull(request.getFullName()));
            String digits = request.getPhone() == null ? "" : request.getPhone().replaceAll("\\D", "");
            event.put("phone", digits.isEmpty() ? null : digits);
            event.put("institute_name", emptyToNull(request.getInstituteName()));
            event.put("country", countryOf(request.getCountry(), digits));
            event.put("plan", StringUtils.hasText(request.getBuy()) ? request.getBuy().trim() : emptyToNull(request.getPlan()));
            event.put("source", emptyToNull(request.getSource()));
            putUtm(event, request.getUtmSource(), request.getUtmMedium(), request.getUtmCampaign(),
                    request.getUtmContent(), request.getUtmTerm());
            alertClient.signupStarted(product.getProductKey(), event);
        } catch (Exception e) {
            log.warn("[self-signup] start not reported for {}: {}", email, e.getMessage());
        }
    }

    static final String INDIA = "India";

    /**
     * The institute's country: what the form says, else India for an Indian phone number (+91),
     * else unknown. admin-core bills an institute in rupees with GST only when its country is
     * India; sign-up never set it, so every self-signed-up Indian school was priced in dollars.
     */
    static String countryOf(String country, String phoneDigits) {
        if (StringUtils.hasText(country)) {
            String c = country.trim();
            return c.length() <= 80 ? c : c.substring(0, 80);
        }
        return phoneDigits != null && phoneDigits.length() == 12 && phoneDigits.startsWith("91") ? INDIA : null;
    }

    public SelfSignupVerifyResponse verifyOtp(SelfSignupOtpRequest request) {
        requireProduct(request.getProduct());
        String email = requireEmail(request.getEmail());
        if (!StringUtils.hasText(request.getOtp())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Enter the code from your email");
        }
        rateLimiter.checkVerify(email);
        Boolean valid = notificationService.verifyOTP(
                EmailOTPRequest.builder().to(email).otp(request.getOtp().trim()).build());
        if (!Boolean.TRUE.equals(valid)) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "That code is wrong or has expired");
        }
        assertEmailIsFree(email);
        return SelfSignupVerifyResponse.builder()
                .signupToken(tokenService.issue(email, SelfSignupTokenService.METHOD_EMAIL_OTP, null, null, null))
                .email(email)
                .expiresAt(System.currentTimeMillis() + tokenService.ttlMillis())
                .build();
    }

    /**
     * Products that guard their trial with a phone (Telleo): after the email, the visitor proves a
     * phone number with a WhatsApp code. The email proof must come first, so a code is never sent
     * for nobody, and a number that already had a trial is refused before a message is spent.
     */
    public String requestPhoneOtp(SelfSignupOtpRequest request, String ip) {
        ProductConfigDTO product = requireProduct(request.getProduct());
        SelfSignupRulesClient.Rules rules = rulesOf(product);
        if (!rules.requiresPhone()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "This product does not verify phone numbers");
        }
        tokenService.verify(request.getSignupToken());
        String phone = normalisePhone(request.getPhone());
        rateLimiter.checkPhoneOtp(phone, ip);
        assertPhoneHasNoTrial(product, rules, phone);
        notificationService.sendPlatformDefaultWhatsAppOtp(phone);
        return "WhatsApp code sent to +" + phone;
    }

    /** Checks the WhatsApp code and returns a new sign-up proof carrying the email AND the phone. */
    public SelfSignupVerifyResponse verifyPhoneOtp(SelfSignupOtpRequest request) {
        ProductConfigDTO product = requireProduct(request.getProduct());
        SelfSignupRulesClient.Rules rules = rulesOf(product);
        if (!rules.requiresPhone()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "This product does not verify phone numbers");
        }
        Claims proof = tokenService.verify(request.getSignupToken());
        String phone = normalisePhone(request.getPhone());
        if (!StringUtils.hasText(request.getOtp())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Enter the code we sent on WhatsApp");
        }
        rateLimiter.checkPhoneVerify(phone);
        boolean valid = Boolean.TRUE.equals(notificationService.verifyWhatsAppOTP(
                vacademy.io.auth_service.feature.auth.dto.WhatsAppOTPVerifyRequest.builder()
                        .phoneNumber(phone).otp(request.getOtp().trim())
                        .carriers(LoginCodeCarriers.PLATFORM_ONLY).build()));
        if (!valid) {
            throw new VacademyException(HttpStatus.UNAUTHORIZED, "That code is wrong or has expired");
        }
        assertPhoneHasNoTrial(product, rules, phone);
        String email = proof.get("email", String.class);
        return SelfSignupVerifyResponse.builder()
                .signupToken(tokenService.issue(email, proof.get("method", String.class),
                        proof.get("name", String.class), proof.get("subject_id", String.class),
                        proof.get("vendor_id", String.class), phone))
                .email(email)
                .expiresAt(System.currentTimeMillis() + tokenService.ttlMillis())
                .build();
    }

    /** What the sign-up screen shows. Public, so nothing about the sender is in it. */
    public SelfSignupConfigResponse config(String product) {
        ProductConfigDTO config = requireProduct(product);
        SelfSignupRulesClient.Rules rules = rulesOf(config);
        return SelfSignupConfigResponse.builder()
                .product(config.getProductKey())
                .displayName(config.getDisplayName())
                .trialDays(config.getTrialDays())
                .logoUrl(config.getLogoUrl())
                .appPath(config.getAppPath())
                .phoneVerificationRequired(rules.requiresPhone())
                .hideTeachers(rules.hidesTeachers())
                .instituteTypes(rules.getInstituteTypes() == null || rules.getInstituteTypes().isEmpty()
                        ? null : rules.getInstituteTypes())
                .build();
    }

    public JwtResponseDto signup(SelfSignupRequest request, String ip) {
        ProductConfigDTO product = requireProduct(request.getProduct());
        Claims proof = tokenService.verify(request.getSignupToken());
        String email = proof.get("email", String.class);
        String method = proof.get("method", String.class);
        boolean google = SelfSignupTokenService.METHOD_GOOGLE.equals(method);

        String fullName = StringUtils.hasText(request.getFullName())
                ? request.getFullName().trim() : proof.get("name", String.class);
        if (!StringUtils.hasText(fullName)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Your name is required");
        }
        SelfSignupRulesClient.Rules rules = rulesOf(product);
        String buying = buyingPlan(request.getBuy());
        // The proven phone guards the FREE trial; a "Buy <plan>" account gets none, so it is not asked.
        boolean provePhone = rules.requiresPhone() && buying == null;
        String phone;
        if (provePhone) {
            // Only the number the WhatsApp code proved: whatever the form sends is ignored.
            phone = proof.get("phone", String.class);
            if (!StringUtils.hasText(phone)) {
                throw new VacademyException(HttpStatus.UNAUTHORIZED, "Verify your phone number first");
            }
        } else {
            phone = requirePhone(request.getPhone());
        }
        String instituteName = StringUtils.hasText(request.getInstituteName())
                ? request.getInstituteName().trim() : fullName;
        String type = request.getInstituteType() == null
                ? "" : request.getInstituteType().trim().toLowerCase(Locale.ROOT);
        java.util.Collection<String> allowedTypes = rules.getInstituteTypes() == null || rules.getInstituteTypes().isEmpty()
                ? INSTITUTE_TYPES : rules.getInstituteTypes();
        if (!allowedTypes.contains(type)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, rules.getInstituteTypes() == null
                    ? "Pick what kind of institute this is" : "Pick what kind of business this is");
        }
        Integer teachers = rules.hidesTeachers() ? null : request.getTeachers();
        if (teachers != null && teachers < 1) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Number of teachers must be at least 1");
        }

        String username;
        String password;
        if (google) {
            username = UsernameGenerator.generateUsername(fullName);
            password = UsernameGenerator.generatePassword(16);
        } else {
            username = requireUsername(request.getUsername());
            password = requirePassword(request.getPassword());
        }

        // Before anything is created: both of these would otherwise leave an orphaned institute.
        assertEmailIsFree(email);
        if (userRepository.findByUsername(username).isPresent()) {
            throw new VacademyException(HttpStatus.CONFLICT, "That username is taken. Pick another.");
        }
        rateLimiter.checkSignup(ip);
        // Checked again here: the phone may have started a trial since its code was sent.
        if (provePhone) {
            assertPhoneHasNoTrial(product, rules, phone);
        }

        // A "Buy <plan>" account gets no trial: it pays first (the app shows only the plan screen).
        Timestamp trialEnds = buying != null ? null : Timestamp.from(
                Instant.now().plus(product.getTrialDays(), ChronoUnit.DAYS));

        InstituteInfoDTO institute = new InstituteInfoDTO();
        institute.setInstituteName(instituteName);
        institute.setEmail(email);
        institute.setPhone(phone);
        institute.setType(type);
        institute.setCity(emptyToNull(request.getCity()));
        institute.setState(emptyToNull(request.getState()));
        institute.setCountry(countryOf(request.getCountry(), phone));
        institute.setStaffStrength(teachers);
        institute.setModuleRequestIds(List.of(ASSESS_MODULE_ID));
        institute.setProduct(product.getProductKey());
        institute.setLeadTag(buying != null ? LEAD_TAG_BUYING : LEAD_TAG_TRIAL);
        institute.setDemoExpiresAt(trialEnds);
        if (buying != null) {
            institute.setTags(List.of(BUY_TAG));
        }

        RegisterRequest register = new RegisterRequest();
        register.setFullName(fullName);
        register.setUserName(username);
        register.setEmail(email);
        register.setMobileNumber(phone);
        register.setPassword(password);
        register.setInstitute(institute);
        register.setSubjectId(emptyToNull(proof.get("subject_id", String.class)));
        register.setVendorId(emptyToNull(proof.get("vendor_id", String.class)));

        JwtResponseDto tokens = authManager.registerRootUser(register, product);

        log.info("[self-signup] signup_completed product={} method={} institute={} trial_ends={} plan={} buy={} source={} campaign={}",
                product.getProductKey(), method, institute.getId(), trialEnds, request.getPlan(), buying,
                request.getSource(), request.getCampaign());
        java.util.Map<String, Object> event = signupEvent(institute.getId(), instituteName, fullName,
                email, phone, google, trialEnds, request.getSource());
        putUtm(event, request.getUtmSource(), request.getUtmMedium(), request.getUtmCampaign(),
                request.getUtmContent(), request.getUtmTerm());
        event.put("country", institute.getCountry());
        if (buying != null) {
            event.put("trial_ends", "No trial: buying " + buying);
            event.put("plan", buying);
        }
        alertClient.signupCompleted(product.getProductKey(), event);
        return tokens;
    }

    /**
     * The one-screen demo: name, email and phone, and the visitor is signed in. The email must be
     * proven first with the code from request-otp / verify-otp: an address nobody reads never gets a
     * workspace. Still one account per email (a "+tag" alias is refused, it would make that free),
     * throwaway inboxes are refused, and admin-core opens the workspace with the product's demo-portal
     * credit amount (the {@link #DEMO_PORTAL_TAG} tag) instead of the trial amount.
     */
    public JwtResponseDto demoSignup(SelfSignupDemoRequest request, String ip) {
        ProductConfigDTO product = requireProduct(request.getProduct());
        // A product whose trial needs a proven phone (Telleo) has no demo: the demo proves only the
        // email, so it would hand out the trial without the phone check and record an unproven phone.
        if (rulesOf(product).requiresPhone()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Start your free trial from the sign-up page");
        }
        rateLimiter.checkDemoAttempt(ip);
        String fullName = request.getFullName() == null ? "" : request.getFullName().trim();
        if (fullName.length() < 2 || fullName.length() > 80) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Enter your name");
        }
        Claims proof = tokenService.verify(request.getSignupToken());
        String email = requireEmail(proof.get("email", String.class));
        assertDemoEmailAllowed(email);
        String phone = requirePhone(request.getPhone());

        assertEmailIsFree(email);
        rateLimiter.checkSignup(ip);

        String username = UsernameGenerator.generateUsername(fullName);
        for (int i = 0; i < 5 && userRepository.findByUsername(username).isPresent(); i++) {
            username = UsernameGenerator.generateUsername(fullName);
        }
        String password = UsernameGenerator.generatePassword(12);
        Timestamp trialEnds = Timestamp.from(Instant.now().plus(product.getTrialDays(), ChronoUnit.DAYS));

        InstituteInfoDTO institute = new InstituteInfoDTO();
        institute.setInstituteName(fullName);
        institute.setEmail(email);
        institute.setPhone(phone);
        institute.setCountry(countryOf(null, phone));
        institute.setType("other");
        institute.setModuleRequestIds(List.of(ASSESS_MODULE_ID));
        institute.setProduct(product.getProductKey());
        institute.setLeadTag(LEAD_TAG_TRIAL);
        institute.setDemoExpiresAt(trialEnds);
        institute.setTags(List.of(DEMO_PORTAL_TAG));

        RegisterRequest register = new RegisterRequest();
        register.setFullName(fullName);
        register.setUserName(username);
        register.setEmail(email);
        register.setMobileNumber(phone);
        register.setPassword(password);
        register.setInstitute(institute);

        JwtResponseDto tokens = authManager.registerRootUser(register, product);

        log.info("[self-signup] signup_completed product={} method=demo institute={} trial_ends={} source={} campaign={}",
                product.getProductKey(), institute.getId(), trialEnds, request.getSource(), request.getCampaign());
        java.util.Map<String, Object> event = signupEvent(institute.getId(), fullName, fullName, email, phone, false,
                trialEnds, request.getSource());
        event.put("method", "Demo portal");
        putUtm(event, request.getUtmSource(), request.getUtmMedium(), request.getUtmCampaign(),
                request.getUtmContent(), request.getUtmTerm());
        alertClient.signupCompleted(product.getProductKey(), event);
        return tokens;
    }

    private static java.util.Map<String, Object> signupEvent(String instituteId, String instituteName, String fullName,
            String email, String phone, boolean google, Timestamp trialEnds, String source) {
        java.util.Map<String, Object> event = new java.util.HashMap<>();
        event.put("institute_id", instituteId);
        event.put("institute_name", instituteName);
        event.put("full_name", fullName);
        event.put("email", email);
        event.put("phone", phone);
        event.put("method", google ? "Google" : "Email OTP");
        event.put("trial_ends", trialEnds == null ? null
                : java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
                        .format(trialEnds.toInstant().atZone(java.time.ZoneOffset.UTC)));
        event.put("source", source);
        return event;
    }

    /** Longest utm value passed on; the lead's UTM record keeps at most 191 characters. */
    static final int MAX_UTM = 191;

    /**
     * The visit's utm tags, trimmed, for the lead's UTM record in admin-core. Only the ones it had:
     * a sign-up without tags sends the same event as before.
     */
    static void putUtm(java.util.Map<String, Object> event, String source, String medium, String campaign,
            String content, String term) {
        String[][] tags = { { "utm_source", source }, { "utm_medium", medium }, { "utm_campaign", campaign },
                { "utm_content", content }, { "utm_term", term } };
        for (String[] tag : tags) {
            if (StringUtils.hasText(tag[1])) {
                String value = tag[1].trim();
                event.put(tag[0], value.length() > MAX_UTM ? value.substring(0, MAX_UTM) : value);
            }
        }
    }

    /** The plan key of a "Buy <plan>" sign-up, or null for a trial. */
    static String buyingPlan(String buy) {
        if (!StringUtils.hasText(buy)) {
            return null;
        }
        String key = buy.trim().toLowerCase(Locale.ROOT);
        return PLAN_KEY.matcher(key).matches() ? key : null;
    }

    private ProductConfigDTO requireProduct(String product) {
        return productConfigClient.get(product).filter(ProductConfigDTO::isSignupOpen)
                .orElseThrow(() -> new VacademyException(HttpStatus.BAD_REQUEST,
                        "Sign-up is not available for this product"));
    }

    /** Never null: a product without rules (or an unwired client in a test) signs up the default way. */
    private SelfSignupRulesClient.Rules rulesOf(ProductConfigDTO product) {
        SelfSignupRulesClient.Rules rules = rulesClient == null ? null : rulesClient.rules(product.getProductKey());
        return rules == null ? new SelfSignupRulesClient.Rules() : rules;
    }

    private void assertPhoneHasNoTrial(ProductConfigDTO product, SelfSignupRulesClient.Rules rules, String phone) {
        if (rules.requiresPhone()
                &&!rulesClient.isTrialPhoneAvailable(product.getProductKey(), phone)) {
            throw new VacademyException(HttpStatus.CONFLICT,
                    "This phone number has already been used for a free trial. Please log in instead.");
        }
    }

    /** Digits with the country code; a bare 10-digit number is Indian, like the dialer assumes. */
    private String normalisePhone(String phone) {
        String digits = requirePhone(phone);
        if (digits.length() == 10) return "91" + digits;
        if (digits.length() == 11 && digits.startsWith("0")) return "91" + digits.substring(1);
        return digits;
    }

    private String requireEmail(String email) {
        String value = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(value).matches()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Enter a valid email address");
        }
        return value;
    }

    /** Digits with the country code, the way user phone numbers are stored. */
    private String requirePhone(String phone) {
        String digits = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        if (digits.length() < MIN_PHONE_DIGITS || digits.length() > MAX_PHONE_DIGITS) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Enter a valid phone number");
        }
        return digits;
    }

    private String requireUsername(String username) {
        String value = username == null ? "" : username.trim();
        if (!USERNAME.matcher(value).matches()) {
            throw new VacademyException(HttpStatus.BAD_REQUEST,
                    "Username needs 4 to 40 letters, numbers, dots, dashes or underscores");
        }
        return value;
    }

    private String requirePassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Password needs at least 8 characters");
        }
        return password;
    }

    private void assertEmailIsFree(String email) {
        if (userRepository.findFirstByEmailOrderByCreatedAtDesc(email).isPresent()) {
            throw new VacademyException(HttpStatus.CONFLICT,
                    "An account already exists for " + email + ". Please log in instead.");
        }
    }

    /** The demo's own email rules: one demo per real inbox, so no "+tag" alias and no throwaway inbox. */
    private static void assertDemoEmailAllowed(String email) {
        String local = email.substring(0, email.indexOf('@'));
        String domain = email.substring(email.indexOf('@') + 1);
        if (local.contains("+")) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Use your email address without a + part");
        }
        if (DisposableEmailDomains.isDisposable(domain)) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Use your work or personal email, not a temporary inbox");
        }
    }

    private static String emptyToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
