import { useEffect } from 'react';
import { create } from 'zustand';
import { toast } from 'sonner';
import { Capacitor } from '@capacitor/core';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { getUserId } from '@/utils/userDetails';
import { getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { TokenKey } from '@/constants/auth/tokens';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    getFirebaseToken,
    messagingReady,
    onFirebaseMessage,
    registerPushServiceWorker,
    requestNotificationPermission,
} from '@/services/firebase-config';

const REGISTER_URL = `${BASE_URL}/notification-service/push-notifications/register`;
const DEACTIVATE_URL = `${BASE_URL}/notification-service/push-notifications/deactivate`;
const DEVICE_ID_KEY = 'vacademy.admin.deviceId';

/**
 * Notifications on this browser, for the person signed in now.
 * - `on`: our server has this browser saved for them, so a push will reach it
 * - `off`: not asked yet
 * - `blocked`: refused in the browser; only the browser's own settings can undo that
 * - `failed`: allowed, but saving the browser did not work; turning on again retries
 * - `unsupported`: this browser (or the phone app, for now) cannot do it
 */
export type PushDeviceStatus = 'checking' | 'on' | 'off' | 'blocked' | 'failed' | 'unsupported';

const usePushDeviceStore = create<{ status: PushDeviceStatus }>(() => ({ status: 'checking' }));
const setStatus = (status: PushDeviceStatus) => {
    usePushDeviceStore.setState({ status });
    return status;
};

/** Person + institute this browser is saved for, so moving between pages asks nothing again. */
let registeredFor: string | null = null;
let registeredToken: string | null = null;
let running: Promise<PushDeviceStatus> | null = null;
let foregroundListenerAttached = false;

const owner = () => {
    const userId = getUserId();
    const instituteId = getCurrentInstituteId();
    return userId && instituteId ? { userId, instituteId } : null;
};

const getOrCreateDeviceId = (): string => {
    try {
        const existing = localStorage.getItem(DEVICE_ID_KEY);
        if (existing) return existing;
        const id = `admin-web-${crypto.randomUUID?.() ?? Date.now().toString(36) + Math.random().toString(36).slice(2)}`;
        localStorage.setItem(DEVICE_ID_KEY, id);
        return id;
    } catch {
        return `admin-web-${Date.now()}`;
    }
};

const register = async (ask: boolean): Promise<PushDeviceStatus> => {
    const who = owner();
    if (!who) return setStatus('checking'); // signed out: the next page after login tries again
    if (Capacitor.isNativePlatform() || typeof Notification === 'undefined') {
        return setStatus('unsupported');
    }
    // Only from a click: browsers refuse, and some block the site, when a page asks by itself.
    if (Notification.permission === 'default' && ask) await requestNotificationPermission();
    if (Notification.permission !== 'granted') {
        return setStatus(Notification.permission === 'denied' ? 'blocked' : 'off');
    }
    const key = `${who.userId}:${who.instituteId}`;
    if (registeredFor === key) return setStatus('on');

    if (!(await messagingReady)) return setStatus('unsupported');
    await registerPushServiceWorker();
    const token = await getFirebaseToken();
    if (!token) return setStatus('failed');
    try {
        await authenticatedAxiosInstance.post(REGISTER_URL, {
            ...who,
            token,
            platform: 'WEB',
            deviceId: getOrCreateDeviceId(),
        });
        registeredFor = key;
        registeredToken = token;
        return setStatus('on');
    } catch (e) {
        // eslint-disable-next-line no-console
        console.warn('FCM token registration failed:', e);
        return setStatus('failed');
    }
};

const sync = async (ask: boolean): Promise<PushDeviceStatus> => {
    // A click during the quiet run on page load must still be able to ask.
    if (running) {
        const status = await running;
        if (!ask || status === 'on') return status;
    }
    running = register(ask).finally(() => {
        running = null;
    });
    return running;
};

/**
 * For "Log out", before the login ends: this browser stops getting the person's pushes. Waits at
 * most a moment, because logging out must always work.
 */
export const releasePushDevice = async (): Promise<void> => {
    const token = registeredToken;
    const login = getTokenFromCookie(TokenKey.accessToken);
    registeredFor = null;
    registeredToken = null;
    setStatus('checking');
    if (!token || !login) return;
    const request = fetch(`${DEACTIVATE_URL}?token=${encodeURIComponent(token)}`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${login}` },
        keepalive: true,
    }).catch(() => undefined);
    await Promise.race([request, new Promise((done) => setTimeout(done, 1500))]);
};

const openPathOf = (data: Record<string, string> | undefined, link?: string) => {
    if (data?.type === 'chat') {
        const id = data.conversationId;
        return `/chat${id ? `?conversationId=${encodeURIComponent(id)}` : ''}`;
    }
    return data?.click_action || link;
};

/** Push messages that arrive while the site is open show as a toast. */
const attachForegroundListener = async () => {
    if (foregroundListenerAttached) return;
    foregroundListenerAttached = true;
    if (!(await messagingReady)) return;
    onFirebaseMessage((payload) => {
        const path = openPathOf(payload.data, payload.fcmOptions?.link);
        toast.info(payload.notification?.title || payload.data?.title || 'New notification', {
            description: payload.notification?.body || payload.data?.body,
            action: path
                ? {
                      label: 'Open',
                      onClick: () => {
                          window.location.href = path;
                      },
                  }
                : undefined,
        });
    });
};

/**
 * Mounted once, in the root. Runs on every page change because login, and a switch of institute,
 * happen without a page load; it does nothing when this browser is already saved for the person.
 */
export function usePushNotifications(pathname: string) {
    useEffect(() => {
        void attachForegroundListener();
        void sync(false);
    }, [pathname]);
}

/** State of this browser, and the click that turns notifications on. */
export function usePushDevice() {
    const status = usePushDeviceStore((s) => s.status);
    return { status, turnOn: () => sync(true) };
}
