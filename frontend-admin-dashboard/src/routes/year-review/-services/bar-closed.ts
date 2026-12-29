import { useSyncExternalStore } from 'react';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getUserId } from '@/utils/userDetails';

/** Whether this person closed the review bar for this institute. It stays closed until they sign out. */
const closedHere = new Set<string>();
const listeners = new Set<() => void>();
const keyNow = () => `year-review-2026-bar-closed:${getUserId()}:${getCurrentInstituteId()}`;

function isClosed(): boolean {
    const key = keyNow();
    if (closedHere.has(key)) return true;
    try {
        return localStorage.getItem(key) === '1';
    } catch {
        return false;
    }
}

function close() {
    const key = keyNow();
    closedHere.add(key);
    try {
        localStorage.setItem(key, '1');
    } catch {
        /* storage is blocked: closed until the next load */
    }
    listeners.forEach((listener) => listener());
}

function subscribe(listener: () => void) {
    listeners.add(listener);
    return () => {
        listeners.delete(listener);
    };
}

export const useBarClosed = () => [useSyncExternalStore(subscribe, isClosed), close] as const;
