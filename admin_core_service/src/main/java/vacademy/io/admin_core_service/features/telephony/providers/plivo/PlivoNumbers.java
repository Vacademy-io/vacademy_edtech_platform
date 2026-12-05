package vacademy.io.admin_core_service.features.telephony.providers.plivo;

import vacademy.io.admin_core_service.features.telephony.core.PhoneNumbers;

/**
 * The number format Plivo is handed, both on Create-a-Call and in answer XML:
 * digits with the country code and no leading '+' (a "+91..." value makes the
 * carrier reject the call).
 *
 * <p>Many stored numbers are bare Indian national numbers. Sent like that, a
 * counsellor's phone never rings, or the bridge drops the moment the counsellor
 * answers because the contact cannot be routed. Only those two shapes get "91":
 * 10 digits, or the same behind a trunk "0". A value written with a leading '+'
 * already states its country code (some, like "+65 8123 4567", are 10 digits
 * long), and every other length is passed through as its digits.
 */
final class PlivoNumbers {

    private PlivoNumbers() {}

    static String dial(String raw) {
        if (raw == null) return null;
        // "9876543210.0" is a spreadsheet float artefact; see PhoneNumbers.
        String value = raw.trim().replaceAll("\\.0+$", "");
        // Anything that is not written like a phone number is left as it is.
        if (!value.matches("\\+?[0-9\\s().-]+")) return value;

        String digits = value.replaceAll("[^0-9]", "");
        if (value.startsWith("+")) return digits;

        boolean bareNational = digits.length() == 10 && !digits.startsWith("0");
        boolean trunkNational = digits.length() == 11 && digits.startsWith("0") && digits.charAt(1) != '0';
        if (!bareNational && !trunkNational) return digits;

        return PhoneNumbers.toE164(digits).substring(1);
    }
}
