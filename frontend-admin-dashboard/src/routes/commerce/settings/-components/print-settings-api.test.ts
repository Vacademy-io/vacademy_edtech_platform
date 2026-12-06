/** Print settings client: fail-safe reading, the footer language, and the PUT body. */
import { afterEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));

/** An in-memory localStorage: the test runner's own may be missing. */
const memoryStorage = () => {
    const items = new Map<string, string>();
    return {
        getItem: (key: string) => items.get(key) ?? null,
        setItem: (key: string, value: string) => void items.set(key, String(value)),
        removeItem: (key: string) => void items.delete(key),
        clear: () => items.clear(),
        key: (index: number) => Array.from(items.keys())[index] ?? null,
        get length() {
            return items.size;
        },
    };
};
vi.stubGlobal('localStorage', memoryStorage());

import { readLabelChoice } from '@/routes/commerce/inventory/-shared/label-print';
import {
    DEFAULT_PRINT_SETTINGS,
    footerProblems,
    formOfPrintSettings,
    normalizePrintSettings,
    printSettingsChanged,
    printUpdateBody,
    receiptFooter,
} from './print-settings-api';

describe('print settings client', () => {
    afterEach(() => localStorage.clear());

    it('a missing or broken answer reads as what printed before', () => {
        expect(normalizePrintSettings(null)).toEqual(DEFAULT_PRINT_SETTINGS);
        const broken = normalizePrintSettings({
            labels: { default_template: 'ROLL', default_language: 'fr', show_qr: 'no', show_sku: false },
            receipt: { width_mm: 58, footer: { hi: 5, en: 'Thanks' }, show_logo: 'yes' },
            version: 'abc',
            configured: true,
        });
        expect(broken.labels).toEqual({ ...DEFAULT_PRINT_SETTINGS.labels, show_sku: false });
        expect(broken.receipt).toEqual({ width_mm: 80, footer: { hi: '', en: 'Thanks' }, show_logo: false });
        expect(broken.version).toBe('abc');
        expect(broken.configured).toBe(true);
    });

    it('the footer follows the bill language, else the other language', () => {
        expect(receiptFooter({ footer: { hi: 'धन्यवाद', en: 'Thanks' } }, 'en')).toBe('Thanks');
        expect(receiptFooter({ footer: { hi: 'धन्यवाद', en: '  ' } }, 'en')).toBe('धन्यवाद');
        expect(receiptFooter({ footer: { hi: '', en: '' } }, 'hi')).toBeNull();
    });

    it('the PUT body carries both sections, trimmed footers and the version; a footer over 200 is a problem', () => {
        const form = formOfPrintSettings(DEFAULT_PRINT_SETTINGS);
        form.receipt.footer.en = '  Visit again  ';
        expect(printUpdateBody(form, 'v1')).toEqual({
            labels: { ...DEFAULT_PRINT_SETTINGS.labels },
            receipt: { width_mm: 80, footer: { hi: '', en: 'Visit again' }, show_logo: false },
            version: 'v1',
        });
        expect(printUpdateBody(form, null)).not.toHaveProperty('version');
        expect(printSettingsChanged(DEFAULT_PRINT_SETTINGS, form)).toBe(true);
        expect(printSettingsChanged(DEFAULT_PRINT_SETTINGS, formOfPrintSettings(DEFAULT_PRINT_SETTINGS))).toBe(false);
        form.receipt.footer.hi = 'क'.repeat(201);
        expect(footerProblems(form)).toEqual(['hi']);
    });

    it('a read remembers the shop default label on the device', async () => {
        const axios = await import('@/lib/auth/axiosInstance');
        vi.spyOn(axios.default, 'get').mockResolvedValueOnce({
            data: { labels: { default_template: 'A4_65', default_language: 'en' } },
        } as never);
        const { fetchPrintSettings } = await import('./print-settings-api');
        await fetchPrintSettings();
        expect(readLabelChoice()).toMatchObject({ template: 'A4_65', language: 'en' });
    });
});
