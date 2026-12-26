import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { Receipt } from "@phosphor-icons/react";
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from "@/components/ui/dialog";
import { MyButton } from "@/components/design-system/button";
import { getInstituteId } from "@/constants/helper";
import { LEARNER_FEE_DUES } from "@/constants/urls";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { getCurrentUserId } from "@/lib/auth/sessionUtility";
import { shouldHidePaidPurchaseUI } from "@/utils/ios-iap-compliance";
import { useAppOverlayStore } from "@/stores/app-overlay-store";

interface FeeDueItem {
    kind: string;
    invoice_id: string;
    invoice_number: string | null;
    description: string | null;
    amount: number;
    currency: string | null;
    due_date: string | null;
    days_overdue: number | null;
    pay_link: string | null;
}

interface LearnerFeeDuesResponse {
    items: FeeDueItem[];
    total_due: number;
    currency: string | null;
    total_due_text: string | null;
    due_today: boolean;
    overdue: boolean;
    max_days_overdue: number | null;
    pay_all_link: string | null;
    show_popup: boolean;
    popup_title: string | null;
    popup_text: string | null;
}

/** If the announcement host never reports (not mounted), stop waiting after this. */
const OVERLAY_WAIT_MS = 4000;

function todayIso(): string {
    const now = new Date();
    const mm = String(now.getMonth() + 1).padStart(2, "0");
    const dd = String(now.getDate()).padStart(2, "0");
    return `${now.getFullYear()}-${mm}-${dd}`;
}

function dismissKey(userId: string, instituteId: string): string {
    return `fee-dues-popup-dismissed:${userId}:${instituteId}:${todayIso()}`;
}

function wasDismissedToday(key: string): boolean {
    try {
        return localStorage.getItem(key) === "1";
    } catch {
        return false;
    }
}

function rememberDismissed(key: string) {
    try {
        localStorage.setItem(key, "1");
    } catch {
        // Storage unavailable — it simply shows again on the next visit.
    }
}

/**
 * "Fees due" pop-up on the student dashboard. The server decides when it shows
 * (show_popup) and what it says; "Later" hides it for the rest of the day for
 * this learner, so it comes back daily until everything is paid. Waits for the
 * T&C modal (`blocked`) and any full-screen announcement overlay, and renders
 * nothing on any API error (e.g. an older backend without the endpoint).
 */
export function FeeDuesPopup({ blocked = false }: { blocked?: boolean }) {
    const { t } = useTranslation("dashboard");
    const [ids, setIds] = useState<{ instituteId: string; userId: string } | null>(null);
    const [dismissed, setDismissed] = useState(false);
    const [overlayWaitOver, setOverlayWaitOver] = useState(false);
    const overlayOpen = useAppOverlayStore((s) => s.open);
    const overlayChecked = useAppOverlayStore((s) => s.checked);
    const hidden = shouldHidePaidPurchaseUI();

    useEffect(() => {
        let cancelled = false;
        Promise.all([getInstituteId(), getCurrentUserId()])
            .then(([instituteId, userId]) => {
                if (cancelled || !instituteId || !userId) return;
                setIds({ instituteId, userId });
                if (wasDismissedToday(dismissKey(userId, instituteId))) setDismissed(true);
            })
            .catch(() => undefined);
        const timer = window.setTimeout(() => setOverlayWaitOver(true), OVERLAY_WAIT_MS);
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, []);

    const { data } = useQuery({
        queryKey: ["learner-fee-dues", ids?.instituteId],
        queryFn: async (): Promise<LearnerFeeDuesResponse> => {
            const res = await authenticatedAxiosInstance.get(LEARNER_FEE_DUES, {
                params: { instituteId: ids?.instituteId },
            });
            return res.data;
        },
        enabled: Boolean(ids?.instituteId) && !hidden && !dismissed,
        staleTime: 5 * 60_000,
        retry: false,
    });

    if (hidden || !ids || !data?.show_popup || dismissed) return null;

    const payLink = data.pay_all_link || data.items?.find((i) => i.pay_link)?.pay_link || null;
    const waitingForOverlay = overlayOpen || (!overlayChecked && !overlayWaitOver);
    const open = !blocked && !waitingForOverlay;

    const dismiss = () => {
        rememberDismissed(dismissKey(ids.userId, ids.instituteId));
        setDismissed(true);
    };

    const payNow = () => {
        if (!payLink) return;
        // Remember for today too, so coming back from the payment page does
        // not pop it straight up again.
        rememberDismissed(dismissKey(ids.userId, ids.instituteId));
        window.location.href = payLink;
    };

    return (
        <Dialog open={open} onOpenChange={(next) => !next && dismiss()}>
            <DialogContent className="w-11/12 max-w-md rounded-2xl">
                <DialogHeader className="items-center space-y-3 text-center sm:items-start sm:text-start">
                    <span className="flex size-12 items-center justify-center rounded-full bg-warning-50 text-warning-600">
                        <Receipt size={24} weight="duotone" />
                    </span>
                    <DialogTitle className="text-h3 font-semibold text-foreground">
                        {data.popup_title || t("feeDuesPopup.defaultTitle")}
                    </DialogTitle>
                    {data.popup_text ? (
                        <DialogDescription className="whitespace-pre-line text-body text-muted-foreground">
                            {data.popup_text}
                        </DialogDescription>
                    ) : (
                        data.total_due_text && (
                            <DialogDescription className="text-body text-muted-foreground">
                                {data.total_due_text}
                            </DialogDescription>
                        )
                    )}
                </DialogHeader>
                <DialogFooter className="gap-2 sm:gap-3">
                    <MyButton buttonType="secondary" scale="large" className="w-full min-w-0 sm:flex-1" onClick={dismiss}>
                        {t("feeDuesPopup.later")}
                    </MyButton>
                    {payLink && (
                        <MyButton buttonType="primary" scale="large" className="w-full min-w-0 sm:flex-1" onClick={payNow}>
                            {t("feeDuesPopup.payNow")}
                        </MyButton>
                    )}
                </DialogFooter>
            </DialogContent>
        </Dialog>
    );
}
