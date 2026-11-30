/** ISO 3166-1 alpha-2 codes; names come from the browser (Intl.DisplayNames), India first. */
const CODES =
    'IN AE AF AL AM AO AR AT AU AZ BA BD BE BF BG BH BI BJ BN BO BR BT BW BY BZ CA CD CF CG CH CI CL CM CN CO CR CU CV CY CZ DE DJ DK DM DO DZ EC EE EG ER ES ET FI FJ FR GA GB GD GE GH GM GN GQ GR GT GW GY HK HN HR HT HU ID IE IL IQ IR IS IT JM JO JP KE KG KH KM KR KW KZ LA LB LK LR LS LT LU LV LY MA MD ME MG MK ML MM MN MO MR MT MU MV MW MX MY MZ NA NE NG NI NL NO NP NZ OM PA PE PG PH PK PL PS PT PY QA RO RS RU RW SA SB SC SD SE SG SI SK SL SN SO SR SS SV SY SZ TD TG TH TJ TM TN TO TR TT TW TZ UA UG US UY UZ VE VN YE ZA ZM ZW'.split(
        ' '
    );

export const INDIA = 'India';

/** Country names for the sign-up form: India, then the rest by name. */
export const countryNames = (): string[] => {
    let names: string[];
    try {
        const display = new Intl.DisplayNames(['en'], { type: 'region' });
        names = CODES.map((code) => display.of(code) ?? code);
    } catch {
        names = [INDIA, 'United States', 'United Kingdom', 'United Arab Emirates', 'Other'];
    }
    const rest = names.filter((n) => n !== INDIA).sort((a, b) => a.localeCompare(b));
    return [INDIA, ...rest];
};

/** A first guess, so most people never touch the field: +91 or an Indian clock means India. */
export const guessCountry = (phoneDigits?: string | null): string => {
    if (phoneDigits && phoneDigits.length === 12 && phoneDigits.startsWith('91')) return INDIA;
    if (phoneDigits && phoneDigits.length >= 10) return '';
    try {
        const zone = Intl.DateTimeFormat().resolvedOptions().timeZone || '';
        return /Kolkata|Calcutta/.test(zone) ? INDIA : '';
    } catch {
        return '';
    }
};
