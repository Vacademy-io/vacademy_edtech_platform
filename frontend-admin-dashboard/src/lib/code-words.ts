const SHORT_FORMS = /^(ai|api|cbe|crm|csv|erp|id|lms|omr|otp|pdf|sms|url)$/i;

/**
 * A stored code as words a person reads: CONTENT_STRUCTURE becomes "Content structure" and
 * `recentNotifications` becomes "Recent notifications". Short forms such as AI and PDF keep
 * their capitals. For a list of codes that has no names of its own.
 */
export const codeWords = (code: string): string =>
    code
        .replace(/([a-z\d])([A-Z])/g, '$1 $2')
        .split(/[\s_-]+/)
        .filter(Boolean)
        .map((word, index) => {
            if (SHORT_FORMS.test(word)) return word.toUpperCase();
            const small = word.toLowerCase();
            return index === 0 ? small.charAt(0).toUpperCase() + small.slice(1) : small;
        })
        .join(' ');
