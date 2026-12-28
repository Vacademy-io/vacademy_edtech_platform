package vacademy.io.admin_core_service.features.engagement.service;

import java.time.ZoneId;
import java.util.Map;

/**
 * Q9: a person's time zone from their phone's country code, so quiet hours and "now" are theirs, not
 * the institute's. Only countries with one zone are mapped: +1 (US/Canada), +7, +61, +55, +52 and +62
 * span several, and a guess there could put a message in someone's night, so they fall back to the
 * institute's zone, as does a number stored without a country code.
 */
public final class LeadTimeZones {

    private LeadTimeZones() {}

    private static final Map<String, String> BY_DIAL_CODE = Map.ofEntries(
            Map.entry("91", "Asia/Kolkata"), Map.entry("92", "Asia/Karachi"), Map.entry("880", "Asia/Dhaka"),
            Map.entry("977", "Asia/Kathmandu"), Map.entry("94", "Asia/Colombo"), Map.entry("975", "Asia/Thimphu"),
            Map.entry("960", "Indian/Maldives"), Map.entry("93", "Asia/Kabul"),
            Map.entry("971", "Asia/Dubai"), Map.entry("966", "Asia/Riyadh"), Map.entry("974", "Asia/Qatar"),
            Map.entry("968", "Asia/Muscat"), Map.entry("965", "Asia/Kuwait"), Map.entry("973", "Asia/Bahrain"),
            Map.entry("972", "Asia/Jerusalem"), Map.entry("962", "Asia/Amman"), Map.entry("961", "Asia/Beirut"),
            Map.entry("964", "Asia/Baghdad"), Map.entry("98", "Asia/Tehran"), Map.entry("90", "Europe/Istanbul"),
            Map.entry("65", "Asia/Singapore"), Map.entry("60", "Asia/Kuala_Lumpur"), Map.entry("66", "Asia/Bangkok"),
            Map.entry("63", "Asia/Manila"), Map.entry("84", "Asia/Ho_Chi_Minh"), Map.entry("81", "Asia/Tokyo"),
            Map.entry("82", "Asia/Seoul"), Map.entry("86", "Asia/Shanghai"), Map.entry("852", "Asia/Hong_Kong"),
            Map.entry("44", "Europe/London"), Map.entry("353", "Europe/Dublin"), Map.entry("49", "Europe/Berlin"),
            Map.entry("33", "Europe/Paris"), Map.entry("39", "Europe/Rome"), Map.entry("34", "Europe/Madrid"),
            Map.entry("31", "Europe/Amsterdam"), Map.entry("32", "Europe/Brussels"), Map.entry("41", "Europe/Zurich"),
            Map.entry("46", "Europe/Stockholm"), Map.entry("47", "Europe/Oslo"), Map.entry("45", "Europe/Copenhagen"),
            Map.entry("48", "Europe/Warsaw"), Map.entry("27", "Africa/Johannesburg"), Map.entry("234", "Africa/Lagos"),
            Map.entry("254", "Africa/Nairobi"), Map.entry("256", "Africa/Kampala"), Map.entry("255", "Africa/Dar_es_Salaam"),
            Map.entry("233", "Africa/Accra"), Map.entry("20", "Africa/Cairo"), Map.entry("64", "Pacific/Auckland"));

    /**
     * The zone of an international number ("+44 7700...", "0044...", or a stored "919876543210"), or
     * null when the number has no country code or its country spans several zones. A bare 10-digit
     * number and a number with a trunk 0 have no country code.
     */
    public static ZoneId forPhone(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        String digits = trimmed.replaceAll("[^0-9]", "");
        if (trimmed.startsWith("00")) digits = digits.substring(2);
        boolean international = trimmed.startsWith("+") || trimmed.startsWith("00");
        // Stored without "+": more than 10 digits that do not start with a trunk 0 begin with a country code.
        if (!international && (digits.length() <= 10 || digits.startsWith("0"))) return null;
        if (digits.length() < 8) return null;
        for (int len = 3; len >= 1; len--) {
            String zone = BY_DIAL_CODE.get(digits.substring(0, len));
            if (zone != null) return ZoneId.of(zone);
        }
        return null;
    }
}
