import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery } from '@tanstack/react-query';
import { toast } from 'sonner';
import { CheckCircle, CircleNotch, DownloadSimple, Warning } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyDialog } from '@/components/design-system/dialog';
import { MyInput } from '@/components/design-system/input';
import {
    CouponField,
    PurchaseQuoteSummary,
} from '@/components/common/ai-credits/PurchaseQuoteSummary';
import {
    EMPTY_GST_BILLING,
    GstBillingFields,
} from '@/components/common/ai-credits/GstBillingFields';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { isInEvalezyShell } from '@/lib/evalezy-mode';
import { cn } from '@/lib/utils';
import { isNative } from '@/native/platform';
import {
    downloadInvoicePdf,
    fetchPagesQuote,
    isValidGstin,
    useBillingProfileQuery,
    useInvalidateCreditQueriesOnPaid,
    useOrderStatusQuery,
    usePurchasePagesMutation,
    type PagesOffer,
} from '@/services/ai-credits/credit-pack-services';
import { copiesFor, formatCount, inr } from '../-lib/pages';

interface PagesTopUpModalProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    offer: PagesOffer;
    /** Back from Razorpay (?topup_pp): skip the form and wait for the payment to clear. */
    resumePaymentId?: string | null;
}

type Phase = 'pick' | 'launching' | 'awaiting' | 'success' | 'error';

/** The app pays in the browser and waits here; on the web Razorpay sends the browser back. */
const inAppCheckout = () => isNative() && isInEvalezyShell();

const QUICK_PICKS = [500, 2000, 5000, 12000];
const RETURN_PARAMS = [
    'topup_pp',
    'razorpay_payment_id',
    'razorpay_payment_link_id',
    'razorpay_payment_link_reference_id',
    'razorpay_payment_link_status',
    'razorpay_signature',
];

/**
 * Add pages to an Evalezy workspace: any number from the minimum, at the price the server
 * quotes (pay-as-you-go, or the plan's top-up price). Pays on Razorpay's hosted page; the
 * pages are added by the payment webhook, which this dialog waits for.
 */
export function PagesTopUpModal({
    open,
    onOpenChange,
    offer,
    resumePaymentId,
}: PagesTopUpModalProps) {
    const { t } = useTranslation('evalezy');
    const { t: tPlans } = useTranslation('aiPlans');
    const instituteId = getCurrentInstituteId();
    const purchase = usePurchasePagesMutation();
    const invalidateCredits = useInvalidateCreditQueriesOnPaid();
    const billing = useBillingProfileQuery(instituteId, open);

    const minPages = offer.min_pages ?? 500;
    const maxPages = offer.max_pages ?? 5_000_000;
    const pricePerPage = offer.price_per_page ?? 1;
    const taxBps = offer.tax_rate_bps ?? 1800;

    const [pagesText, setPagesText] = useState(String(Math.max(minPages, 1000)));
    const [phase, setPhase] = useState<Phase>('pick');
    const [pollingFor, setPollingFor] = useState<string | null>(null);
    const [errorMessage, setErrorMessage] = useState<string | null>(null);
    const [gstin, setGstin] = useState('');
    const [stateCode, setStateCode] = useState('');
    const [billingTouched, setBillingTouched] = useState(false);
    const [gstError, setGstError] = useState<string | null>(null);
    const [downloading, setDownloading] = useState(false);
    // The coupon sent with the quote ('' = none).
    const [coupon, setCoupon] = useState('');

    const status = useOrderStatusQuery(
        pollingFor,
        phase === 'awaiting' ? 2000 : false,
        phase === 'awaiting'
    );

    useEffect(() => {
        if (open) return;
        setPhase('pick');
        setPollingFor(null);
        setErrorMessage(null);
        setBillingTouched(false);
        setGstError(null);
        setDownloading(false);
        setCoupon('');
    }, [open]);

    useEffect(() => {
        if (!open || billingTouched || !billing.data) return;
        setGstin(billing.data.gstin ?? '');
        setStateCode(billing.data.state_code ?? '');
    }, [open, billingTouched, billing.data]);

    useEffect(() => {
        if (!open || !resumePaymentId) return;
        setPollingFor(resumePaymentId);
        setPhase('awaiting');
    }, [open, resumePaymentId]);

    useEffect(() => {
        if (phase !== 'awaiting' || !status.data) return;
        if (status.data.payment_status === 'PAID') {
            setPhase('success');
            invalidateCredits();
        } else if (status.data.payment_status === 'FAILED') {
            setPhase('error');
            setErrorMessage(t('pages.notCompleted'));
        }
    }, [phase, status.data, invalidateCredits, t]);

    // The webhook can run late: stop waiting after a minute on the web (the pages still arrive).
    useEffect(() => {
        if (phase !== 'awaiting' || !pollingFor || inAppCheckout()) return;
        const timer = setTimeout(() => {
            toast.message(t('pages.processing'));
            onOpenChange(false);
        }, 60_000);
        return () => clearTimeout(timer);
    }, [phase, pollingFor, onOpenChange, t]);

    const pages = /^\d+$/.test(pagesText.trim()) ? Number(pagesText.trim()) : NaN;
    const pagesValid = Number.isFinite(pages) && pages >= minPages && pages <= maxPages;
    const base = pagesValid ? Math.round(pages * pricePerPage * 100) / 100 : 0;
    const tax = Math.round(base * taxBps) / 10_000;
    const localTotal = base + tax;

    // The server prices the order line by line: the pages, the one-time setup charge on a
    // workspace's first payment, the coupon and GST. Re-asked a moment after typing stops.
    const [quotedPages, setQuotedPages] = useState<number | null>(null);
    useEffect(() => {
        const timer = setTimeout(() => setQuotedPages(pagesValid ? pages : null), 400);
        return () => clearTimeout(timer);
    }, [pages, pagesValid]);
    const serverQuote = useQuery({
        queryKey: ['PAGES_QUOTE', instituteId, quotedPages, coupon],
        queryFn: () => fetchPagesQuote(instituteId!, quotedPages!, coupon),
        enabled: open && phase === 'pick' && !!instituteId && quotedPages !== null,
        retry: false,
        staleTime: 30_000,
    });
    const quote = serverQuote.data && serverQuote.data.pages === pages ? serverQuote.data : null;
    const setupDue = (offer.setup_fee_due_inr ?? 0) > 0;
    const couponRefused = !!coupon && !!quote?.coupon && !quote.coupon.applied;
    // A setup charge or a coupon is only known from the server: wait for its quote before paying.
    const needsServerQuote = setupDue || !!coupon;
    const total = quote ? quote.total_inr : localTotal;
    const payReady =
        pagesValid && !couponRefused && (!needsServerQuote || (!!quote && !serverQuote.isFetching));

    const pay = async () => {
        if (!instituteId || !payReady) return;
        const cleanGstin = gstin.trim();
        if (cleanGstin && !isValidGstin(cleanGstin)) {
            setGstError(t('pages.gstinInvalid'));
            return;
        }
        if (!cleanGstin && !stateCode) {
            setGstError(t('pages.stateNeeded'));
            return;
        }
        setPhase('launching');
        setErrorMessage(null);
        try {
            const url = new URL(window.location.href);
            RETURN_PARAMS.forEach((k) => url.searchParams.delete(k));
            url.searchParams.delete('add');
            const order = await purchase.mutateAsync({
                instituteId,
                pages,
                couponCode: coupon && quote?.coupon?.applied ? coupon : undefined,
                // The app's own origin means nothing to the browser the payment opens in.
                returnUrl: inAppCheckout() ? undefined : url.toString(),
                ...(billingTouched
                    ? { buyerGstin: cleanGstin, buyerStateCode: stateCode || undefined }
                    : {}),
            });
            if (!order.payment_link_url) throw new Error(t('pages.linkMissing'));
            if (inAppCheckout()) {
                setPollingFor(order.platform_payment_id);
                setPhase('awaiting');
            }
            window.location.href = order.payment_link_url;
        } catch (e) {
            setPhase('error');
            setErrorMessage(e instanceof Error ? e.message : t('pages.startFailed'));
        }
    };

    const downloadInvoice = async () => {
        const paid = status.data;
        if (!paid?.invoice_id) return;
        setDownloading(true);
        try {
            await downloadInvoicePdf(
                paid.invoice_id,
                `${paid.invoice_number ?? paid.invoice_id}.pdf`
            );
        } catch {
            toast.error(t('pages.invoiceFailed'));
        } finally {
            setDownloading(false);
        }
    };

    const footer =
        phase === 'pick' ? (
            <div className="flex w-full flex-col-reverse gap-2 sm:flex-row sm:justify-end">
                <MyButton
                    type="button"
                    buttonType="secondary"
                    className="w-full sm:w-fit"
                    onClick={() => onOpenChange(false)}
                >
                    {t('pages.cancel')}
                </MyButton>
                <MyButton
                    type="button"
                    buttonType="primary"
                    className="w-full sm:w-fit"
                    disabled={!payReady || purchase.isPending}
                    onClick={() => void pay()}
                >
                    {pagesValid ? t('pages.pay', { amount: inr(total) }) : t('pages.payDisabled')}
                </MyButton>
            </div>
        ) : phase === 'launching' ? undefined : (
            <div className="flex w-full justify-end">
                <MyButton
                    type="button"
                    buttonType={phase === 'awaiting' ? 'secondary' : 'primary'}
                    className="w-full sm:w-fit"
                    onClick={() => onOpenChange(false)}
                >
                    {phase === 'awaiting' ? t('pages.close') : t('pages.done')}
                </MyButton>
            </div>
        );

    return (
        <MyDialog
            heading={t('pages.addTitle')}
            open={open}
            onOpenChange={onOpenChange}
            footer={footer}
            dialogWidth="w-full max-w-lg"
        >
            {phase === 'pick' && (
                <div className="flex flex-col gap-4">
                    <p className="text-body text-neutral-600">
                        {offer.basis === 'PLAN_TOP_UP'
                            ? t('pages.planRate', {
                                  price: inr(pricePerPage),
                                  plan: offer.plan_name ?? '',
                                  percent: offer.top_up_markup_percent ?? 15,
                              })
                            : t('pages.paygRate', { price: inr(pricePerPage) })}
                    </p>
                    <MyInput
                        label={t('pages.howMany')}
                        required
                        inputType="number"
                        input={pagesText}
                        onChangeFunction={(e) => setPagesText(e.target.value)}
                        error={
                            pagesText.trim() !== '' && !pagesValid
                                ? t('pages.range', {
                                      min: formatCount(minPages),
                                      max: formatCount(maxPages),
                                  })
                                : undefined
                        }
                        className="w-full sm:w-full"
                    />
                    <div className="flex flex-wrap gap-2">
                        {QUICK_PICKS.filter((n) => n >= minPages && n <= maxPages).map((n) => (
                            <button
                                key={n}
                                type="button"
                                onClick={() => setPagesText(String(n))}
                                className={cn(
                                    'rounded-full border px-3 py-1 text-caption font-medium',
                                    pages === n
                                        ? 'border-primary-500 bg-primary-50 text-primary-500'
                                        : 'border-neutral-200 bg-white text-neutral-600'
                                )}
                            >
                                {formatCount(n)}
                            </button>
                        ))}
                    </div>
                    {pagesValid && quote && (
                        <div className="flex flex-col gap-2 rounded-md bg-neutral-50 p-3 text-body text-neutral-600">
                            <p className="font-medium text-neutral-800">
                                {t('pages.summary', {
                                    pages: formatCount(pages),
                                    copies: formatCount(copiesFor(pages)),
                                })}
                            </p>
                            <PurchaseQuoteSummary quote={quote} />
                        </div>
                    )}
                    {pagesValid && !quote && (
                        <div className="flex flex-col gap-1 rounded-md bg-neutral-50 p-3 text-body text-neutral-600">
                            <p className="font-medium text-neutral-800">
                                {t('pages.summary', {
                                    pages: formatCount(pages),
                                    copies: formatCount(copiesFor(pages)),
                                })}
                            </p>
                            <div className="flex items-center justify-between">
                                <span>{t('pages.base')}</span>
                                <span>{inr(base)}</span>
                            </div>
                            <div className="flex items-center justify-between">
                                <span>{t('pages.gst', { percent: taxBps / 100 })}</span>
                                <span>{inr(tax)}</span>
                            </div>
                            <div className="flex items-center justify-between border-t border-neutral-200 pt-1 font-semibold text-neutral-800">
                                <span>{t('pages.total')}</span>
                                <span>{inr(localTotal)}</span>
                            </div>
                            {setupDue && (
                                <div className="flex items-center justify-between text-neutral-500">
                                    <span>{tPlans('quote.setup', 'One-time setup and support')}</span>
                                    <span>+ {inr(offer.setup_fee_due_inr ?? 0)}</span>
                                </div>
                            )}
                        </div>
                    )}
                    {setupDue && (
                        <p className="text-caption text-neutral-500">
                            {tPlans(
                                'quote.setupNote',
                                "The one-time setup and support charge is only on your first payment: training, mobile app setup and a week of dedicated support. Later payments and renewals don't include it."
                            )}
                        </p>
                    )}
                    <CouponField
                        applied={coupon}
                        result={quote?.coupon ?? null}
                        busy={serverQuote.isFetching}
                        onApply={setCoupon}
                    />
                    <GstBillingFields
                        value={{ ...EMPTY_GST_BILLING, gstin, stateCode }}
                        onChange={(patch) => {
                            setBillingTouched(true);
                            setGstError(null);
                            if (patch.gstin !== undefined) setGstin(patch.gstin);
                            if (patch.stateCode !== undefined) setStateCode(patch.stateCode);
                        }}
                        error={gstError}
                        hint={
                            billing.data?.gstin && !billingTouched
                                ? tPlans('billing.savedHint')
                                : null
                        }
                    />
                    <p className="text-caption text-neutral-500">{t('pages.note')}</p>
                </div>
            )}

            {(phase === 'launching' || phase === 'awaiting') && (
                <div className="flex flex-col items-center gap-3 py-8 text-center">
                    <CircleNotch size={32} className="animate-spin text-primary-500" />
                    <p className="text-body font-medium text-neutral-800">
                        {phase === 'launching'
                            ? t('pages.opening')
                            : inAppCheckout()
                              ? t('pages.finishInBrowser')
                              : t('pages.confirming')}
                    </p>
                    {phase === 'awaiting' && (
                        <p className="text-caption text-neutral-500">
                            {inAppCheckout() ? t('pages.finishHint') : t('pages.confirmingHint')}
                        </p>
                    )}
                </div>
            )}

            {phase === 'success' && (
                <div className="flex flex-col items-center gap-3 py-8 text-center">
                    <CheckCircle size={48} weight="fill" className="text-success-600" />
                    <p className="text-subtitle font-semibold text-neutral-800">
                        {t('pages.received')}
                    </p>
                    {status.data?.credits_granted != null && (
                        <p className="rounded-full bg-success-50 px-3 py-1 text-body font-semibold text-success-700">
                            {t('pages.added', { pages: formatCount(status.data.credits_granted) })}
                        </p>
                    )}
                    {status.data?.invoice_id ? (
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            disabled={downloading}
                            onClick={() => void downloadInvoice()}
                        >
                            <DownloadSimple size={16} />
                            {t('pages.invoice')}
                        </MyButton>
                    ) : (
                        <p className="text-caption text-neutral-500">{t('pages.invoiceEmailed')}</p>
                    )}
                </div>
            )}

            {phase === 'error' && (
                <div className="flex flex-col items-center gap-3 py-8 text-center">
                    <Warning size={48} weight="fill" className="text-warning-600" />
                    <p className="text-subtitle font-semibold text-neutral-800">
                        {t('pages.failed')}
                    </p>
                    {errorMessage && <p className="text-body text-neutral-600">{errorMessage}</p>}
                </div>
            )}
        </MyDialog>
    );
}
