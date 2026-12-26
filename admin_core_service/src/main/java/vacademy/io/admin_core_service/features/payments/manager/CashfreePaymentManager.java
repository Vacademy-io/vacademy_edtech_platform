package vacademy.io.admin_core_service.features.payments.manager;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import io.netty.channel.ChannelOption;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import vacademy.io.admin_core_service.features.payments.util.LearnerPortalOriginResolver;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.payment.dto.CashfreeRequestDTO;
import vacademy.io.common.payment.dto.PaymentInitiationRequestDTO;
import vacademy.io.common.payment.dto.PaymentResponseDTO;
import vacademy.io.common.payment.enums.PaymentStatusEnum;

import java.util.HashMap;
import java.util.Map;

/**
 * Cashfree payment implementation that follows the same high-level pattern
 * as {@link StripePaymentManager} and {@link PhonePePaymentManager}.
 *
 * Flow:
 *  1. Create an order in Cashfree using the internal PaymentLog ID as order_id.
 *  2. Return a PaymentResponseDTO containing identifiers needed by the frontend
 *     to launch the Cashfree hosted checkout (paymentSessionId, cfOrderId, etc.).
 *  3. Final payment status is confirmed via Cashfree webhook, which updates
 *     PaymentLog entries (see CashfreeWebHookService). If the webhook is missed, the
 *     status route and a sweep ask Cashfree directly (see CashfreeActiveStatusCheck).
 */
@Slf4j
@Service
public class CashfreePaymentManager implements PaymentServiceStrategy {

    private static final String CASHFREE_PRODUCTION_API_BASE = "https://api.cashfree.com/pg";

    private final WebClient webClient;
    /**
     * Same as {@link #webClient} with a 5 s connect and 10 s response timeout, for the order
     * read-back that confirms webhooks ({@link #fetchOrder}). Create-order keeps {@link #webClient}.
     */
    private final WebClient boundedWebClient;

    static final int CHECK_CONNECT_TIMEOUT_MS = 5_000;
    static final java.time.Duration CHECK_RESPONSE_TIMEOUT = java.time.Duration.ofSeconds(10);
    private final ObjectMapper objectMapper;

    /**
     * Base URL of this backend (admin-core-service) for webhook callbacks. Must be
     * reachable by Cashfree. Production/Stage: https://backend-stage.vacademy.io (or
     * your prod URL). Local dev: use ngrok URL or set in env.
     */
    @Value("${payment.webhook.baseurl:https://backend-stage.vacademy.io}")
    private String paymentWebhookBaseUrl;

    /**
     * Learner portal used for the return address when the institute has none configured
     * (see {@link #resolveReturnUrl}).
     */
    @Value("${payment.cashfree.default-learner-portal-url:https://learner.vacademy.io}")
    private String defaultLearnerPortalUrl = DEFAULT_LEARNER_PORTAL_URL;

    static final String DEFAULT_LEARNER_PORTAL_URL = "https://learner.vacademy.io";

    private LearnerPortalOriginResolver learnerPortalOriginResolver;

    public CashfreePaymentManager(WebClient.Builder webClientBuilder, ObjectMapper objectMapper) {
        this.boundedWebClient = webClientBuilder.clone()
                .clientConnector(new ReactorClientHttpConnector(HttpClient.create()
                        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CHECK_CONNECT_TIMEOUT_MS)
                        .responseTimeout(CHECK_RESPONSE_TIMEOUT)))
                .build();
        this.webClient = webClientBuilder.build();
        this.objectMapper = objectMapper;
    }

    @Autowired(required = false)
    void setLearnerPortalOriginResolver(LearnerPortalOriginResolver learnerPortalOriginResolver) {
        this.learnerPortalOriginResolver = learnerPortalOriginResolver;
    }

    @Override
    public PaymentResponseDTO initiatePayment(UserDTO user,
                                              PaymentInitiationRequestDTO request,
                                              Map<String, Object> paymentGatewaySpecificData) {
        log.info("Initiating Cashfree payment for order: {}", request.getOrderId());

        try {
            String appId = (String) paymentGatewaySpecificData.get("clientId");
            String secretKey = (String) paymentGatewaySpecificData.get("clientSecret");
            String baseUrl = (String) paymentGatewaySpecificData.get("baseUrl");
            // For real (production) payments use baseUrl https://api.cashfree.com/pg (then /orders is appended).
            if (!StringUtils.hasText(baseUrl)) {
                baseUrl = CASHFREE_PRODUCTION_API_BASE;
            }

            if (!StringUtils.hasText(appId) || !StringUtils.hasText(secretKey)) {
                throw new VacademyException("Cashfree clientId or clientSecret is missing in configuration.");
            }

            if (request.getAmount() == null || request.getAmount() <= 0) {
                throw new VacademyException("Cashfree payment amount must be greater than zero.");
            }
            if (!StringUtils.hasText(request.getCurrency())) {
                throw new VacademyException("Cashfree currency must be specified.");
            }
            if (!StringUtils.hasText(request.getOrderId())) {
                throw new VacademyException("Cashfree requires a non-null orderId (PaymentLog ID).");
            }

            // Build order payload
            Map<String, Object> orderPayload = buildOrderPayload(user, request);
            String url = baseUrl + "/orders";

            log.info("Calling Cashfree create order API: {}", url);
            log.debug("Cashfree order payload: {}", safeToJson(orderPayload));

            CashfreeOrderResponse cfResponse = webClient.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("x-client-id", appId)
                    .header("x-client-secret", secretKey)
                    .header("x-api-version", "2025-01-01")
                    .bodyValue(orderPayload)
                    .retrieve()
                    .bodyToMono(CashfreeOrderResponse.class)
                    .onErrorResume(WebClientResponseException.class, ex -> {
                        log.error("Cashfree API error. Status: {}, Body: {}", ex.getStatusCode(), ex.getResponseBodyAsString());
                        return Mono.error(new VacademyException("Cashfree API error: " + ex.getResponseBodyAsString()));
                    })
                    .block();

            if (cfResponse == null || !StringUtils.hasText(cfResponse.getOrderId())) {
                throw new VacademyException("Empty or invalid response from Cashfree create order API.");
            }

            log.info("Cashfree order created successfully. cf_order_id={}, order_id={}",
                    cfResponse.getCfOrderId(), cfResponse.getOrderId());

            // The JS SDK must be loaded in the same environment the session was
            // minted in — a sandbox-mode SDK rejects prod sessions ("Broken Link").
            String environment = baseUrl.contains("sandbox") ? "sandbox" : "production";
            return buildPaymentResponse(cfResponse, request, environment);

        } catch (VacademyException e) {
            throw e;
        } catch (Exception e) {
            log.error("Error initiating Cashfree payment", e);
            throw new VacademyException("Error initiating Cashfree payment: " + e.getMessage());
        }
    }

    /**
     * Reads an order back from Cashfree: {@code GET {baseUrl}/orders/{order_id}} with the
     * same credentials and API version as create-order. Used to confirm a webhook's claim
     * against the gateway before a payment is marked paid. Throws on any error, including
     * a missing order, so the caller can tell "not paid" from "could not ask". 5 s connect and
     * 10 s response timeout, 15 s overall.
     */
    public CashfreeOrderStatus fetchOrder(String orderId, Map<String, Object> paymentGatewaySpecificData) {
        if (!StringUtils.hasText(orderId)) {
            throw new VacademyException("Cashfree order id is required");
        }
        if (paymentGatewaySpecificData == null) {
            throw new VacademyException("Cashfree configuration is missing.");
        }
        String appId = (String) paymentGatewaySpecificData.get("clientId");
        String secretKey = (String) paymentGatewaySpecificData.get("clientSecret");
        String baseUrl = (String) paymentGatewaySpecificData.get("baseUrl");
        if (!StringUtils.hasText(baseUrl)) {
            baseUrl = CASHFREE_PRODUCTION_API_BASE;
        }
        if (!StringUtils.hasText(appId) || !StringUtils.hasText(secretKey)) {
            throw new VacademyException("Cashfree clientId or clientSecret is missing in configuration.");
        }

        CashfreeOrderStatus order = boundedWebClient.get()
                .uri(baseUrl + "/orders/{orderId}", orderId)
                .header("x-client-id", appId)
                .header("x-client-secret", secretKey)
                .header("x-api-version", "2025-01-01")
                .retrieve()
                .bodyToMono(CashfreeOrderStatus.class)
                .onErrorResume(WebClientResponseException.class, ex -> Mono.error(new VacademyException(
                        "Cashfree get order failed with status " + ex.getStatusCode().value())))
                .block(java.time.Duration.ofSeconds(15));
        if (order == null || !StringUtils.hasText(order.getOrderStatus())) {
            throw new VacademyException("Empty response from Cashfree get order API.");
        }
        return order;
    }

    Map<String, Object> buildOrderPayload(UserDTO user, PaymentInitiationRequestDTO request) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("order_id", request.getOrderId());
        payload.put("order_amount", request.getAmount());
        payload.put("order_currency", request.getCurrency());

        // Customer details
        Map<String, Object> customer = new HashMap<>();
        String email = request.getEmail();
        if (!StringUtils.hasText(email) && user != null) {
            email = user.getEmail();
        }
        if (StringUtils.hasText(email)) {
            customer.put("customer_email", email);
        }

        // Cashfree rejects the whole order on a malformed customer_phone (user
        // records can hold junk like "323"); send it only when it looks like a
        // real number, normalized to digits with an optional +country prefix.
        String phone = sanitizePhone(user != null ? user.getMobileNumber() : null);
        if (StringUtils.hasText(phone)) {
            customer.put("customer_phone", phone);
        }

        String customerId = user != null ? user.getId() : request.getOrderId();
        customer.put("customer_id", customerId);

        payload.put("customer_details", customer);

        // Order meta
        CashfreeRequestDTO cfRequest = request.getCashfreeRequest();
        String returnUrl = resolveReturnUrl(cfRequest != null ? cfRequest.getReturnUrl() : null,
                request.getOrderId(), request.getInstituteId());

        String notifyUrl = cfRequest != null ? cfRequest.getNotifyUrl() : null;
        if (!StringUtils.hasText(notifyUrl) && StringUtils.hasText(request.getInstituteId())) {
            notifyUrl = constructWebhookCallbackUrl(request.getInstituteId());
        }

        Map<String, Object> orderMeta = new HashMap<>();
        // Cashfree will redirect to this URL after payment, appending order_id etc.
        orderMeta.put("return_url", returnUrl);
        if (StringUtils.hasText(notifyUrl)) {
            orderMeta.put("notify_url", notifyUrl);
        }

        payload.put("order_meta", orderMeta);

        // Optional: tags can carry instituteId for easier webhook resolution
        if (StringUtils.hasText(request.getInstituteId())) {
            Map<String, Object> orderTags = new HashMap<>();
            orderTags.put("instituteId", request.getInstituteId());
            payload.put("order_tags", orderTags);
        }

        return payload;
    }

    /**
     * Where Cashfree sends the learner after paying. The learner app's payment-result page
     * finds the order from {@code orderId} and {@code instituteId} in its query string.
     * <ul>
     *   <li>No return URL in the request (some enrolment flows send it blank): the institute's
     *       learner portal ({@link LearnerPortalOriginResolver}), else
     *       {@code payment.cashfree.default-learner-portal-url}, at
     *       {@code /payment-result?orderId=..&instituteId=..}.</li>
     *   <li>The bare {@code <origin>/payment-result} the learner app sends (no query string):
     *       the same two parameters are added.</li>
     *   <li>Any other URL (one with its own query string, or another page) is kept as sent.</li>
     * </ul>
     */
    String resolveReturnUrl(String requested, String orderId, String instituteId) {
        if (StringUtils.hasText(requested)) {
            String trimmed = requested.trim();
            if (isBarePaymentResultPage(trimmed)) {
                return paymentResultUrl(trimmed.replaceAll("/+$", ""), orderId, instituteId);
            }
            return trimmed;
        }
        String origin = null;
        if (learnerPortalOriginResolver != null) {
            origin = learnerPortalOriginResolver.resolve(instituteId);
        }
        if (!StringUtils.hasText(origin)) {
            origin = StringUtils.hasText(defaultLearnerPortalUrl) ? defaultLearnerPortalUrl.trim()
                    : DEFAULT_LEARNER_PORTAL_URL;
        }
        return paymentResultUrl(origin.replaceAll("/+$", "") + "/payment-result", orderId, instituteId);
    }

    /** {@code http(s)://host/payment-result} with no query string or fragment. */
    private static boolean isBarePaymentResultPage(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            String path = uri.getPath() == null ? "" : uri.getPath().replaceAll("/+$", "");
            return uri.getScheme() != null && uri.getHost() != null && uri.getQuery() == null
                    && uri.getFragment() == null && "/payment-result".equals(path);
        } catch (Exception e) {
            return false;
        }
    }

    private static String paymentResultUrl(String pageUrl, String orderId, String instituteId) {
        StringBuilder url = new StringBuilder(pageUrl);
        char separator = '?';
        if (StringUtils.hasText(orderId)) {
            url.append(separator).append("orderId=").append(encode(orderId));
            separator = '&';
        }
        if (StringUtils.hasText(instituteId)) {
            url.append(separator).append("instituteId=").append(encode(instituteId));
        }
        return url.toString();
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    /**
     * Returns the phone normalized to Cashfree's accepted shapes (10-digit Indian
     * or +<country><number>), or null when it can't be salvaged — omitting the
     * field beats failing the entire order create on validation.
     */
    private String sanitizePhone(String rawPhone) {
        if (!StringUtils.hasText(rawPhone)) {
            return null;
        }
        boolean hadPlus = rawPhone.trim().startsWith("+");
        String digits = rawPhone.replaceAll("[^0-9]", "");
        // Strip Indian trunk/country prefixes down to the 10-digit national number.
        if (!hadPlus && digits.length() == 11 && digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        if (digits.length() == 12 && digits.startsWith("91")) {
            return "+".concat(digits);
        }
        if (digits.length() == 10) {
            return hadPlus ? null : digits;
        }
        // International: keep only when it was explicitly +prefixed and plausible.
        if (hadPlus && digits.length() >= 8 && digits.length() <= 15) {
            return "+".concat(digits);
        }
        return null;
    }

    private String constructWebhookCallbackUrl(String instituteId) {
        String baseUrl = StringUtils.hasText(paymentWebhookBaseUrl) ? paymentWebhookBaseUrl : "https://backend-stage.vacademy.io";
        String webhookUrl = baseUrl.trim().replaceAll("/$", "") + "/admin-core-service/payments/webhook/callback/cashfree?instituteId=" + instituteId;
        log.info("Cashfree notify (webhook) URL being sent: {}", webhookUrl);
        return webhookUrl;
    }

    private PaymentResponseDTO buildPaymentResponse(CashfreeOrderResponse cfResponse,
                                                    PaymentInitiationRequestDTO request,
                                                    String environment) {
        Map<String, Object> responseData = new HashMap<>();
        responseData.put("cfOrderId", cfResponse.getCfOrderId());
        responseData.put("orderId", cfResponse.getOrderId());
        responseData.put("paymentSessionId", cfResponse.getPaymentSessionId());
        responseData.put("status", cfResponse.getOrderStatus());
        responseData.put("environment", environment);

        // Typically, order_status will be "ACTIVE" until payment completes.
        PaymentStatusEnum paymentStatus = PaymentStatusEnum.PAYMENT_PENDING;
        if ("PAID".equalsIgnoreCase(cfResponse.getOrderStatus()) || "SUCCESS".equalsIgnoreCase(cfResponse.getOrderStatus())) {
            paymentStatus = PaymentStatusEnum.PAID;
        } else if ("FAILED".equalsIgnoreCase(cfResponse.getOrderStatus()) || "CANCELLED".equalsIgnoreCase(cfResponse.getOrderStatus())) {
            paymentStatus = PaymentStatusEnum.FAILED;
        }
        responseData.put("paymentStatus", paymentStatus.name());

        PaymentResponseDTO dto = new PaymentResponseDTO();
        dto.setOrderId(request.getOrderId());
        dto.setResponseData(responseData);
        dto.setMessage("Cashfree order created");

        log.debug("Built Cashfree payment response: {}", safeToJson(dto));
        return dto;
    }

    private String safeToJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            return String.valueOf(obj);
        }
    }

    @Override
    public Map<String, Object> createCustomer(UserDTO user,
                                              PaymentInitiationRequestDTO request,
                                              Map<String, Object> paymentGatewaySpecificData) {
        // For basic Cashfree hosted checkout, explicit customer creation is not required.
        // We still return a minimal map for consistency with other gateways.
        Map<String, Object> response = new HashMap<>();
        if (user != null) {
            response.put("customerId", user.getId());
            response.put("email", user.getEmail());
            response.put("contact", user.getMobileNumber());
        }
        return response;
    }

    @Override
    public Map<String, Object> createCustomerForUnknownUser(String email,
                                                            PaymentInitiationRequestDTO request,
                                                            Map<String, Object> paymentGatewaySpecificData) {
        Map<String, Object> response = new HashMap<>();
        response.put("customerId", "anon_" + System.currentTimeMillis());
        response.put("email", email);
        return response;
    }

    @Override
    public Map<String, Object> findCustomerByEmail(String email,
                                                   Map<String, Object> paymentGatewaySpecificData) {
        // No direct Cashfree customer lookup implemented for now.
        return null;
    }

    /**
     * Minimal response DTO for Cashfree create order API.
     * Fields and names are based on current Cashfree PG documentation and can be
     * extended if you need more data from the response.
     */
    public static class CashfreeOrderResponse {
        @JsonProperty("cf_order_id")
        private String cfOrderId;
        @JsonProperty("order_id")
        private String orderId;
        @JsonProperty("payment_session_id")
        private String paymentSessionId;
        @JsonProperty("order_status")
        private String orderStatus;

        public String getCfOrderId() {
            return cfOrderId;
        }

        public void setCfOrderId(String cfOrderId) {
            this.cfOrderId = cfOrderId;
        }

        public String getOrderId() {
            return orderId;
        }

        public void setOrderId(String orderId) {
            this.orderId = orderId;
        }

        public String getPaymentSessionId() {
            return paymentSessionId;
        }

        public void setPaymentSessionId(String paymentSessionId) {
            this.paymentSessionId = paymentSessionId;
        }

        public String getOrderStatus() {
            return orderStatus;
        }

        public void setOrderStatus(String orderStatus) {
            this.orderStatus = orderStatus;
        }
    }

    /** The fields of Cashfree's order entity that the webhook check compares. */
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public static class CashfreeOrderStatus {
        @JsonProperty("order_id")
        private String orderId;
        @JsonProperty("order_status")
        private String orderStatus;
        @JsonProperty("order_amount")
        private java.math.BigDecimal orderAmount;
        @JsonProperty("order_currency")
        private String orderCurrency;

        public CashfreeOrderStatus() {
        }

        public CashfreeOrderStatus(String orderId, String orderStatus, java.math.BigDecimal orderAmount,
                String orderCurrency) {
            this.orderId = orderId;
            this.orderStatus = orderStatus;
            this.orderAmount = orderAmount;
            this.orderCurrency = orderCurrency;
        }

        public String getOrderId() {
            return orderId;
        }

        public String getOrderStatus() {
            return orderStatus;
        }

        public java.math.BigDecimal getOrderAmount() {
            return orderAmount;
        }

        public String getOrderCurrency() {
            return orderCurrency;
        }
    }
}

