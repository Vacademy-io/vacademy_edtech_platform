import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import LiveSessionSettings from './LiveSessionSettings';

vi.mock('react-i18next', () => ({
    useTranslation: () => ({ t: (key: string) => key }),
}));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));
vi.mock('@tanstack/react-query', async (importOriginal) => ({
    ...(await importOriginal<typeof import('@tanstack/react-query')>()),
    useQuery: () => ({ data: [], isSuccess: true }),
    useQueryClient: () => ({ invalidateQueries: vi.fn() }),
}));
vi.mock('@/services/google-accounts', () => ({
    listGoogleAccounts: vi.fn(),
    updateGoogleAccountSettings: vi.fn(),
}));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst1' }));
vi.mock('./zoom/ZoomIntegrationCard', () => ({
    ZoomIntegrationCard: () => <div>zoomIntegrationCard</div>,
}));
vi.mock('./google/GoogleMeetIntegrationCard', () => ({
    GoogleMeetIntegrationCard: () => <div>googleMeetIntegrationCard</div>,
}));
vi.mock('./LiveSessionVisibilityCard', () => ({
    LiveSessionVisibilityCard: () => <div>visibilityCard</div>,
}));
vi.mock('./InPersonClassesCard', () => ({
    InPersonClassesCard: () => <div>inPersonClassesCard</div>,
}));
vi.mock('./PublicPageTemplateCard', () => ({
    PublicPageTemplateCard: () => <div>publicPageTemplateCard</div>,
}));
vi.mock('./CameraBackgroundCard', () => ({
    CameraBackgroundCard: () => <div>cameraBackgroundCard</div>,
}));
vi.mock('./LiveClassWhatsAppTemplatesCard', () => ({
    LiveClassWhatsAppTemplatesCard: () => <div>whatsappTemplatesCard</div>,
}));
vi.mock('./DefaultRecordingDestinationPicker', () => ({
    DefaultRecordingDestinationPicker: () => <div>recordingDestinationPicker</div>,
}));
vi.mock('@/services/live-session-settings', async (importOriginal) => {
    const actual = await importOriginal<typeof import('@/services/live-session-settings')>();
    return {
        ...actual,
        getLiveSessionSettings: vi.fn(async () => actual.DEFAULT_LIVE_SESSION_SETTINGS),
        saveLiveSessionSettings: vi.fn(),
    };
});

// Every card on the page must live under exactly one tab, so none gets lost in a regroup.
const TABS: Record<string, string[]> = {
    'tabs.general': [
        'timezone.title',
        'recurring.title',
        'description.title',
        'customActionButton.title',
        'visibilityCard',
        'disclaimer.title',
        'inPersonClassesCard',
        'publicPageTemplateCard',
    ],
    'tabs.platforms': ['platforms.title', 'zoomIntegrationCard', 'googleMeetIntegrationCard'],
    'tabs.defaults': [
        'waitingRoom.title',
        'bbb.title',
        'zoom.title',
        'googleMeet.title',
        'cameraBackgroundCard',
    ],
    'tabs.attendance': [
        'attendanceOnly.title',
        'attendanceDefault.title',
        'attendance.title',
        'tutorFeedback.title',
        'feedback.title',
    ],
    'tabs.notifications': ['notifications.title', 'whatsappTemplatesCard'],
    'tabs.recordings': ['transcription.title', 'lms.title'],
};

describe('LiveSessionSettings tabs', () => {
    it('shows each tab with only its own cards', async () => {
        render(<LiveSessionSettings embedded />);
        await screen.findByText('tabs.general');

        const allCards = Object.values(TABS).flat();
        for (const [tab, cards] of Object.entries(TABS)) {
            fireEvent.mouseDown(screen.getByText(tab), { button: 0, ctrlKey: false });
            for (const card of cards) expect(screen.getByText(card)).toBeTruthy();
            for (const other of allCards.filter((c) => !cards.includes(c))) {
                expect(screen.queryByText(other)).toBeNull();
            }
        }
    });
});
