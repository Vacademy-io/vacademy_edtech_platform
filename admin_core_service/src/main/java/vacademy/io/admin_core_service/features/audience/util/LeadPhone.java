package vacademy.io.admin_core_service.features.audience.util;

/**
 * Turns the phone a lead form (webhook, Meta, Zoho) sent into the stored shape:
 * digits with the country code and no '+'.
 *
 * <p>Only a bare Indian mobile gets "91": exactly 10 digits and a first digit of 6-9. A value
 * written with a leading '+' already states its country code, even when it is 10 digits long
 * ("+65 8123 4567"), and a 10-digit number that no Indian mobile starts with (a UAE "050 612
 * 9089", a US "310 727 5009" is ambiguous only by its first digit) is not an Indian number.
 * Putting "91" in front of those gave Gulf and US leads a fake Indian number that nobody
 * could call or message. Every other value is kept as its digits.
 */
public final class LeadPhone {

    private LeadPhone() {}

    public static String normalize(String raw) {
        if (raw == null) return null;
        String value = raw.trim();
        String digits = value.replaceAll("[^0-9]", "");
        if (value.startsWith("+")) return digits;
        if (digits.length() == 10 && "6789".indexOf(digits.charAt(0)) >= 0) return "91" + digits;
        return digits;
    }
}
