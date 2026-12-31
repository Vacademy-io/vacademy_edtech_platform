// @vitest-environment jsdom
import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { StudentDisplaySettingsData } from '@/types/student-display-settings';
import type { StudentUiType } from '@/types/theme-role-settings';

const calls: string[] = [];
let failTheme = false;
let failDisplay = false;
const saveThemeRoleSettings = vi.fn(async () => {
    calls.push('theme');
    if (failTheme) throw new Error('theme save failed');
});
const saveStudentDisplaySettings = vi.fn(async (_settings: StudentDisplaySettingsData) => {
    calls.push('display');
    if (failDisplay) throw new Error('display save failed');
});
const updateInstitute = vi.fn(async () => {
    calls.push('institute');
});
let savedTheme: unknown = null;
let legacyType: StudentUiType = 'default';

const display = (type: StudentUiType) =>
    ({ ui: { type }, otherSection: { kept: true } }) as unknown as StudentDisplaySettingsData;

vi.mock('@/services/theme-role-settings', () => ({
    getThemeRoleSettings: async () => savedTheme,
    saveThemeRoleSettings,
}));
vi.mock('@/services/student-display-settings', () => ({
    getStudentDisplaySettings: async () => display(legacyType),
    fetchStudentDisplaySettingsForEdit: async () => display(legacyType),
    fetchSavedStudentDisplaySettings: async () => display(legacyType),
    saveStudentDisplaySettings,
}));
vi.mock('@/services/student-list-section/getInstituteDetails', () => ({
    useInstituteQuery: () => ({}),
}));
vi.mock('@/routes/dashboard/-services/dashboard-services', () => ({
    handleUpdateInstituteDashboard: async () => updateInstitute(),
}));
vi.mock('@/providers/theme/theme-provider', () => ({
    useTheme: () => ({
        instituteThemeCode: 'blue',
        setPrimaryTheme: () => {},
        getPrimaryColorCode: () => '#2563eb', // design-lint-ignore: test data
        getBrandHex: () => '#2563eb', // design-lint-ignore: test data
    }),
}));
vi.mock('@tanstack/react-query', async (original) => ({
    ...(await original<typeof import('@tanstack/react-query')>()),
    useSuspenseQuery: () => ({ data: { institute_theme_code: 'blue' } }),
    useQueryClient: () => ({ invalidateQueries: async () => {} }),
}));
vi.mock('react-i18next', () => ({
    useTranslation: () => ({ t: (key: string) => key, i18n: { language: 'en' } }),
}));
const toastError = vi.fn();
vi.mock('sonner', () => ({ toast: { success: () => {}, error: () => toastError() } }));

const { ThemeEditor } = await import('./ThemeEditor');
const { legacySkinFor } = await import('./legacy-skin');

const theme = (skin?: StudentUiType) => ({
    version: 3,
    mode: 'legacy',
    roles: {
        density: 'default',
        corners: 'rounded',
        gradient: 'flat',
        ...(skin ? { skin } : {}),
    },
});

const onLegacySkinWritten = vi.fn();

async function openEditor() {
    render(<ThemeEditor onLegacySkinWritten={onLegacySkinWritten} />);
    const button = await screen.findByRole('button', { name: 'save.save' });
    // Hydration has run once the saved skin is the checked one.
    await waitFor(() =>
        expect(screen.getAllByRole('radio', { checked: true }).length).toBeGreaterThan(0)
    );
    return button;
}

async function save(button: HTMLElement) {
    const before = saveThemeRoleSettings.mock.calls.length;
    fireEvent.click(button);
    await waitFor(() => expect(saveThemeRoleSettings.mock.calls.length).toBe(before + 1));
    // Save has finished once the button is back to its idle label.
    await waitFor(() => expect(button.textContent).toBe('save.save'));
    return (saveThemeRoleSettings.mock.calls[0] as unknown as [{ roles: { skin?: string } }])[0];
}

// An option's name is its label plus any description ("Default" carries one).
const radio = (label: string) =>
    screen.getByRole('radio', { name: new RegExp(`^${label.replace(/\./g, '\\.')}(\\s|$)`) });
const pick = (label: string) => fireEvent.click(radio(label));

describe('ThemeEditor and the Fun skin', () => {
    beforeEach(() => {
        saveThemeRoleSettings.mockClear();
        saveStudentDisplaySettings.mockClear();
        onLegacySkinWritten.mockClear();
        updateInstitute.mockClear();
        toastError.mockClear();
        calls.length = 0;
        failTheme = false;
        failDisplay = false;
    });
    afterEach(cleanup);

    it('lists Fun next to the five existing skins', async () => {
        savedTheme = theme('default');
        legacyType = 'default';
        await openEditor();
        for (const skin of [
            'default',
            'vibrant',
            'play',
            'cleanerPlay',
            'corporate',
            'fun',
            'neonCity',
            'stage',
            'calm',
            'pulse',
            'clinic',
            'coaching',
        ]) {
            expect(radio(`learnerUi.skin.${skin}`)).toBeTruthy();
        }
    });

    it('shows a saved Fun skin as chosen', async () => {
        savedTheme = theme('fun');
        legacyType = 'cleanerPlay';
        await openEditor();
        await waitFor(() =>
            expect(radio('learnerUi.skin.fun').getAttribute('aria-checked')).toBe('true')
        );
    });

    it('saves Fun, then Cleaner Play as the fallback older apps read', async () => {
        savedTheme = theme('default');
        legacyType = 'default';
        const button = await openEditor();
        pick('learnerUi.skin.fun');
        const saved = await save(button);
        expect(saved.roles.skin).toBe('fun');
        expect(saveStudentDisplaySettings).toHaveBeenCalledTimes(1);
        const written = saveStudentDisplaySettings.mock.calls[0]![0] as unknown as {
            ui: { type: string };
            otherSection: unknown;
        };
        expect(written.ui.type).toBe('cleanerPlay');
        // The rest of the blob goes back as the server had it.
        expect(written.otherSection).toEqual({ kept: true });
        // After the theme: until roles.skin holds a skin, every app takes ui.type.
        expect(calls).toEqual(['theme', 'display', 'institute']);
        // A page holding its own copy of the setting hears what was written.
        expect(onLegacySkinWritten).toHaveBeenCalledWith('cleanerPlay');
    });

    it('writes no fallback when the theme save fails', async () => {
        // An institute whose skin lives only in ui.type: a fallback written ahead of
        // a failed theme save would move every learner to Cleaner Play.
        savedTheme = theme();
        legacyType = 'vibrant';
        failTheme = true;
        const button = await openEditor();
        await waitFor(() =>
            expect(radio('learnerUi.skin.vibrant').getAttribute('aria-checked')).toBe('true')
        );
        pick('learnerUi.skin.fun');
        await save(button);
        expect(calls).toEqual(['theme']);
        expect(saveStudentDisplaySettings).not.toHaveBeenCalled();
        expect(onLegacySkinWritten).not.toHaveBeenCalled();
        expect(toastError).toHaveBeenCalledTimes(1);
    });

    it('keeps the theme saved when the fallback write fails, and retries it', async () => {
        savedTheme = theme('fun');
        legacyType = 'cleanerPlay';
        failDisplay = true;
        const button = await openEditor();
        pick('learnerUi.skin.corporate');
        const saved = await save(button);
        expect(saved.roles.skin).toBe('corporate');
        // The rest of Save still runs and reports success.
        expect(calls).toEqual(['theme', 'display', 'institute']);
        expect(toastError).not.toHaveBeenCalled();
        expect(onLegacySkinWritten).not.toHaveBeenCalled();
        // The next Save still knows the institute left Fun and moves the fallback.
        failDisplay = false;
        await save(button);
        expect(calls).toEqual(['theme', 'display', 'institute', 'theme', 'display', 'institute']);
        const written = saveStudentDisplaySettings.mock.calls[1]![0] as unknown as {
            ui: { type: string };
        };
        expect(written.ui.type).toBe('corporate');
        expect(onLegacySkinWritten).toHaveBeenCalledWith('corporate');
    });

    it('writes nothing extra when the fallback is already Cleaner Play', async () => {
        savedTheme = theme('fun');
        legacyType = 'cleanerPlay';
        const button = await openEditor();
        const saved = await save(button);
        expect(saved.roles.skin).toBe('fun');
        expect(saveStudentDisplaySettings).not.toHaveBeenCalled();
        expect(onLegacySkinWritten).not.toHaveBeenCalled();
    });

    it('moves the fallback along when an institute leaves Fun', async () => {
        savedTheme = theme('fun');
        legacyType = 'cleanerPlay';
        const button = await openEditor();
        pick('learnerUi.skin.default');
        const saved = await save(button);
        expect(saved.roles.skin).toBe('default');
        const written = saveStudentDisplaySettings.mock.calls[0]![0] as unknown as {
            ui: { type: string };
        };
        expect(written.ui.type).toBe('default');
    });

    it('leaves ui.type alone for the existing skins, as before', async () => {
        for (const skin of ['default', 'vibrant', 'play', 'cleanerPlay', 'corporate'] as const) {
            saveThemeRoleSettings.mockClear();
            savedTheme = theme('default');
            legacyType = 'vibrant';
            const button = await openEditor();
            pick(`learnerUi.skin.${skin}`);
            const saved = await save(button);
            expect(saved.roles.skin).toBe(skin);
            cleanup();
        }
        expect(saveStudentDisplaySettings).not.toHaveBeenCalled();
    });

    it('still seeds the skin from the legacy location when THEME_SETTING has none', async () => {
        savedTheme = theme();
        legacyType = 'cleanerPlay';
        const button = await openEditor();
        await waitFor(() =>
            expect(radio('learnerUi.skin.cleanerPlay').getAttribute('aria-checked')).toBe('true')
        );
        const saved = await save(button);
        expect(saved.roles.skin).toBe('cleanerPlay');
        expect(saveStudentDisplaySettings).not.toHaveBeenCalled();
    });
});

describe('legacySkinFor', () => {
    it('gives the nearest look an older app knows', () => {
        expect(legacySkinFor('fun', null)).toBe('cleanerPlay');
        expect(legacySkinFor('fun', 'fun')).toBe('cleanerPlay');
        expect(legacySkinFor('corporate', 'fun')).toBe('corporate');
        expect(legacySkinFor('corporate', 'cleanerPlay')).toBeNull();
        expect(legacySkinFor('default', null)).toBeNull();
        // Neon City is as new as Fun: older apps get the same nearest look.
        expect(legacySkinFor('neonCity', null)).toBe('cleanerPlay');
        expect(legacySkinFor('neonCity', 'fun')).toBe('cleanerPlay');
        expect(legacySkinFor('corporate', 'neonCity')).toBe('corporate');
        // The use-case skins are as new: older apps get the same nearest look.
        for (const skin of ['stage', 'calm', 'pulse', 'clinic'] as const) {
            expect(legacySkinFor(skin, null)).toBe('cleanerPlay');
            expect(legacySkinFor('default', skin)).toBe('default');
        }
        // Coaching is built on Corporate, which every app knows.
        expect(legacySkinFor('coaching', null)).toBe('corporate');
        expect(legacySkinFor('coaching', 'fun')).toBe('corporate');
        expect(legacySkinFor('fun', 'coaching')).toBe('cleanerPlay');
        expect(legacySkinFor('default', 'coaching')).toBe('default');
    });
});
