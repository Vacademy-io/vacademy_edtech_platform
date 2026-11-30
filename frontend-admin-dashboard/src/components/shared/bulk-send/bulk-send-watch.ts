/**
 * Bulk email sends this browser is following, so the progress panel knows what to show.
 *
 * Kept in localStorage: the panel survives reloads and navigation, every tab sees the same list, and
 * an admin who never sends anything never polls. A send is added once it is queued and removed when
 * the admin dismisses it, or a day after it was queued.
 */
import { useSyncExternalStore } from 'react';

export interface WatchedBulkSend {
    sendId: string;
    instituteId: string;
    /** Recipients the admin picked, shown until the server has counted every part. */
    total: number;
    queuedAt: number;
}

const STORAGE_KEY = 'vacademy.bulk-send-watch';
const CHANGED = 'bulk-send-watch-changed';
const KEEP_FOR_MS = 24 * 60 * 60 * 1000;

let cachedRaw: string | null | undefined;
let cachedList: WatchedBulkSend[] = [];

function read(): WatchedBulkSend[] {
    let raw: string | null = null;
    try {
        raw = window.localStorage.getItem(STORAGE_KEY);
    } catch {
        return cachedList;
    }
    if (raw === cachedRaw) return cachedList;
    cachedRaw = raw;
    try {
        const parsed = raw ? (JSON.parse(raw) as WatchedBulkSend[]) : [];
        const cutoff = Date.now() - KEEP_FOR_MS;
        cachedList = Array.isArray(parsed) ? parsed.filter((w) => w?.sendId && w.queuedAt > cutoff) : [];
    } catch {
        cachedList = [];
    }
    return cachedList;
}

function write(list: WatchedBulkSend[]) {
    try {
        window.localStorage.setItem(STORAGE_KEY, JSON.stringify(list));
    } catch {
        // Private mode or a full quota: the panel just won't follow this send.
    }
    window.dispatchEvent(new Event(CHANGED));
}

/** Follow a send in the progress panel. */
export function watchBulkSend(instituteId: string, sendId: string, total: number) {
    if (!instituteId || !sendId) return;
    const list = read().filter((w) => w.sendId !== sendId);
    write([...list, { sendId, instituteId, total, queuedAt: Date.now() }]);
}

/** Stop following a send (dismissed, or long finished). */
export function forgetBulkSend(sendId: string) {
    const list = read();
    if (!list.some((w) => w.sendId === sendId)) return;
    write(list.filter((w) => w.sendId !== sendId));
}

function subscribe(onChange: () => void) {
    window.addEventListener(CHANGED, onChange);
    window.addEventListener('storage', onChange); // other tabs
    return () => {
        window.removeEventListener(CHANGED, onChange);
        window.removeEventListener('storage', onChange);
    };
}

/** The sends this browser is following, newest last. */
export function useWatchedBulkSends(): WatchedBulkSend[] {
    return useSyncExternalStore(subscribe, read, () => cachedList);
}
