package vacademy.io.admin_core_service.features.product_config.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A product's settings, as the health dashboard edits them. The first block is also what other
 * services read (common ProductConfigDTO, which ignores the rest): the alert and pricing fields
 * stay here so changing them never needs a common library release.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ProductSettingsDTO {
    private String productKey;
    private String displayName;
    private String fromEmail;
    private String fromName;
    private String websiteUrl;
    private String contactEmail;
    private String themeColor;
    private String logoUrl;
    /** Public https PNG/JPG shown at the top of the product's mails (OTP). SVG does not show in Gmail. */
    private String emailLogoUrl;
    private String appPath;
    private String loginUrl;
    private Integer trialDays;
    private Boolean selfSignupEnabled;
    private String returnHosts;

    /** Credits a new institute of this product opens with. None keeps the platform's default. */
    private Integer demoCredits;
    /** Credits the one-screen demo (name, email, phone, no code) opens with. None uses demoCredits. */
    private Integer demoPortalCredits;
    /** Institute whose CRM gets every instant-demo sign-up as a lead (our own admin institute). Empty: no lead. */
    private String demoLeadsInstituteId;
    /** Name of that lead list, used when it is created. Empty: "Product <name> ( Instant - Demo )". */
    private String demoLeadsListName;
    /** Comma-separated: who gets the new sign-up mail. */
    private String signupAlertEmails;
    /** Comma-separated, digits with the country code: who gets the new sign-up WhatsApp. */
    private String signupAlertWhatsapp;
    /** The approved template on the platform WhatsApp account, and its language. */
    private String signupAlertTemplate;
    private String signupAlertLanguage;
    /** The WhatsApp Business Account the template lives on. An id, not a secret. */
    private String whatsappWabaId;

    /** Paid plans shown on the product's website, in order. */
    private java.util.List<ProductPlanDTO> plans;
    /** How long a plan and its credits last, in months. */
    private Integer planValidityMonths;
    /** Price of one extra credit after a plan's credits are used, in rupees. */
    private java.math.BigDecimal extraCreditPriceInr;
    /** Rupees before GST, charged once on a workspace's first payment (setup, training, a week of support). Null/0 = none. */
    private Integer setupFeeInr;

    /** How this product's self sign-up differs from the default. None = the default. */
    private SignupRulesDTO signupRules;

    /** Links the sign-up welcome mail lists, in order (the product's video tutorials). None = no list. */
    private java.util.List<ProductLinkDTO> welcomeLinks;

    /** Short links on the product's website (&lt;website&gt;/&lt;code&gt;), each with a source and campaign. None = no list. */
    private java.util.List<ProductShortLinkDTO> shortLinks;

    private String updatedBy;
    private String updatedAt;
}
