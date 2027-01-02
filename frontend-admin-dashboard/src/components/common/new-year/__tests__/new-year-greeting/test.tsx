import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { createInstance } from 'i18next';
import { I18nextProvider } from 'react-i18next';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import ar from '../../../../../../public/locales/ar/newYearGreeting.json';
import en from '../../../../../../public/locales/en/newYearGreeting.json';
import es from '../../../../../../public/locales/es/newYearGreeting.json';
import fr from '../../../../../../public/locales/fr/newYearGreeting.json';
import hi from '../../../../../../public/locales/hi/newYearGreeting.json';
import kk from '../../../../../../public/locales/kk/newYearGreeting.json';
import ru from '../../../../../../public/locales/ru/newYearGreeting.json';

const who = vi.hoisted(() => ({
    user: 'user-1',
    subOrg: null as string | null,
    demo: false,
    asked: 0,
}));
vi.mock('@/utils/userDetails', () => ({ getUserId: () => who.user }));
vi.mock('@/lib/auth/facultyAccessUtils', () => ({
    getValidSelectedSubOrgId: () => who.subOrg,
}));
vi.mock('@/services/student-list-section/getInstituteDetails', () => ({
    getSubOrgInstituteQuery: (id: string | null) => ({
        queryKey: ['SUBORG_INSTITUTE_DETAILS', id] as const,
        queryFn: async () => {
            who.asked += 1;
            throw new Error('the greeting must not ask the server');
        },
        enabled: !!id,
    }),
}));
vi.mock('@/lib/demo-stage/bridge', () => ({ isDemoStage: () => who.demo }));

import useInstituteLogoStore from '@/components/common/layout-container/sidebar/institutelogo-global-zustand';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { NewYearGreeting } from '../../NewYearGreeting';
import {
    GREETED_KEY_PREFIX,
    GREETING_FROM,
    GREETING_UNTIL,
    forgetGreetedForTests,
    greetingIsDue,
} from '../../new-year-greeting';

if (typeof globalThis.localStorage === 'undefined' || !globalThis.localStorage) {
    const store = new Map<string, string>();
    Object.defineProperty(globalThis, 'localStorage', {
        configurable: true,
        value: {
            getItem: (k: string) => store.get(k) ?? null,
            setItem: (k: string, v: string) => void store.set(k, String(v)),
            removeItem: (k: string) => void store.delete(k),
            clear: () => store.clear(),
        },
    });
}

const i18n = createInstance();
void i18n.init({
    lng: 'en',
    resources: { en: { newYearGreeting: en } },
    interpolation: { escapeValue: false },
});

/** The middle of the greeting's days, by the clock of the device. */
const NEW_YEAR_MORNING = new Date(2027, 0, 1, 9, 0);
let client: QueryClient;

const setInstitute = (name: string | null) =>
    useInstituteDetailsStore.setState({
        instituteDetails: name === null ? null : ({ institute_name: name } as never),
    });

/** A screen whose words did not arrive: the load failed, and i18next still says it is ready. */
const noWords = createInstance();
void noWords.init({ lng: 'en', resources: { en: { common: {} } } });

const show = (words = i18n) =>
    render(
        <I18nextProvider i18n={words}>
            <QueryClientProvider client={client}>
                <NewYearGreeting />
            </QueryClientProvider>
        </I18nextProvider>
    );
const pass = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));
const greeting = () => screen.queryByRole('dialog');

beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(NEW_YEAR_MORNING);
    localStorage.clear();
    forgetGreetedForTests();
    who.user = 'user-1';
    who.subOrg = null;
    who.demo = false;
    who.asked = 0;
    client = new QueryClient();
    setInstitute('Greenfield School');
    useInstituteLogoStore.setState({ instituteLogo: '' });
});

afterEach(() => {
    cleanup();
    vi.useRealTimers();
});

describe('when the greeting is due', () => {
    it('runs from the first day of 2027 to the fifteenth, by the device clock', () => {
        expect(greetingIsDue(new Date(2026, 11, 31, 23, 59, 59))).toBe(false);
        expect(greetingIsDue(GREETING_FROM)).toBe(true);
        expect(greetingIsDue(new Date(2027, 0, 15, 23, 59, 59))).toBe(true);
        expect(greetingIsDue(GREETING_UNTIL)).toBe(false);
        expect(greetingIsDue(new Date(2028, 0, 1, 9, 0))).toBe(false);
    });

    it('shows nothing on the last evening of 2026', async () => {
        vi.setSystemTime(new Date(2026, 11, 31, 23, 30));
        show();
        await pass(5000);
        expect(greeting()).toBeNull();
    });

    it('shows nothing from the sixteenth of January', async () => {
        vi.setSystemTime(new Date(2027, 0, 16, 0, 0, 1));
        show();
        await pass(5000);
        expect(greeting()).toBeNull();
    });

    it('shows nothing when nobody is signed in', async () => {
        who.user = '';
        show();
        await pass(5000);
        expect(greeting()).toBeNull();
    });

    it('shows nothing inside the public product demo', async () => {
        who.demo = true;
        show();
        await pass(5000);
        expect(greeting()).toBeNull();
    });
});

describe('what the greeting says', () => {
    it('waits for the page to settle, then wishes the institute by name', async () => {
        show();
        expect(greeting()).toBeNull();
        await pass(1000);
        expect(greeting()).not.toBeNull();
        expect(screen.getByRole('heading', { name: en.title })).toBeTruthy();
        expect(
            screen.getByText(
                'Wishing everyone at Greenfield School a happy, healthy and successful 2027.'
            )
        ).toBeTruthy();
        expect(screen.getByText(en.newsTitle)).toBeTruthy();
        expect(screen.getByText(en.news)).toBeTruthy();
        // With no logo the name stands on the coloured plate.
        expect(screen.getAllByText('Greenfield School').length).toBe(1);
    });

    it('wishes the person when the institute has no name yet', async () => {
        setInstitute(null);
        show();
        await pass(1000);
        expect(screen.getByText(en.wish)).toBeTruthy();
    });

    it('shows the institute logo when there is one', async () => {
        useInstituteLogoStore.setState({ instituteLogo: 'https://files.test/logo.png' });
        show();
        await pass(1000);
        const logo = screen.getByRole('img', { name: 'Greenfield School' });
        expect(logo.getAttribute('src')).toBe('https://files.test/logo.png');
    });

    it("uses a sub-organisation's own name for its admin, from what the menu already has", async () => {
        who.subOrg = 'sub-9';
        client.setQueryData(['SUBORG_INSTITUTE_DETAILS', 'sub-9'], {
            id: 'sub-9',
            institute_name: 'Greenfield North Campus',
        });
        show();
        await pass(1000);
        expect(screen.getByText(/Greenfield North Campus a happy/)).toBeTruthy();
        expect(who.asked).toBe(0);
    });

    it('never names the platform', async () => {
        show();
        await pass(1000);
        expect(document.body.textContent ?? '').not.toMatch(/vacademy/i);
        for (const copy of [en, hi, ar, es, fr, kk, ru]) {
            expect(JSON.stringify(copy)).not.toMatch(/vacademy/i);
        }
    });
});

describe('once per person on a device', () => {
    it('is gone for good once closed with the button', async () => {
        const first = show();
        await pass(1000);
        fireEvent.click(screen.getByRole('button', { name: en.action }));
        expect(greeting()).toBeNull();
        expect(localStorage.getItem(`${GREETED_KEY_PREFIX}user-1`)).toBe('1');
        first.unmount();

        // The next page, and the next page load.
        forgetGreetedForTests();
        show();
        await pass(5000);
        expect(greeting()).toBeNull();
    });

    it('closes with the cross too', async () => {
        show();
        await pass(1000);
        fireEvent.click(screen.getByRole('button', { name: en.close }));
        expect(greeting()).toBeNull();
        expect(localStorage.getItem(`${GREETED_KEY_PREFIX}user-1`)).toBe('1');
    });

    it('still greets the next person who signs in on the same device', async () => {
        localStorage.setItem(`${GREETED_KEY_PREFIX}user-1`, '1');
        who.user = 'user-2';
        show();
        await pass(1000);
        expect(greeting()).not.toBeNull();
    });

    it('stays open when the page changes under it', async () => {
        const first = show();
        await pass(1000);
        expect(greeting()).not.toBeNull();
        first.unmount();
        show();
        // No second settling pause: it is there at once.
        expect(greeting()).not.toBeNull();
    });
});

describe('manners', () => {
    it('stays away when its words did not load, and greets nobody by mistake', async () => {
        show(noWords);
        await pass(6000);
        expect(greeting()).toBeNull();
        expect(localStorage.getItem(`${GREETED_KEY_PREFIX}user-1`)).toBeNull();
    });

    it('still closes when the person was signed out while it was open', async () => {
        show();
        await pass(1000);
        who.user = '';
        fireEvent.click(screen.getByRole('button', { name: en.close }));
        expect(greeting()).toBeNull();
        expect(localStorage.getItem(`${GREETED_KEY_PREFIX}user-1`)).toBeNull();
    });

    it('closes here when it was closed in another tab of the same browser', async () => {
        show();
        await pass(1000);
        expect(greeting()).toBeTruthy();
        // Another tab's storage write is not this tab's business: the card stays.
        act(() => void window.dispatchEvent(new StorageEvent('storage', { key: 'theme-code' })));
        expect(greeting()).toBeTruthy();
        const key = `${GREETED_KEY_PREFIX}user-1`;
        localStorage.setItem(key, '1');
        act(() => void window.dispatchEvent(new StorageEvent('storage', { key })));
        expect(greeting()).toBeNull();
    });

    it('waits while something else is open, and comes when it has closed', async () => {
        const other = document.createElement('div');
        other.setAttribute('role', 'dialog');
        document.body.appendChild(other);
        show();
        await pass(6000);
        expect(screen.queryByRole('heading', { name: en.title })).toBeNull();
        other.remove();
        await pass(4000);
        expect(screen.getByRole('heading', { name: en.title })).toBeTruthy();
    });
});

describe('the seven languages', () => {
    const all = { en, hi, ar, es, fr, kk, ru };

    it('carry the same lines, none empty', () => {
        const keys = Object.keys(en).sort();
        for (const [code, copy] of Object.entries(all)) {
            expect(Object.keys(copy).sort(), code).toEqual(keys);
            for (const [key, line] of Object.entries(copy)) {
                expect(String(line).trim().length, `${code}.${key}`).toBeGreaterThan(0);
            }
        }
    });

    it('name the institute and the year in the wish', () => {
        for (const [code, copy] of Object.entries(all)) {
            expect(copy.wishNamed, code).toContain('{{institute}}');
            expect(copy.wishNamed, code).toContain('2027');
            expect(copy.wish, code).toContain('2027');
            expect(copy.wish, code).not.toContain('{{');
        }
    });
});
