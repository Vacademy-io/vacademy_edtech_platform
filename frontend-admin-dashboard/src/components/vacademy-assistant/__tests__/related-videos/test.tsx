import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { createInstance } from 'i18next';
import { I18nextProvider } from 'react-i18next';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import copy from '../../../../../public/locales/en/dashboardIndex.json';
import { VacademyAssistant } from '../../VacademyAssistant';
import { messagesFromHistory, relatedVideos } from '../../useVacademyAssistant';
import { useAssistDock } from '@/components/assist-dock/store';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

vi.mock('@/lib/auth/axiosInstance', () => ({
    default: { get: vi.fn(), post: vi.fn(), delete: vi.fn() },
}));
vi.mock('@tanstack/react-router', () => ({
    useNavigate: () => vi.fn(),
    useRouter: () => ({ routesByPath: {} }),
    useRouterState: ({ select }: { select: (s: unknown) => unknown }) =>
        select({ location: { pathname: '/dashboard' } }),
}));
vi.mock('@/lib/auth/sessionUtility', () => ({
    getTokenFromCookie: () => 'token',
    isTokenExpired: () => false,
    getTokenDecodedData: () => ({ fullname: '' }),
}));
vi.mock('../../useInstituteChatbotName', () => ({ useInstituteChatbotName: () => 'Assistant' }));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));

const panel = copy.assistant.panel;
const i18n = createInstance();
void i18n.init({
    lng: 'en',
    resources: { en: { dashboardIndex: copy } },
    interpolation: { escapeValue: false },
});

/** An SSE answer, as the stream endpoint writes it. */
function sse(...frames: Array<[string, unknown]>) {
    const text = frames
        .map(([event, data]) => `event: ${event}\ndata: ${JSON.stringify(data)}\n\n`)
        .join('');
    const bytes = new TextEncoder().encode(text);
    let sent = false;
    return {
        ok: true,
        status: 200,
        body: {
            getReader: () => ({
                read: async () => {
                    if (sent) return { done: true, value: undefined };
                    sent = true;
                    return { done: false, value: bytes };
                },
            }),
        },
    };
}

const GRADING = {
    id: 'tv-grade',
    kind: 'training',
    title: 'How to Check Subjective Answers Manually',
    section: 'LMS › Assessments',
    url: 'https://cdn.example.org/check.mp4',
};
const HOSTED = {
    id: 'wb-1',
    kind: 'webinar',
    title: 'Product Update Webinar',
    section: '',
    url: 'https://videos.example.org/watch/123',
};

const answer = (content: string, videos?: unknown) =>
    sse(
        ['token', { content }],
        [
            'message',
            {
                id: 2,
                type: 'assistant',
                content,
                metadata: videos ? { videos } : {},
                ...(videos ? { videos } : {}),
            },
        ]
    );

const fetchMock = vi.fn();

function tree() {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 } } });
    return (
        <I18nextProvider i18n={i18n}>
            <QueryClientProvider client={client}>
                <VacademyAssistant />
            </QueryClientProvider>
        </I18nextProvider>
    );
}

beforeEach(() => {
    vi.mocked(authenticatedAxiosInstance.get).mockReset();
    vi.mocked(authenticatedAxiosInstance.post).mockReset();
    vi.mocked(authenticatedAxiosInstance.get).mockImplementation(async (url: string) =>
        url.endsWith('/assistant/sessions')
            ? { data: { items: [], page: 0, page_size: 3, has_more: false } }
            : { data: { groups: [] } }
    );
    vi.mocked(authenticatedAxiosInstance.post).mockImplementation(async (url: string) =>
        url.endsWith('/assistant/session/init') ? { data: { session_id: 's-9' } } : { data: {} }
    );
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    useAssistDock.setState({ panel: 'assistant', pendingPrompt: null });
});

afterEach(() => {
    vi.unstubAllGlobals();
});

async function ask(text: string) {
    const box = screen.getByRole('textbox', { name: 'Message Assistant' });
    fireEvent.change(box, { target: { value: text } });
    await act(async () => {
        fireEvent.keyDown(box, { key: 'Enter' });
    });
}

describe('related videos under an answer', () => {
    it('shows the matched videos as cards and plays a video file over the chat', async () => {
        fetchMock.mockResolvedValueOnce(
            answer('Open Evaluation and give marks.', [GRADING, HOSTED])
        );
        render(tree());
        await ask('How do I grade subjective answers?');

        const cards = await screen.findByRole('group', { name: panel.videos.label });
        const buttons = within(cards).getAllByRole('button');
        expect(buttons).toHaveLength(2);
        expect(buttons[0]!.textContent).toContain(GRADING.title);
        expect(buttons[0]!.textContent).toContain(GRADING.section);
        expect(buttons[1]!.textContent).toContain(panel.videos.webinarRecording);

        await act(async () => {
            fireEvent.click(buttons[0]!);
        });
        const dialog = await screen.findByRole('dialog');
        expect(within(dialog).getByText(GRADING.title)).toBeTruthy();
        expect(dialog.querySelector('video')?.getAttribute('src')).toBe(GRADING.url);
        // the answer is still there behind the player
        expect(screen.getByText('Open Evaluation and give marks.')).toBeTruthy();
    });

    it('opens a link that is not a video file in a new tab', async () => {
        const open = vi.fn();
        vi.stubGlobal('open', open);
        fetchMock.mockResolvedValueOnce(answer('Here is what changed.', [HOSTED]));
        render(tree());
        await ask('What is new?');
        const cards = await screen.findByRole('group', { name: panel.videos.label });
        await act(async () => {
            fireEvent.click(within(cards).getByRole('button'));
        });
        expect(open).toHaveBeenCalledWith(HOSTED.url, '_blank', 'noopener,noreferrer');
        expect(screen.queryByRole('dialog')).toBeNull();
    });

    it('shows no cards when the answer has none', async () => {
        fetchMock.mockResolvedValueOnce(answer('No written steps for that.'));
        render(tree());
        await ask('How do I change my logo?');
        await screen.findByText('No written steps for that.');
        expect(screen.queryByRole('group', { name: panel.videos.label })).toBeNull();
    });
});

describe('relatedVideos', () => {
    it('keeps at most three well-formed http(s) videos and never makes any up', () => {
        expect(relatedVideos(undefined)).toBeUndefined();
        expect(relatedVideos('x')).toBeUndefined();
        expect(relatedVideos([])).toBeUndefined();
        expect(
            relatedVideos([
                { ...GRADING, url: 'javascript:alert(1)' },
                { ...GRADING, kind: 'other' },
                { ...GRADING, title: '  ' },
                { ...GRADING, id: '' },
                null,
                'junk',
            ])
        ).toBeUndefined();
        const four = [1, 2, 3, 4].map((n) => ({ ...GRADING, id: `v${n}` }));
        expect(relatedVideos(four)?.map((v) => v.id)).toEqual(['v1', 'v2', 'v3']);
    });

    it('brings the cards back with a chat opened from the history', () => {
        const [, reply] = messagesFromHistory({
            id: 's-1',
            title: 'Grading',
            is_open: false,
            last_active: null,
            messages: [
                { id: '1', role: 'user', content: 'How do I grade?' },
                { id: '2', role: 'assistant', content: 'Open Evaluation.', videos: [GRADING] },
            ],
        });
        expect(reply?.videos).toEqual([GRADING]);
    });
});
