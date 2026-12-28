/**
 * Country code lookup for masked phone numbers. Kept out of contact-mask so the phone library
 * is only downloaded for roles that show the country code (data-privacy loads it on demand).
 */
import { parsePhoneNumberFromString } from 'libphonenumber-js';
import type { PhoneCountry } from './contact-mask';

const parseValid = (international: string): PhoneCountry | null => {
    const parsed = parsePhoneNumberFromString(international);
    return parsed?.isValid()
        ? { code: parsed.countryCallingCode, national: parsed.nationalNumber }
        : null;
};

/**
 * The country calling code of a number and the digits after it, however the number is stored:
 * `+971 50…`, `00971 50…`, or digits with the code in front and no plus (`971501234567`, what
 * the phone inputs save). A bare 10-digit number starting 6-9 is an Indian mobile.
 * Returns null when the country is not certain.
 */
export const splitPhoneCountry = (value: string): PhoneCountry | null => {
    const trimmed = value.trim();
    const digits = trimmed.replace(/\D/g, '');
    if (trimmed.startsWith('+')) {
        // The code is written out, so it holds even if the rest is not a valid number.
        const parsed = parsePhoneNumberFromString(`+${digits}`);
        return parsed ? { code: parsed.countryCallingCode, national: parsed.nationalNumber } : null;
    }
    if (/^00[1-9]/.test(digits)) return parseValid(`+${digits.slice(2)}`);
    if (/^[6-9]\d{9}$/.test(digits)) return { code: '91', national: digits };
    if (/^91\d{10}$/.test(digits)) return { code: '91', national: digits.slice(2) };
    return parseValid(`+${digits}`);
};
