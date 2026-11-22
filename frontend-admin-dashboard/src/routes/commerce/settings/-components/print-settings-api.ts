import { type Dispatch, type SetStateAction, useContext, useEffect, useRef, useState } from 'react';
import { QueryClient, QueryClientContext, useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getInstituteId } from '@/constants/helper';
import { asRecord, instituteParams, str } from '@/routes/commerce/-shared/commerce-api';
import { COMMERCE_BASE } from '@/routes/commerce/-shared/commerce-urls';
import {
    LABEL_LANGUAGES,
    LABEL_TEMPLATES,
    type LabelLanguage,
    type LabelTemplate,
} from '@/routes/commerce/inventory/-shared/inventory-types';
import {
    DEFAULT_LABEL_CHOICE,
    DEFAULT_LABEL_SHOW,
    type LabelChoice,
    type LabelShow,
    readLabelChoice,
    rememberShopLabelDefault,
} from '@/routes/commerce/inventory/-shared/label-print';

/**
 * The one client of `GET/PUT /print-settings` (COMMERCE_SETTING `printing`):
 * the shop's default label size and language, the label lines it may switch
 * off, and the counter bill's width, footer line and logo. Everyone who prints
 * reads it (manager, warehouse, cashier, accountant); a manager who acts for
 * every location writes. A key left out of the PUT keeps its value; the PUT
 * answers the whole view, which the screen puts straight into the query cache
 * (a refetch right after a save may read the replica).
 *
 * The defaults are what printed before this setting existed, so a shop that
 * never saves (or a read that fails) prints exactly as before.
 */
export const COMMERCE_PRINT_SETTINGS = `${COMMERCE_BASE}/print-settings`;

/** The institute of the session, or null when it cannot be read (printing then uses the defaults). */
const currentInstitute = (): string | null => {
    try {
        return getInstituteId() ?? null;
    } catch {
        return null;
    }
};

export const printSettingsKeys = {
    all: () => ['commerce', currentInstitute() ?? 'none', 'print-settings'] as const,
};

/** Bill widths the server takes; 58 mm waits for the owner. */
export const RECEIPT_WIDTHS = [80] as const;
export type ReceiptWidth = (typeof RECEIPT_WIDTHS)[number];
export const MAX_FOOTER_LENGTH = 200;
export const FOOTER_LOCALES = ['hi', 'en'] as const;
export type FooterLocale = (typeof FOOTER_LOCALES)[number];

export interface LabelPrintSettings extends LabelShow {
    default_template: LabelTemplate;
    default_language: LabelLanguage;
}

export interface ReceiptPrintSettings {
    width_mm: ReceiptWidth;
    /** The line printed above "thank you"; empty = none. */
    footer: Record<FooterLocale, string>;
    show_logo: boolean;
}

export interface PrintSettings {
    labels: LabelPrintSettings;
    receipt: ReceiptPrintSettings;
    /** Whether the shop has saved print settings (false = the built-in defaults). */
    configured: boolean;
    version: string | null;
}

export interface PrintSettingsUpdate {
    labels?: Partial<LabelPrintSettings>;
    receipt?: Partial<ReceiptPrintSettings>;
    version?: string;
}

export const DEFAULT_LABEL_PRINT: LabelPrintSettings = {
    default_template: DEFAULT_LABEL_CHOICE.template,
    default_language: DEFAULT_LABEL_CHOICE.language,
    ...DEFAULT_LABEL_SHOW,
};

/** Today's bill: 80 mm, no footer line, no logo. */
export const DEFAULT_RECEIPT_PRINT: ReceiptPrintSettings = { width_mm: 80, footer: { hi: '', en: '' }, show_logo: false };

export const DEFAULT_PRINT_SETTINGS: PrintSettings = {
    labels: DEFAULT_LABEL_PRINT,
    receipt: DEFAULT_RECEIPT_PRINT,
    configured: false,
    version: null,
};

const bool = (value: unknown, fallback: boolean): boolean => (typeof value === 'boolean' ? value : fallback);

/** The answer, fail-safe: anything missing or unknown takes the value that printed before. */
export function normalizePrintSettings(data: unknown): PrintSettings {
    const r = asRecord(data) ?? {};
    const labels = asRecord(r.labels) ?? {};
    const receipt = asRecord(r.receipt) ?? {};
    const footer = asRecord(receipt.footer) ?? {};
    const template = str(labels.default_template);
    const language = str(labels.default_language);
    return {
        labels: {
            default_template: (LABEL_TEMPLATES as readonly string[]).includes(template ?? '')
                ? (template as LabelTemplate)
                : DEFAULT_LABEL_PRINT.default_template,
            default_language: (LABEL_LANGUAGES as readonly string[]).includes(language ?? '')
                ? (language as LabelLanguage)
                : DEFAULT_LABEL_PRINT.default_language,
            show_qr: bool(labels.show_qr, true),
            show_sku: bool(labels.show_sku, true),
            show_variant: bool(labels.show_variant, true),
            show_price: bool(labels.show_price, true),
        },
        receipt: {
            width_mm: 80,
            footer: {
                hi: typeof footer.hi === 'string' ? footer.hi : '',
                en: typeof footer.en === 'string' ? footer.en : '',
            },
            show_logo: bool(receipt.show_logo, false),
        },
        configured: r.configured === true,
        version: str(r.version),
    };
}

/** The footer line in the bill's language, else the other language's; null when the shop has none. */
export function receiptFooter(receipt: Pick<ReceiptPrintSettings, 'footer'>, lang: FooterLocale): string | null {
    const own = receipt.footer[lang]?.trim();
    const other = receipt.footer[lang === 'hi' ? 'en' : 'hi']?.trim();
    return own || other || null;
}

/** The screen's form: the two sections as the server names them. */
export type PrintSettingsForm = Pick<PrintSettings, 'labels' | 'receipt'>;

export const formOfPrintSettings = (settings: PrintSettings): PrintSettingsForm => ({
    labels: { ...settings.labels },
    receipt: { ...settings.receipt, footer: { ...settings.receipt.footer } },
});

/** The footer languages whose line is too long (trimmed length over 200). */
export const footerProblems = (form: PrintSettingsForm): FooterLocale[] =>
    FOOTER_LOCALES.filter((lang) => form.receipt.footer[lang].trim().length > MAX_FOOTER_LENGTH);

const sameForm = (a: PrintSettingsForm, b: PrintSettingsForm): boolean =>
    JSON.stringify(printUpdateBody(a)) === JSON.stringify(printUpdateBody(b));

/** Whether the form differs from what is stored (footers compared trimmed). */
export const printSettingsChanged = (stored: PrintSettings, form: PrintSettingsForm): boolean =>
    !sameForm(formOfPrintSettings(stored), form);

/** The PUT body: both sections in full (footers trimmed), plus the version when the server sent one. */
export function printUpdateBody(form: PrintSettingsForm, version?: string | null): PrintSettingsUpdate {
    return {
        labels: {
            default_template: form.labels.default_template,
            default_language: form.labels.default_language,
            show_qr: form.labels.show_qr,
            show_sku: form.labels.show_sku,
            show_variant: form.labels.show_variant,
            show_price: form.labels.show_price,
        },
        receipt: {
            width_mm: form.receipt.width_mm,
            footer: { hi: form.receipt.footer.hi.trim(), en: form.receipt.footer.en.trim() },
            show_logo: form.receipt.show_logo,
        },
        ...(version ? { version } : {}),
    };
}

export async function fetchPrintSettings(): Promise<PrintSettings> {
    const { data } = await authenticatedAxiosInstance.get(COMMERCE_PRINT_SETTINGS, { params: instituteParams() });
    const settings = normalizePrintSettings(data);
    rememberShopLabelDefault({
        template: settings.labels.default_template,
        language: settings.labels.default_language,
    });
    return settings;
}

export async function updatePrintSettings(body: PrintSettingsUpdate): Promise<PrintSettings> {
    const { data } = await authenticatedAxiosInstance.put(COMMERCE_PRINT_SETTINGS, body, { params: instituteParams() });
    const settings = normalizePrintSettings(data);
    rememberShopLabelDefault({
        template: settings.labels.default_template,
        language: settings.labels.default_language,
    });
    return settings;
}

/** Stands in when a component renders outside a query provider: no request is made then. */
const NO_PROVIDER_CLIENT = new QueryClient();

/**
 * The shop's print settings for the screens that print (label dialog, counter
 * bill): null until read, when the read fails, or outside a query provider —
 * the callers then print as before. One read per institute, kept 5 minutes.
 */
export function usePrintSettings(): PrintSettings | null {
    const client = useContext(QueryClientContext);
    const instituteId = currentInstitute();
    const query = useQuery(
        {
            queryKey: printSettingsKeys.all(),
            queryFn: fetchPrintSettings,
            enabled: !!client && !!instituteId,
            staleTime: 5 * 60 * 1000,
            retry: false,
        },
        client ?? NO_PROVIDER_CLIENT
    );
    return query.data ?? null;
}

/**
 * The label dialog's size and language: this device's last choice, else the
 * shop default. When the shop default arrives after the dialog opened and the
 * person has not changed the choice yet, the dialog moves to it (a device with
 * a remembered choice keeps its own).
 */
export function useLabelChoiceState(): [LabelChoice, Dispatch<SetStateAction<LabelChoice>>] {
    const settings = usePrintSettings();
    const [choice, setChoice] = useState<LabelChoice>(() => readLabelChoice());
    const initial = useRef(choice);
    useEffect(() => {
        if (!settings) return;
        const seeded = readLabelChoice({
            template: settings.labels.default_template,
            language: settings.labels.default_language,
        });
        setChoice((current) =>
            current.template === initial.current.template && current.language === initial.current.language
                ? { ...current, template: seeded.template, language: seeded.language }
                : current
        );
    }, [settings]);
    return [choice, setChoice];
}
