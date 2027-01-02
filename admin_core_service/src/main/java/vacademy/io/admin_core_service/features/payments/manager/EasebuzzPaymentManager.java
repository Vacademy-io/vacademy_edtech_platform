package vacademy.io.admin_core_service.features.payments.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.netty.channel.ChannelOption;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import vacademy.io.admin_core_service.features.payments.util.LearnerPortalOriginResolver;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.payment.dto.EasebuzzRequestDTO;
import vacademy.io.common.payment.dto.PaymentInitiationRequestDTO;
import vacademy.io.common.payment.dto.PaymentResponseDTO;
import vacademy.io.common.payment.enums.PaymentStatusEnum;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Easebuzz hosted checkout (https://docs.easebuzz.in, "Payment Gateway").
 *
 * <p>Flow, the same shape as PhonePe's redirect checkout:
 * <ol>
 *   <li>{@code POST /payment/initiateLink} with the payment log id (or the shared order id) as
 *       {@code txnid}; Easebuzz answers with an access key.</li>
 *   <li>The learner is sent to {@code https://pay.easebuzz.in/pay/<access key>}
 *       ({@code responseData.redirectUrl}).</li>
 *   <li>Easebuzz posts the browser back to {@code surl}/{@code furl}, which is this backend
 *       ({@code /payments/webhook/callback/easebuzz/return}, a learner app is a static site and
 *       cannot take a form POST); that route sends the browser on to the learner's
 *       {@code /payment-result} page.</li>
 *   <li>The payment is confirmed by the transaction webhook (EasebuzzWebHookService) or, when
 *       the webhook is missed, by asking Easebuzz (EasebuzzActiveStatusCheck). Both read the
 *       transaction back with {@link #fetchTransaction} before a payment log changes.</li>
 * </ol>
 *
 * <p>Institute settings ({@code payment_gateway_specific_data}): {@code merchantKey},
 * {@code saltKey} and {@code environment} ({@code test} for the sandbox, anything else is
 * production).
 */
@Slf4j
@Service
public class EasebuzzPaymentManager implements PaymentServiceStrategy {

    static final String PROD_PAY_BASE = "https://pay.easebuzz.in";
    static final String TEST_PAY_BASE = "https://testpay.easebuzz.in";
    static final String PROD_DASHBOARD_BASE = "https://dashboard.easebuzz.in";
    static final String TEST_DASHBOARD_BASE = "https://testdashboard.easebuzz.in";

    public static final String VENDOR = "EASEBUZZ";
    public static final String RETURN_PATH = "/admin-core-service/payments/webhook/callback/easebuzz/return";

    static final int CONNECT_TIMEOUT_MS = 5_000;
    static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(15);
    static final String DEFAULT_LEARNER_PORTAL_URL = "https://learner.vacademy.io";
    /** Easebuzz limit of a udf field. */
    static final int UDF_MAX = 300;
    /** Sent when neither the account nor the checkout has a usable number; Easebuzz requires one. */
    static final String PLACEHOLDER_PHONE = "9999999999";

    private final WebClient webClient;
    private final ObjectMapper objectMapper;

    @Value("${payment.webhook.baseurl:https://backend-stage.vacademy.io}")
    private String paymentWebhookBaseUrl = "https://backend-stage.vacademy.io";

    @Value("${payment.easebuzz.default-learner-portal-url:https://learner.vacademy.io}")
    private String defaultLearnerPortalUrl = DEFAULT_LEARNER_PORTAL_URL;

    private LearnerPortalOriginResolver learnerPortalOriginResolver;

    public EasebuzzPaymentManager(WebClient.Builder webClientBuilder, ObjectMapper objectMapper) {
        this.webClient = webClientBuilder.clone()
                .clientConnector(new ReactorClientHttpConnector(HttpClient.create()
                        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MS)
                        .responseTimeout(RESPONSE_TIMEOUT)))
                .build();
        this.objectMapper = objectMapper;
    }

    @Autowired(required = false)
    void setLearnerPortalOriginResolver(LearnerPortalOriginResolver learnerPortalOriginResolver) {
        this.learnerPortalOriginResolver = learnerPortalOriginResolver;
    }

    void setPaymentWebhookBaseUrl(String paymentWebhookBaseUrl) {
        this.paymentWebhookBaseUrl = paymentWebhookBaseUrl;
    }

    // ── Initiate ─────────────────────────────────────────────────────────────

    @Override
    public PaymentResponseDTO initiatePayment(UserDTO user, PaymentInitiationRequestDTO request,
            Map<String, Object> paymentGatewaySpecificData) {
        Credentials credentials = credentials(paymentGatewaySpecificData);
        if (request.getAmount() == null || request.getAmount() <= 0) {
            throw new VacademyException("Easebuzz payment amount must be greater than zero.");
        }
        if (StringUtils.hasText(request.getCurrency()) && !"INR".equalsIgnoreCase(request.getCurrency().trim())) {
            throw new VacademyException("Easebuzz accepts payments in INR only.");
        }
        if (!StringUtils.hasText(request.getOrderId())) {
            throw new VacademyException("Easebuzz requires an order id (payment log id).");
        }
        if (request.getOrderId().length() > 40) {
            throw new VacademyException("Easebuzz transaction id cannot be longer than 40 characters.");
        }

        Map<String, String> form = buildInitiateForm(user, request, credentials);
        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        form.forEach(body::add);

        String url = credentials.payBase() + "/payment/initiateLink";
        log.info("Initiating Easebuzz payment for order {} ({})", request.getOrderId(),
                credentials.test() ? "test" : "prod");
        String raw;
        try {
            raw = webClient.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(BodyInserters.fromFormData(body))
                    .retrieve()
                    .bodyToMono(String.class)
                    .onErrorResume(WebClientResponseException.class, ex -> Mono.error(new VacademyException(
                            "Easebuzz initiate payment failed with status " + ex.getStatusCode().value())))
                    .block(Duration.ofSeconds(25));
        } catch (VacademyException e) {
            throw e;
        } catch (Exception e) {
            log.error("Easebuzz initiate payment call failed for order {}", request.getOrderId(), e);
            throw new VacademyException("Could not reach Easebuzz: " + e.getMessage());
        }

        String accessKey = readAccessKey(raw, request.getOrderId());
        Map<String, Object> responseData = new HashMap<>();
        responseData.put("redirectUrl", credentials.payBase() + "/pay/" + accessKey);
        responseData.put("accessKey", accessKey);
        responseData.put("orderId", request.getOrderId());
        responseData.put("environment", credentials.test() ? "test" : "prod");
        responseData.put("paymentStatus", PaymentStatusEnum.PAYMENT_PENDING.name());

        PaymentResponseDTO dto = new PaymentResponseDTO();
        dto.setOrderId(request.getOrderId());
        dto.setResponseData(responseData);
        dto.setMessage("Easebuzz payment initiated");
        return dto;
    }

    /** {@code {"status":1,"data":"<access key>"}} on success; status 0 carries the reason. */
    private String readAccessKey(String raw, String orderId) {
        JsonNode root;
        try {
            root = objectMapper.readTree(raw == null ? "" : raw);
        } catch (Exception e) {
            throw new VacademyException("Unreadable response from Easebuzz initiate payment API.");
        }
        String data = root.path("data").asText("");
        if (root.path("status").asInt(0) != 1 || !StringUtils.hasText(data)) {
            String reason = root.path("error_desc").asText("");
            String detail = StringUtils.hasText(reason) ? reason : data;
            log.error("Easebuzz refused order {}: {} / {}", orderId, reason, data);
            throw new VacademyException("Easebuzz could not start the payment"
                    + (StringUtils.hasText(detail) ? ": " + detail : "."));
        }
        return data.trim();
    }

    /**
     * The form posted to {@code /payment/initiateLink}. Every value is trimmed and kept within
     * what Easebuzz accepts, and the hash is made from exactly the values sent.
     */
    Map<String, String> buildInitiateForm(UserDTO user, PaymentInitiationRequestDTO request,
            Credentials credentials) {
        EasebuzzRequestDTO easebuzzRequest = request.getEasebuzzRequest();

        String email = StringUtils.hasText(request.getEmail()) ? request.getEmail()
                : user != null ? user.getEmail() : null;
        if (!StringUtils.hasText(email)) {
            throw new VacademyException("Easebuzz needs the payer's email address.");
        }
        String phone = sanitizePhone(user != null ? user.getMobileNumber() : null);
        if (phone == null && easebuzzRequest != null) {
            phone = sanitizePhone(easebuzzRequest.getContact());
        }
        if (phone == null) {
            phone = PLACEHOLDER_PHONE;
        }

        String returnUrl = resolveReturnUrl(easebuzzRequest != null ? easebuzzRequest.getReturnUrl() : null,
                request.getOrderId(), request.getInstituteId());
        String callbackUrl = callbackUrl();

        Map<String, String> form = new java.util.LinkedHashMap<>();
        form.put("key", credentials.key());
        form.put("txnid", request.getOrderId().trim());
        form.put("amount", formatAmount(request.getAmount()));
        form.put("productinfo", sanitize(request.getDescription(), "[^a-zA-Z0-9\\- |]", 45, "Course fee"));
        form.put("firstname", sanitize(user != null ? user.getFullName() : null,
                "[^a-zA-Z0-9&\\-._ ()/,@]", 150, "Learner"));
        form.put("phone", phone);
        form.put("email", email.trim());
        form.put("surl", callbackUrl);
        form.put("furl", callbackUrl);
        // udf1: the institute, udf2 (continued in udf3 when long): where the learner goes back
        // to. All are part of the hash Easebuzz returns, so the return route can trust them once
        // that hash checks out.
        form.put("udf1", StringUtils.hasText(request.getInstituteId()) ? request.getInstituteId().trim() : "");
        String encodedReturn = encodeReturnUrl(returnUrl);
        if (encodedReturn.length() > 2 * UDF_MAX) {
            // Too long to carry: the learner lands on the institute's payment result page.
            encodedReturn = "";
        }
        form.put("udf2", encodedReturn.substring(0, Math.min(UDF_MAX, encodedReturn.length())));
        if (encodedReturn.length() > UDF_MAX) {
            form.put("udf3", encodedReturn.substring(UDF_MAX));
        }
        form.put("hash", requestHash(form, credentials.salt()));
        return form;
    }

    // ── Read a transaction back ──────────────────────────────────────────────

    /**
     * Transaction API v2.1: {@code POST /transaction/v2.1/retrieve} with {@code key}, {@code txnid}
     * and {@code sha512(key|txnid|salt)}. Throws when Easebuzz cannot be asked or does not know
     * the transaction, so the caller can tell "not paid" from "could not ask".
     */
    public EasebuzzTransaction fetchTransaction(String txnId, Map<String, Object> paymentGatewaySpecificData) {
        if (!StringUtils.hasText(txnId)) {
            throw new VacademyException("Easebuzz transaction id is required");
        }
        Credentials credentials = credentials(paymentGatewaySpecificData);
        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        body.add("key", credentials.key());
        body.add("txnid", txnId.trim());
        body.add("hash", sha512(credentials.key() + "|" + txnId.trim() + "|" + credentials.salt()));

        String raw = webClient.post()
                .uri(credentials.dashboardBase() + "/transaction/v2.1/retrieve")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .body(BodyInserters.fromFormData(body))
                .retrieve()
                .bodyToMono(String.class)
                .onErrorResume(WebClientResponseException.class, ex -> Mono.error(new VacademyException(
                        "Easebuzz transaction API failed with status " + ex.getStatusCode().value())))
                .block(Duration.ofSeconds(20));
        return parseTransaction(raw, txnId.trim());
    }

    /**
     * {@code {"status":true,"msg":[{...}]}}; {@code msg} is a list in v2.1 (one entry per attempt),
     * a single object in v1, and a text when the call was refused. A successful attempt wins
     * over the others; otherwise the first entry is used.
     */
    EasebuzzTransaction parseTransaction(String raw, String txnId) {
        JsonNode root;
        try {
            root = objectMapper.readTree(raw == null ? "" : raw);
        } catch (Exception e) {
            throw new VacademyException("Unreadable response from Easebuzz transaction API.");
        }
        JsonNode msg = root.path("msg");
        if (!root.path("status").asBoolean(false) || !(msg.isArray() || msg.isObject())) {
            throw new VacademyException("Easebuzz transaction API: "
                    + (msg.isTextual() ? msg.asText() : "no transaction returned"));
        }
        JsonNode chosen = null;
        if (msg.isObject()) {
            chosen = msg;
        } else {
            for (JsonNode entry : msg) {
                if (!txnId.equals(entry.path("txnid").asText(""))) {
                    continue;
                }
                if (chosen == null || "success".equalsIgnoreCase(entry.path("status").asText(""))) {
                    chosen = entry;
                }
                if ("success".equalsIgnoreCase(chosen.path("status").asText(""))) {
                    break;
                }
            }
        }
        if (chosen == null || !txnId.equals(chosen.path("txnid").asText(""))
                || !StringUtils.hasText(chosen.path("status").asText(""))) {
            throw new VacademyException("Easebuzz transaction API returned no transaction for " + txnId);
        }
        BigDecimal amount = null;
        try {
            amount = new BigDecimal(chosen.path("amount").asText("").trim());
        } catch (Exception ignored) {
            // left null: a paid claim then fails the amount check
        }
        return new EasebuzzTransaction(txnId, chosen.path("status").asText("").trim(), amount,
                chosen.path("easepayid").asText(null), chosen.path("mode").asText(null));
    }

    /** What the checks read of an Easebuzz transaction. */
    public record EasebuzzTransaction(String txnId, String status, BigDecimal amount, String easepayId,
            String mode) {
    }

    // ── Hashes ───────────────────────────────────────────────────────────────

    /** {@code sha512(key|txnid|amount|productinfo|firstname|email|udf1|...|udf10|salt)}. */
    static String requestHash(Map<String, String> form, String salt) {
        StringBuilder sb = new StringBuilder();
        for (String field : new String[] { "key", "txnid", "amount", "productinfo", "firstname", "email" }) {
            sb.append(value(form, field)).append('|');
        }
        for (int i = 1; i <= 10; i++) {
            sb.append(value(form, "udf" + i)).append('|');
        }
        return sha512(sb.append(salt).toString());
    }

    /**
     * The hash Easebuzz puts on what it sends back (browser return and transaction webhook):
     * {@code sha512(salt|status|udf10|...|udf1|email|firstname|productinfo|amount|txnid|key)}.
     */
    static String responseHash(Map<String, String> params, String salt) {
        StringBuilder sb = new StringBuilder(salt).append('|').append(value(params, "status")).append('|');
        for (int i = 10; i >= 1; i--) {
            sb.append(value(params, "udf" + i)).append('|');
        }
        for (String field : new String[] { "email", "firstname", "productinfo", "amount", "txnid" }) {
            sb.append(value(params, field)).append('|');
        }
        return sha512(sb.append(value(params, "key")).toString());
    }

    /** True when {@code params.hash} is the response hash for this salt (constant-time compare). */
    public static boolean responseHashMatches(Map<String, String> params, String salt) {
        String received = params == null ? null : params.get("hash");
        if (!StringUtils.hasText(received) || !StringUtils.hasText(salt)) {
            return false;
        }
        String expected = responseHash(params, salt.trim());
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                received.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
    }

    private static String value(Map<String, String> map, String field) {
        String v = map.get(field);
        return v == null ? "" : v.trim();
    }

    static String sha512(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-512").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-512 unavailable", e);
        }
    }

    // ── Return address ───────────────────────────────────────────────────────

    /** This backend's route Easebuzz posts the browser to after the payment page. */
    String callbackUrl() {
        String base = StringUtils.hasText(paymentWebhookBaseUrl) ? paymentWebhookBaseUrl.trim()
                : "https://backend-stage.vacademy.io";
        return base.replaceAll("/+$", "") + RETURN_PATH;
    }

    /**
     * The learner page to land on after paying: the requested page (http/https only) or, when
     * none was sent, the institute's learner portal {@code /payment-result}; always with
     * {@code orderId}, {@code instituteId} and {@code vendor=EASEBUZZ} in the query string.
     */
    String resolveReturnUrl(String requested, String orderId, String instituteId) {
        String page = null;
        if (StringUtils.hasText(requested) && isHttpUrl(requested.trim())) {
            page = requested.trim();
        }
        if (page == null) {
            page = defaultReturnPage(instituteId);
        }
        return withReturnParams(page, orderId, instituteId);
    }

    /** {@code <learner portal>/payment-result} of the institute, else of the default portal. */
    public String defaultReturnPage(String instituteId) {
        String origin = null;
        if (learnerPortalOriginResolver != null) {
            origin = learnerPortalOriginResolver.resolve(instituteId);
        }
        if (!StringUtils.hasText(origin)) {
            origin = StringUtils.hasText(defaultLearnerPortalUrl) ? defaultLearnerPortalUrl.trim()
                    : DEFAULT_LEARNER_PORTAL_URL;
        }
        return origin.replaceAll("/+$", "") + "/payment-result";
    }

    /** Adds {@code orderId}, {@code instituteId} and {@code vendor} unless the URL already has them. */
    public static String withReturnParams(String pageUrl, String orderId, String instituteId) {
        String fragment = "";
        String url = pageUrl;
        int hash = url.indexOf('#');
        if (hash >= 0) {
            fragment = url.substring(hash);
            url = url.substring(0, hash);
        }
        StringBuilder sb = new StringBuilder(url);
        appendParam(sb, "orderId", orderId);
        appendParam(sb, "instituteId", instituteId);
        appendParam(sb, "vendor", VENDOR);
        return sb.append(fragment).toString();
    }

    private static void appendParam(StringBuilder url, String name, String value) {
        if (!StringUtils.hasText(value)) {
            return;
        }
        String current = url.toString();
        if (current.contains("?" + name + "=") || current.contains("&" + name + "=")) {
            return;
        }
        url.append(current.contains("?") ? '&' : '?').append(name).append('=')
                .append(URLEncoder.encode(value, StandardCharsets.UTF_8));
    }

    public static boolean isHttpUrl(String url) {
        try {
            URI uri = URI.create(url);
            return uri.getHost() != null
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()));
        } catch (Exception e) {
            return false;
        }
    }

    /** Base64url without padding: letters, digits, '-' and '_', all allowed in a udf field. */
    static String encodeReturnUrl(String url) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(url.getBytes(StandardCharsets.UTF_8));
    }

    /** The return page a response carries in udf2 + udf3, or null when there is none usable. */
    public static String returnUrlFrom(Map<String, String> form) {
        if (form == null) {
            return null;
        }
        String first = form.get("udf2");
        String rest = form.get("udf3");
        return decodeReturnUrl((first == null ? "" : first.trim()) + (rest == null ? "" : rest.trim()));
    }

    /** The URL kept in udf2, or null when it is empty, unreadable or not http(s). */
    public static String decodeReturnUrl(String udf) {
        if (!StringUtils.hasText(udf)) {
            return null;
        }
        try {
            String url = new String(Base64.getUrlDecoder().decode(udf.trim()), StandardCharsets.UTF_8);
            return isHttpUrl(url) ? url : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ── Small helpers ────────────────────────────────────────────────────────

    /** Two decimals, as sent and as hashed. */
    static String formatAmount(Double amount) {
        return BigDecimal.valueOf(amount).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    /** Strips what Easebuzz does not accept, collapses spaces, cuts to the limit. */
    static String sanitize(String raw, String disallowedRegex, int maxLength, String fallback) {
        String cleaned = raw == null ? "" : raw.replaceAll(disallowedRegex, " ").replaceAll("\\s+", " ").trim();
        if (cleaned.length() > maxLength) {
            cleaned = cleaned.substring(0, maxLength).trim();
        }
        return cleaned.isEmpty() ? fallback : cleaned;
    }

    /** Digits only, 5 to 20 of them (Easebuzz's rule); null when the number is not usable. */
    static String sanitizePhone(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String digits = raw.replaceAll("[^0-9]", "");
        return digits.length() >= 5 && digits.length() <= 20 ? digits : null;
    }

    public static boolean isTestEnvironment(Object environment) {
        if (environment == null) {
            return false;
        }
        String env = environment.toString().trim().toLowerCase(Locale.ROOT);
        return env.equals("test") || env.equals("sandbox") || env.equals("uat");
    }

    static Credentials credentials(Map<String, Object> data) {
        if (data == null) {
            throw new VacademyException("Easebuzz configuration is missing.");
        }
        Object key = data.get("merchantKey");
        Object salt = data.get("saltKey");
        if (!(key instanceof String k) || !StringUtils.hasText(k)
                || !(salt instanceof String s) || !StringUtils.hasText(s)) {
            throw new VacademyException("Easebuzz merchant key or salt is missing in configuration.");
        }
        return new Credentials(k.trim(), s.trim(), isTestEnvironment(data.get("environment")));
    }

    record Credentials(String key, String salt, boolean test) {
        String payBase() {
            return test ? TEST_PAY_BASE : PROD_PAY_BASE;
        }

        String dashboardBase() {
            return test ? TEST_DASHBOARD_BASE : PROD_DASHBOARD_BASE;
        }
    }

    // ── Customers: Easebuzz takes the customer with each payment ─────────────

    @Override
    public Map<String, Object> createCustomer(UserDTO user, PaymentInitiationRequestDTO request,
            Map<String, Object> paymentGatewaySpecificData) {
        Map<String, Object> response = new HashMap<>();
        if (user != null) {
            response.put("customerId", user.getId());
            response.put("email", user.getEmail());
            response.put("contact", user.getMobileNumber());
        }
        return response;
    }

    @Override
    public Map<String, Object> createCustomerForUnknownUser(String email, PaymentInitiationRequestDTO request,
            Map<String, Object> paymentGatewaySpecificData) {
        Map<String, Object> response = new HashMap<>();
        response.put("customerId", "anon_" + System.currentTimeMillis());
        response.put("email", email);
        return response;
    }

    @Override
    public Map<String, Object> findCustomerByEmail(String email, Map<String, Object> paymentGatewaySpecificData) {
        return null;
    }
}
