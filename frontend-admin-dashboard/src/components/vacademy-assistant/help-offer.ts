import { useEffect, useRef } from 'react';
import { useRouterState } from '@tanstack/react-router';
import { useAssistDock, type HelpOfferReason } from '@/components/assist-dock/store';

/**
 * "How may I help?" beside the floating assistant button:
 * - once a day on the dashboard, a few seconds after it opens;
 * - when the user looks stuck: hopping between pages without settling, or clicking the
 *   same thing again and again.
 * Never while the panel, a tip or another offer is open; at most one stuck offer every
 * STUCK_GAP_MS; never again once the user says so.
 */

export const DASHBOARD_OFFER_DELAY_MS = 4000;
/** Pages visited within the window that count as hopping around. */
export const HOP_PAGES = 5;
export const HOP_WINDOW_MS = 60 * 1000;
/** Clicks on one element within the window that count as repeated clicking. */
export const REPEAT_CLICKS = 4;
export const REPEAT_WINDOW_MS = 2000;
export const STUCK_GAP_MS = 30 * 60 * 1000;

const STATE_KEY = 'assistantHelpOffer';

interface OfferState {
    off?: boolean;
    /** Local date (YYYY-MM-DD) of the last dashboard greeting. */
    dashboardDay?: string;
    lastStuckAt?: number;
}

function readState(): OfferState {
    try {
        const raw = localStorage.getItem(STATE_KEY);
        const parsed = raw ? (JSON.parse(raw) as OfferState | null) : null;
        return parsed && typeof parsed === 'object' ? parsed : {};
    } catch {
        // storage disabled: behave as if offers are off, so nothing repeats on every page
        return { off: true };
    }
}

function writeState(state: OfferState) {
    try {
        localStorage.setItem(STATE_KEY, JSON.stringify(state));
    } catch {
        // nothing to do
    }
}

export function localDay(now = new Date()): string {
    const pad = (n: number) => String(n).padStart(2, '0');
    return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

export function canOffer(reason: HelpOfferReason, now = Date.now()): boolean {
    const state = readState();
    if (state.off) return false;
    if (reason === 'dashboard') return state.dashboardDay !== localDay(new Date(now));
    return typeof state.lastStuckAt !== 'number' || now - state.lastStuckAt >= STUCK_GAP_MS;
}

export function recordOffer(reason: HelpOfferReason, now = Date.now()) {
    const state = readState();
    writeState(
        reason === 'dashboard'
            ? { ...state, dashboardDay: localDay(new Date(now)) }
            : { ...state, lastStuckAt: now }
    );
}

export function turnOffersOff() {
    writeState({ ...readState(), off: true });
}

/** Shows the offer when the assistant is available, nothing else is on show and the limits allow. */
export function offerHelpIfIdle(reason: HelpOfferReason, now = Date.now()): boolean {
    const dock = useAssistDock.getState();
    if (!dock.assistantFabEnabled || dock.panel !== 'none') return false;
    if (dock.tipTopic || dock.helpOffer || dock.welcome || dock.activeTutorial) return false;
    if (!canOffer(reason, now)) return false;
    recordOffer(reason, now);
    dock.offerHelp(reason);
    return true;
}

/** True when the last HOP_PAGES page changes all fell within HOP_WINDOW_MS. */
export function isHopping(visits: readonly number[], now: number): boolean {
    const recent = visits.filter((at) => now - at <= HOP_WINDOW_MS);
    return recent.length >= HOP_PAGES;
}

/** Elements whose repeated clicking is normal (typing, steppers, sliders, the assistant itself). */
function ignoresRepeats(target: Element): boolean {
    return !!target.closest(
        'input, textarea, select, [contenteditable="true"], [role="slider"], [role="spinbutton"], .assistant-fab, [data-assistant-panel]'
    );
}

/**
 * Watches for the moments above while `enabled` (the floating button is offered here).
 * The dashboard greeting needs `pathname` to be the dashboard.
 */
export function useHelpOffers(enabled: boolean) {
    const pathname = useRouterState({ select: (s) => s.location.pathname });
    const visits = useRef<number[]>([]);

    // Daily greeting on the dashboard.
    useEffect(() => {
        if (!enabled || pathname.replace(/\/+$/, '') !== '/dashboard') return undefined;
        const timer = window.setTimeout(
            () => offerHelpIfIdle('dashboard'),
            DASHBOARD_OFFER_DELAY_MS
        );
        return () => window.clearTimeout(timer);
    }, [enabled, pathname]);

    // Hopping between pages.
    useEffect(() => {
        if (!enabled) return;
        const now = Date.now();
        visits.current = [...visits.current.filter((at) => now - at <= HOP_WINDOW_MS), now];
        if (isHopping(visits.current, now) && offerHelpIfIdle('stuck', now)) {
            visits.current = [];
        }
    }, [enabled, pathname]);

    // Clicking the same thing again and again.
    useEffect(() => {
        if (!enabled) return undefined;
        let last: { target: EventTarget | null; times: number[] } = { target: null, times: [] };
        const onClick = (event: MouseEvent) => {
            const target = event.target instanceof Element ? event.target : null;
            if (!target || ignoresRepeats(target)) return;
            const now = Date.now();
            const times =
                last.target === target
                    ? [...last.times.filter((at) => now - at <= REPEAT_WINDOW_MS), now]
                    : [now];
            last = { target, times };
            if (times.length >= REPEAT_CLICKS && offerHelpIfIdle('stuck', now)) {
                last = { target: null, times: [] };
            }
        };
        document.addEventListener('click', onClick, true);
        return () => document.removeEventListener('click', onClick, true);
    }, [enabled]);
}
