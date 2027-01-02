package vacademy.io.admin_core_service.features.telephony.providers.mcube;

import vacademy.io.admin_core_service.features.telephony.core.PhoneNumbers;

/** Phone formats MCUBE uses: bare 10-digit Indian numbers (per its docs and samples). */
final class McubeNumbers {

    private McubeNumbers() {}

    /** A stored number → what MCUBE expects: 10 digits for India, else digits with country code. */
    static String dialable(String raw) {
        String e164 = PhoneNumbers.toE164(raw);
        if (e164 == null) return null;
        return e164.startsWith("+91") && e164.length() == 13 ? e164.substring(3) : e164.substring(1);
    }

    /** Last 10 digits, for matching numbers typed in different formats; null if fewer. */
    static String last10(String raw) {
        if (raw == null) return null;
        String d = raw.replaceAll("\\.0+$", "").replaceAll("[^0-9]", "");
        return d.length() < 10 ? null : d.substring(d.length() - 10);
    }
}
