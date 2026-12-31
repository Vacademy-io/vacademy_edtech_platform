import { useSyncExternalStore } from 'react';
import { getUserId } from '@/utils/userDetails';

/**
 * When the greeting for 2027 is shown, and who has already had it.
 *
 * It runs for the first fifteen days of the year by the clock of the person's own device, so
 * nobody is wished a happy new year while it is still December where they sit, and it stops by
 * itself: no release is needed to take it away.
 */
export const GREETING_FROM = new Date(2027, 0, 1);
/** The first day without the greeting. */
export const GREETING_UNTIL = new Date(2027, 0, 16);

export const greetingIsDue = (now: Date): boolean => now >= GREETING_FROM && now < GREETING_UNTIL;

/**
 * Keyed by person, and kept when they sign out (LOGOUT_PRESERVE_PREFIXES in
 * lib/auth/sessionUtility.ts): somebody is greeted once on a device, not at every sign-in.
 */
export const GREETED_KEY_PREFIX = 'new_year_2027_greeted:';

const greetedHere = new Set<string>();
const listeners = new Set<() => void>();

/** Nobody signed in: no key, and no greeting. */
const keyNow = (): string | null => {
    const user = getUserId();
    return user ? `${GREETED_KEY_PREFIX}${user}` : null;
};

/**
 * Once the greeting has opened it stays open across a change of page, until the person closes it:
 * the shell is drawn again by every page, and the greeting must not blink with it.
 */
let openedThisLoad = false;
export const wasOpened = () => openedThisLoad;
export const noteOpened = () => {
    openedThisLoad = true;
};

function isGreeted(): boolean {
    const key = keyNow();
    if (!key) return true;
    if (greetedHere.has(key)) return true;
    try {
        return localStorage.getItem(key) === '1';
    } catch {
        return false;
    }
}

function markGreeted() {
    const key = keyNow();
    // Signed out in another tab while the card was open: nothing to remember, and the card
    // still has to go.
    if (key) {
        greetedHere.add(key);
        try {
            localStorage.setItem(key, '1');
        } catch {
            /* storage is blocked: greeted until the next load */
        }
    }
    // The next person to sign in on this page gets the settling pause again.
    openedThisLoad = false;
    listeners.forEach((listener) => listener());
}

/**
 * The same person often has the dashboard open in several tabs. The card is closed once: when
 * another tab remembers the greeting (or the storage is cleared), this tab looks again.
 */
const onStorage = (event: StorageEvent) => {
    if (event.key !== null && !event.key.startsWith(GREETED_KEY_PREFIX)) return;
    if (isGreeted()) openedThisLoad = false;
    listeners.forEach((listener) => listener());
};

function subscribe(listener: () => void) {
    if (listeners.size === 0) window.addEventListener('storage', onStorage);
    listeners.add(listener);
    return () => {
        listeners.delete(listener);
        if (listeners.size === 0) window.removeEventListener('storage', onStorage);
    };
}

/** Whether this person has had the greeting on this device, and the way to say they have. */
export const useGreeted = () => [useSyncExternalStore(subscribe, isGreeted), markGreeted] as const;

/** For tests: forget who was greeted during this page load. */
export const forgetGreetedForTests = () => {
    greetedHere.clear();
    openedThisLoad = false;
};
