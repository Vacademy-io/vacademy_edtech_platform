package vacademy.io.admin_core_service.features.audience.service;

import java.util.Locale;
import java.util.Set;

/**
 * Where a lead came from, as a family of {@code audience_response.source_type} values. Vendors and
 * screens write many names for the same thing (META_LEAD_ADS, FACEBOOK_ADS, ZOHO_FORMS, WEBSITE_FORM),
 * so scoring (P11), the engine's first-touch order (R3), what the engine's AI is told (R4) and the
 * evening acknowledgement (R7) all read the family, not the raw name.
 *
 * <p>INBOUND families are people who came to the institute: a form, an ad form, a call, a chat, a
 * visit, a sign-up, an event registration or a referral. IMPORT and COLD_PROSPECT never contacted us.
 *
 * <p>{@code addedByStaff} is true when a staff member created the row (audience_response.created_by_user_id
 * is set: the admin Add lead screen and the CSV import). The CSV import and the API sample both send
 * AUDIENCE_CAMPAIGN, the same name a public form sends, so a staff-created AUDIENCE_CAMPAIGN row is
 * read as an import: cold by default. The admin Add lead screen sends WALK_IN, which stays inbound.
 */
public enum LeadSourceFamily {
    PAID_AD(true, "an ad form", 85),
    FORM(true, "a form on the institute's website or page", 70),
    INBOUND_CALL(true, "a phone call to the institute", 85),
    CHAT(true, "a WhatsApp or website chat", 75),
    WALK_IN(true, "a visit or a front-desk enquiry", 85),
    SELF_SIGNUP(true, "signing up on the institute's website", 70),
    EVENT(true, "registering for a webinar, test, demo or booking", 75),
    REFERRAL(true, "a referral", 80),
    IMPORT(false, "a list the institute uploaded or typed in", 40),
    COLD_PROSPECT(false, "the institute's own research (they never contacted us)", 30),
    UNKNOWN(false, "an unknown source", 50);

    private final boolean inbound;
    private final String label;
    private final int defaultScore;

    LeadSourceFamily(boolean inbound, String label, int defaultScore) {
        this.inbound = inbound;
        this.label = label;
        this.defaultScore = defaultScore;
    }

    /** True when the person contacted the institute themselves. */
    public boolean inbound() {
        return inbound;
    }

    /** Plain words for the source, for the engine's AI and for people. */
    public String label() {
        return label;
    }

    /** Source-quality score (0 to 100) when the exact source name has no score of its own. */
    public int defaultScore() {
        return defaultScore;
    }

    private static final Set<String> CHAT_SOURCES = Set.of("WHATSAPP_FLOW", "SITE_ASSISTANT", "CHATBOT", "WHATSAPP");
    private static final Set<String> EVENT_SOURCES = Set.of("LIVE_SESSION", "OPEN_ASSESSMENT", "WEBINAR",
            "AUDIENCE_BOOKING", "PRODUCT_DEMO", "DEMO_GUIDE", "QUIZ", "EXTERNAL_PARTICIPANT");
    private static final Set<String> SIGNUP_SOURCES = Set.of("SELF_SIGNUP", "PRODUCT_SIGNUP");
    private static final Set<String> FORM_SOURCES = Set.of("COURSE_CATALOGUE", "PRODUCT_PAGE", "CATALOG_API",
            "ENQUIRY", "LANDING_PAGE", "GOOGLE_FORMS", "ZOHO_FORMS", "TYPEFORM");
    private static final Set<String> IMPORT_SOURCES = Set.of("IMPORT", "BULK_IMPORT", "BULK_UPLOAD", "CSV",
            "CSV_IMPORT", "MANUAL", "BULK_MANUAL", "EXCEL");
    private static final Set<String> AD_PLATFORMS = Set.of("FACEBOOK", "INSTAGRAM", "META");
    /** Names both a public form and the CSV import send. */
    private static final Set<String> SHARED_FORM_SOURCES = Set.of("AUDIENCE_CAMPAIGN", "AUDIENCE_RESPONSE");

    public static LeadSourceFamily of(String sourceType, boolean addedByStaff) {
        if (sourceType == null || sourceType.isBlank()) return addedByStaff ? IMPORT : UNKNOWN;
        String s = sourceType.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        if ("LEAD_AGENT".equals(s)) return COLD_PROSPECT;
        if (s.contains("LEAD_ADS") || s.endsWith("_ADS") || s.endsWith("_AD") || AD_PLATFORMS.contains(s)) return PAID_AD;
        if ("INBOUND_CALL".equals(s) || "MISSED_CALL".equals(s) || "IVR".equals(s)) return INBOUND_CALL;
        if (CHAT_SOURCES.contains(s)) return CHAT;
        if ("WALK_IN".equals(s) || "FRONT_DESK".equals(s)) return WALK_IN;
        if (SIGNUP_SOURCES.contains(s)) return SELF_SIGNUP;
        if (EVENT_SOURCES.contains(s)) return EVENT;
        if (s.startsWith("REFERRAL") || s.startsWith("REFERENCE")) return REFERRAL;
        if (IMPORT_SOURCES.contains(s)) return IMPORT;
        if (SHARED_FORM_SOURCES.contains(s)) return addedByStaff ? IMPORT : FORM;
        if (s.startsWith("WEBSITE") || FORM_SOURCES.contains(s) || s.endsWith("_FORMS") || s.endsWith("_FORM")) return FORM;
        return addedByStaff ? IMPORT : UNKNOWN;
    }
}
