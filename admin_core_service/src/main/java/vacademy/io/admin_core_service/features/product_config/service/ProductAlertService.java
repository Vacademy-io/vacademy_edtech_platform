package vacademy.io.admin_core_service.features.product_config.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.util.HtmlUtils;
import vacademy.io.admin_core_service.features.notification.dto.UnifiedSendRequest;
import vacademy.io.admin_core_service.features.notification_service.service.NotificationService;
import vacademy.io.admin_core_service.features.product_config.dto.AlertResultDTO;
import vacademy.io.admin_core_service.features.product_config.dto.AlertTemplateDTO;
import vacademy.io.admin_core_service.features.product_config.dto.ProductSettingsDTO;
import vacademy.io.admin_core_service.features.product_config.dto.PurchaseEventDTO;
import vacademy.io.admin_core_service.features.product_config.dto.SignupEventDTO;
import vacademy.io.common.exceptions.VacademyException;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tells the team about a new sign-up, by mail and WhatsApp, to the people on the product's settings.
 * Never in the way of the sign-up: every failure is recorded per recipient and nothing is thrown.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductAlertService {

    static final String DEFAULT_TEMPLATE = "product_signup_alert";
    static final String DEFAULT_LANGUAGE = "en";
    /** Variables are the same for every product, so one approved template serves them all. */
    static final String DEFAULT_BODY = "New {{1}} sign-up.\n\n"
            + "Name: {{2}}\n"
            + "Institute: {{3}}\n"
            + "Email: {{4}}\n"
            + "Phone: {{5}}\n"
            + "Signed up with: {{6}}\n"
            + "Trial ends: {{7}}\n\n"
            + "Automatic alert from your product settings.";
    static final int VARIABLE_COUNT = 7;
    private static final List<String> SAMPLES = List.of("Evalezy", "Rahul Sharma", "Sunrise School",
            "rahul@example.com", "919876543210", "Email OTP", "8 Nov 2026");

    /** The purchase alert: one approved template for every product, same recipients as the sign-up alert. */
    static final String PURCHASE_TEMPLATE = "product_purchase_alert";
    static final String PURCHASE_BODY = "New {{1}} purchase ({{2}}).\n\n"
            + "Institute: {{3}}\n"
            + "Email: {{4}}\n"
            + "Phone: {{5}}\n"
            + "Plan: {{6}}\n"
            + "Amount paid: {{7}}\n"
            + "Paid on: {{8}}\n\n"
            + "Automatic alert from your product settings.";
    static final int PURCHASE_VARIABLE_COUNT = 8;
    private static final List<String> PURCHASE_SAMPLES = List.of("Evalezy", "New purchase", "Sunrise School",
            "rahul@example.com", "919876543210", "Starter", "Rs 29,500", "8 Nov 2026");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\d+)}}");
    private static final int MAX_VARIABLE_LENGTH = 200;

    private final PlatformProductService products;
    private final PlatformWhatsAppClient whatsApp;
    private final NotificationService notifications;

    public AlertResultDTO signupCompleted(String productKey, SignupEventDTO event) {
        return send(products.get(productKey), event, false);
    }

    /**
     * A sign-up that was started and not finished (ProductSignupStartService): the same alert, to
     * the same people, saying so, with the plan the person was after. Never throws.
     */
    public AlertResultDTO signupAbandoned(String productKey, SignupEventDTO event) {
        try {
            ProductSettingsDTO product = products.get(productKey);
            String method = ProductSignupStartService.ABANDONED_METHOD
                    + (StringUtils.hasText(event.getPlan()) ? " (plan: " + oneLine(event.getPlan()) + ")" : "");
            SignupEventDTO shown = event.toBuilder().instituteId(null).method(method).trialEnds("-").build();
            AlertResultDTO result = new AlertResultDTO();
            String who = StringUtils.hasText(event.getInstituteName()) ? event.getInstituteName() : event.getEmail();
            String subject = oneLine(product.getDisplayName()) + " sign-up started, not finished: " + oneLine(who);
            String html = mailBody(product, shown).replace("<strong>New ", "<strong>Unfinished ");
            for (String to : split(product.getSignupAlertEmails())) {
                result.add("EMAIL", to, sendMail(product, shown.getInstituteId(), to, subject, html));
            }
            List<String> variables = variables(product, shown);
            for (String to : split(product.getSignupAlertWhatsapp())) {
                result.add("WHATSAPP", to, sendWhatsApp(product, to, variables));
            }
            return result;
        } catch (Exception e) {
            log.warn("[signup-alert] unfinished sign-up of {} not reported: {}", productKey, e.getMessage());
            return new AlertResultDTO();
        }
    }

    /**
     * A plan was paid for: mail and WhatsApp to the same people as the sign-up alert, saying who
     * paid for what and how much. Never throws.
     */
    public AlertResultDTO purchaseCompleted(String productKey, PurchaseEventDTO event) {
        try {
            return sendPurchase(products.get(productKey), event, false);
        } catch (Exception e) {
            log.warn("[purchase-alert] purchase for product {} not reported: {}", productKey, e.getMessage());
            return new AlertResultDTO();
        }
    }

    /** A sample purchase alert to the saved recipients, to check the setup end to end. */
    public AlertResultDTO sendPurchaseTest(String productKey) {
        PurchaseEventDTO sample = PurchaseEventDTO.builder()
                .instituteName("Test institute").email("test@example.com").phone("919876543210")
                .location("Pune, Maharashtra").kind("New purchase").plan("Test plan").amount("Rs 0")
                .paidOn("-").invoiceNumber("-").build();
        return sendPurchase(products.get(productKey), sample, true);
    }

    public AlertTemplateDTO purchaseTemplate(String productKey) {
        ProductSettingsDTO product = products.get(productKey);
        String language = language(product);
        if (!StringUtils.hasText(product.getWhatsappWabaId())) {
            return AlertTemplateDTO.builder().name(PURCHASE_TEMPLATE).language(language).body(PURCHASE_BODY)
                    .status("NOT_REGISTERED").build();
        }
        AlertTemplateDTO found = meta(() -> whatsApp.findTemplate(product.getWhatsappWabaId(), PURCHASE_TEMPLATE, language));
        if (found.getBody() == null) {
            found.setBody(PURCHASE_BODY);
        }
        return found;
    }

    public AlertTemplateDTO registerPurchaseTemplate(String productKey, String body) {
        ProductSettingsDTO product = products.get(productKey);
        if (!StringUtils.hasText(product.getWhatsappWabaId())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Save the WhatsApp Business Account id first");
        }
        String text = StringUtils.hasText(body) ? body.trim() : PURCHASE_BODY;
        requireAllVariables(text, PURCHASE_VARIABLE_COUNT);
        String language = language(product);
        meta(() -> {
            whatsApp.createTemplate(product.getWhatsappWabaId(), PURCHASE_TEMPLATE, language, text, PURCHASE_SAMPLES);
            return null;
        });
        return purchaseTemplate(productKey);
    }

    /** A sample alert to the saved recipients, to check the setup end to end. */
    public AlertResultDTO sendTest(String productKey) {
        SignupEventDTO sample = SignupEventDTO.builder()
                .fullName("Test sign-up")
                .instituteName("Test institute")
                .email("test@example.com")
                .phone("919876543210")
                .method("Test alert")
                .trialEnds("-")
                .build();
        return send(products.get(productKey), sample, true);
    }

    public AlertTemplateDTO template(String productKey) {
        ProductSettingsDTO product = products.get(productKey);
        String name = templateName(product);
        String language = language(product);
        if (!StringUtils.hasText(product.getWhatsappWabaId())) {
            return AlertTemplateDTO.builder().name(name).language(language).body(DEFAULT_BODY)
                    .status("NOT_REGISTERED").build();
        }
        AlertTemplateDTO found = meta(() -> whatsApp.findTemplate(product.getWhatsappWabaId(), name, language));
        if (found.getBody() == null) {
            found.setBody(DEFAULT_BODY);
        }
        return found;
    }

    public AlertTemplateDTO registerTemplate(String productKey, String body) {
        ProductSettingsDTO product = products.get(productKey);
        if (!StringUtils.hasText(product.getWhatsappWabaId())) {
            throw new VacademyException(HttpStatus.BAD_REQUEST, "Save the WhatsApp Business Account id first");
        }
        String text = StringUtils.hasText(body) ? body.trim() : DEFAULT_BODY;
        requireAllVariables(text);
        String name = templateName(product);
        String language = language(product);
        meta(() -> {
            whatsApp.createTemplate(product.getWhatsappWabaId(), name, language, text, SAMPLES);
            return null;
        });
        return template(productKey);
    }

    /** {{1}} to {{7}}, each at least once and nothing else: alerts always send all seven. */
    static void requireAllVariables(String body) {
        requireAllVariables(body, VARIABLE_COUNT);
    }

    /** {{1}} to {{count}}, each at least once and nothing else. */
    static void requireAllVariables(String body, int count) {
        boolean[] seen = new boolean[count + 1];
        Matcher matcher = PLACEHOLDER.matcher(body);
        while (matcher.find()) {
            int n = Integer.parseInt(matcher.group(1));
            if (n < 1 || n > count) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "Only {{1}} to {{" + count + "}} can be used");
            }
            seen[n] = true;
        }
        for (int n = 1; n <= count; n++) {
            if (!seen[n]) {
                throw new VacademyException(HttpStatus.BAD_REQUEST, "The message must use {{" + n + "}}");
            }
        }
    }

    private AlertResultDTO send(ProductSettingsDTO product, SignupEventDTO event, boolean test) {
        AlertResultDTO result = new AlertResultDTO();
        String subject = (test ? "[Test] " : "") + "New " + oneLine(product.getDisplayName()) + " sign-up: "
                + oneLine(event.getInstituteName());
        String html = mailBody(product, event);
        for (String to : split(product.getSignupAlertEmails())) {
            result.add("EMAIL", to, sendMail(product, event.getInstituteId(), to, subject, html));
        }
        List<String> variables = variables(product, event);
        for (String to : split(product.getSignupAlertWhatsapp())) {
            result.add("WHATSAPP", to, sendWhatsApp(product, to, variables));
        }
        result.getDeliveries().stream().filter(d -> !d.isSent()).forEach(d ->
                log.warn("[signup-alert] {} {} not sent for product {}: {}", d.getChannel(), mask(d.getTo()),
                        product.getProductKey(), d.getError()));
        return result;
    }

    private AlertResultDTO sendPurchase(ProductSettingsDTO product, PurchaseEventDTO event, boolean test) {
        AlertResultDTO result = new AlertResultDTO();
        String subject = (test ? "[Test] " : "") + oneLine(product.getDisplayName()) + " purchase: "
                + oneLine(event.getInstituteName()) + ", " + oneLine(event.getPlan()) + ", " + oneLine(event.getAmount());
        String html = purchaseMailBody(product, event);
        for (String to : split(product.getSignupAlertEmails())) {
            result.add("EMAIL", to, sendMail(product, event.getInstituteId(), to, subject, html));
        }
        List<String> variables = purchaseVariables(product, event);
        for (String to : split(product.getSignupAlertWhatsapp())) {
            result.add("WHATSAPP", to, sendWhatsApp(product, to, PURCHASE_TEMPLATE, variables));
        }
        result.getDeliveries().stream().filter(d -> !d.isSent()).forEach(d ->
                log.warn("[purchase-alert] {} {} not sent for product {}: {}", d.getChannel(), mask(d.getTo()),
                        product.getProductKey(), d.getError()));
        return result;
    }

    private static String purchaseMailBody(ProductSettingsDTO product, PurchaseEventDTO event) {
        StringBuilder rows = new StringBuilder();
        row(rows, "Type", event.getKind());
        row(rows, "Institute", event.getInstituteName());
        row(rows, "Email", event.getEmail());
        row(rows, "Phone", event.getPhone());
        row(rows, "Location", event.getLocation());
        row(rows, "Plan", event.getPlan());
        row(rows, "Amount paid", event.getAmount());
        row(rows, "Paid on", event.getPaidOn());
        row(rows, "Invoice", event.getInvoiceNumber());
        return "<div style=\"font-family:Arial,sans-serif;font-size:14px;color:#111\">"
                + "<p><strong>New " + HtmlUtils.htmlEscape(valueOr(product.getDisplayName())) + " purchase</strong></p>"
                + "<table cellpadding=\"6\" style=\"border-collapse:collapse\">" + rows + "</table></div>";
    }

    /** In the order of PURCHASE_BODY: product, type, institute, email, phone, plan, amount, paid on. */
    static List<String> purchaseVariables(ProductSettingsDTO product, PurchaseEventDTO event) {
        return List.of(variable(product.getDisplayName()), variable(event.getKind()), variable(event.getInstituteName()),
                variable(event.getEmail()), variable(event.getPhone()), variable(event.getPlan()),
                variable(event.getAmount()), variable(event.getPaidOn()));
    }

    private String sendMail(ProductSettingsDTO product, String instituteId, String to, String subject, String html) {
        try {
            notifications.sendUnified(UnifiedSendRequest.builder()
                    .instituteId(instituteId != null ? instituteId : "")
                    .channel("EMAIL")
                    .recipients(List.of(UnifiedSendRequest.Recipient.builder().email(to).build()))
                    .options(UnifiedSendRequest.SendOptions.builder()
                            .emailSubject(subject)
                            .emailBody(html)
                            .emailType("UTILITY_EMAIL")
                            .fromEmail(product.getFromEmail())
                            .fromName(product.getFromName())
                            .source("product-signup-alert")
                            .build())
                    .build());
            return null;
        } catch (Exception e) {
            return "The mail could not be sent";
        }
    }

    private String sendWhatsApp(ProductSettingsDTO product, String to, List<String> variables) {
        return sendWhatsApp(product, to, templateName(product), variables);
    }

    private String sendWhatsApp(ProductSettingsDTO product, String to, String template, List<String> variables) {
        try {
            return whatsApp.sendTemplate(to, template, language(product), variables);
        } catch (Exception e) {
            return "WhatsApp could not be reached";
        }
    }

    /** The sign-up form is public, so everything in the mail is escaped. */
    private static String mailBody(ProductSettingsDTO product, SignupEventDTO event) {
        StringBuilder rows = new StringBuilder();
        row(rows, "Name", event.getFullName());
        row(rows, "Institute", event.getInstituteName());
        row(rows, "Email", event.getEmail());
        row(rows, "Phone", event.getPhone());
        row(rows, "Country", event.getCountry());
        row(rows, "Signed up with", event.getMethod());
        row(rows, "Came from", event.getSource());
        row(rows, "UTM", utmLine(event));
        row(rows, "Trial ends", event.getTrialEnds());
        return "<div style=\"font-family:Arial,sans-serif;font-size:14px;color:#111\">"
                + "<p><strong>New " + HtmlUtils.htmlEscape(valueOr(product.getDisplayName())) + " sign-up</strong></p>"
                + "<table cellpadding=\"6\" style=\"border-collapse:collapse\">" + rows + "</table></div>";
    }

    /** "source / medium / campaign / content / term", the parts the visit had; null when it had none. */
    static String utmLine(SignupEventDTO event) {
        String line = java.util.stream.Stream.of(event.getUtmSource(), event.getUtmMedium(), event.getUtmCampaign(),
                        event.getUtmContent(), event.getUtmTerm())
                .filter(StringUtils::hasText).map(String::trim)
                .collect(java.util.stream.Collectors.joining(" / "));
        return line.isEmpty() ? null : line;
    }

    private static void row(StringBuilder rows, String label, String value) {
        if (StringUtils.hasText(value)) {
            rows.append("<tr><td style=\"color:#555\">").append(label).append("</td><td>")
                    .append(HtmlUtils.htmlEscape(value)).append("</td></tr>");
        }
    }

    /** Meta refuses a blank variable, line breaks, tabs and long runs of spaces. */
    static List<String> variables(ProductSettingsDTO product, SignupEventDTO event) {
        return List.of(variable(product.getDisplayName()), variable(event.getFullName()),
                variable(event.getInstituteName()), variable(event.getEmail()), variable(event.getPhone()),
                variable(event.getMethod()), variable(event.getTrialEnds()));
    }

    private static String variable(String value) {
        String clean = oneLine(value);
        if (clean.isEmpty()) {
            return "-";
        }
        return clean.length() <= MAX_VARIABLE_LENGTH ? clean : clean.substring(0, MAX_VARIABLE_LENGTH);
    }

    private static String oneLine(String value) {
        return value == null ? "" : value.replaceAll("\\s+", " ").trim();
    }

    private static String valueOr(String value) {
        return value == null ? "" : value;
    }

    private static List<String> split(String list) {
        if (!StringUtils.hasText(list)) {
            return List.of();
        }
        return Arrays.stream(list.split(",")).map(String::trim).filter(StringUtils::hasText).toList();
    }

    private static String mask(String to) {
        return to.length() <= 4 ? "****" : "****" + to.substring(to.length() - 4);
    }

    private static String templateName(ProductSettingsDTO product) {
        return StringUtils.hasText(product.getSignupAlertTemplate()) ? product.getSignupAlertTemplate() : DEFAULT_TEMPLATE;
    }

    private static String language(ProductSettingsDTO product) {
        return StringUtils.hasText(product.getSignupAlertLanguage()) ? product.getSignupAlertLanguage() : DEFAULT_LANGUAGE;
    }

    private static <T> T meta(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (IllegalStateException e) {
            throw new VacademyException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
    }
}
