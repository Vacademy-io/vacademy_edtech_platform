import { beforeEach, describe, expect, it, vi } from 'vitest';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { toast } from 'sonner';
import type { Slide } from '../../../-hooks/use-slides';
import { useContentStore } from '../../../-stores/chapter-sidebar-store';
import {
    createDefaultSimulation,
    parseSimulation,
    serializeSimulation,
    type SimulationManifest,
} from '../activity-types';
import { SimulationSlideEditor } from '../simulation-slide-editor';
import { noteVersionRestore } from '../use-sync-activity-draft';

const mocks = vi.hoisted(() => ({
    upload: vi.fn(),
    publicUrl: vi.fn(),
    save: vi.fn(),
}));

vi.mock('react-i18next', () => {
    const t = (key: string, vars?: Record<string, unknown>) =>
        vars ? `${key} ${JSON.stringify(vars)}` : key;
    const value = { t, i18n: { resolvedLanguage: 'en' } };
    return { useTranslation: () => value };
});
vi.mock('@tanstack/react-router', () => ({
    useRouter: () => ({ state: { location: { search: { chapterId: 'ch1' } } } }),
}));
vi.mock('@/services/upload_file', () => ({
    UploadFileInS3: mocks.upload,
    getPublicUrl: mocks.publicUrl,
}));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/utils/userDetails', () => ({ getUserId: () => 'user-1' }));
vi.mock('@/stores/students/students-list/useInstituteDetailsStore', () => ({
    useInstituteDetailsStore: () => ({ getPackageSessionId: () => 'ps1' }),
}));
vi.mock('../../../-hooks/use-slides', () => ({
    useSlidesMutations: () => ({ addUpdateDocumentSlide: mocks.save }),
}));
vi.mock('../simulation-record-panel', () => ({
    SimulationRecordPanel: ({ canGiveBack }: { canGiveBack?: boolean }) => (
        <div>{canGiveBack ? 'record: can give back' : 'record: read only'}</div>
    ),
}));

const FILE_A = '0d6f1c1e-2b3a-4c5d-8e9f-000000000001';
const FILE_B = '0d6f1c1e-2b3a-4c5d-8e9f-000000000002';

const withPage: SimulationManifest = {
    ...createDefaultSimulation(),
    package: {
        file_id: FILE_A,
        file_name: 'a.html',
        bytes: 1000,
        version: '0.1.0',
        reports_steps: true,
        uploaded_at: '',
    },
    name: 'Case A',
    parts: [{ id: 'S01', label: 'One' }],
};

const slideWith = (json: string, status = 'DRAFT') =>
    ({
        id: 's1',
        title: 'Simulation 1',
        status,
        source_type: 'DOCUMENT',
        document_slide: { id: 'd1', type: 'SIMULATION', data: json, published_data: null },
    }) as unknown as Slide;

const open = (slide: Slide, isEditable = true, canGiveBack?: boolean) => {
    useContentStore.setState({ items: [slide], activeItem: slide });
    return render(
        <QueryClientProvider client={new QueryClient()}>
            <SimulationSlideEditor
                slide={slide}
                isEditable={isEditable}
                canGiveBack={canGiveBack}
            />
        </QueryClientProvider>
    );
};

const draft = () =>
    parseSimulation(useContentStore.getState().activeItem?.document_slide?.data ?? null);

/** What the slide list holds once it is read again after a save. */
const serverStores = (json: string, status = 'DRAFT') =>
    act(() => useContentStore.getState().setItems([slideWith(json, status)]));

beforeEach(() => {
    vi.clearAllMocks();
    mocks.upload.mockResolvedValue(FILE_B);
    mocks.publicUrl.mockResolvedValue('https://cdn.example/page.html');
    mocks.save.mockResolvedValue({});
});

describe('SimulationSlideEditor', () => {
    it('uploads the chosen page as text/html and puts it in the draft', async () => {
        const { container } = open(slideWith(serializeSimulation(createDefaultSimulation())));
        const page = `<meta charset="utf-8"><script type="application/json" id="vacademy-simulation">{"format":1,"name":"Case B","version":"2","parts":[{"id":"S01","label":"One"}]}</script><script>post('vacademy:sim')</script>`;
        const file = new File([page], 'b.html', { type: '' });
        fireEvent.change(container.querySelector('input[type=file]')!, {
            target: { files: [file] },
        });
        await waitFor(() => expect(draft().package?.file_id).toBe(FILE_B));
        const [sent, , userId, source, sourceId] = mocks.upload.mock.calls[0]!;
        expect((sent as File).type).toBe('text/html');
        expect([userId, source, sourceId]).toEqual(['user-1', 'COURSE_BUILDER', 'inst-1']);
        expect(mocks.publicUrl).toHaveBeenCalledWith(FILE_B);
        expect(draft()).toMatchObject({
            name: 'Case B',
            package: { version: '2', reports_steps: true, file_name: 'b.html' },
        });
        expect(screen.getByText('status.unsaved')).toBeTruthy();
    });

    it('keeps the old page when the new one gets no address', async () => {
        mocks.publicUrl.mockResolvedValue('');
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        const { container } = open(slideWith(serializeSimulation(withPage)));
        fireEvent.change(container.querySelector('input[type=file]')!, {
            target: { files: [new File(['<p>x</p>'], 'b.html')] },
        });
        await waitFor(() => expect(mocks.publicUrl).toHaveBeenCalled());
        await screen.findByText('simulation.package.replace');
        expect(draft().package?.file_id).toBe(FILE_A);
    });

    it('records a sign-off once, then shows the record the server stored', async () => {
        open(slideWith(serializeSimulation(withPage), 'PUBLISHED'));
        expect(screen.getByText('simulation.review.none')).toBeTruthy();
        fireEvent.change(screen.getByLabelText('simulation.review.name'), {
            target: { value: 'Dr Rao' },
        });
        fireEvent.click(screen.getByText('simulation.review.record {"version":"0.1.0"}'));
        await waitFor(() => expect(mocks.save).toHaveBeenCalledTimes(1));
        const payload = mocks.save.mock.calls[0]![0];
        expect(payload).toMatchObject({ id: 's1', status: 'UNSYNC', new_slide: false });
        expect(payload.document_slide).toMatchObject({ id: 'd1', type: 'SIMULATION' });
        expect(JSON.parse(payload.document_slide.data).review).toMatchObject({
            name: 'Dr Rao',
            confirm: true,
        });
        // The draft the header would send never carries the flag.
        expect(useContentStore.getState().activeItem?.document_slide?.data).not.toContain(
            'confirm'
        );

        const stored: SimulationManifest = {
            ...withPage,
            review: {
                ...withPage.review,
                name: 'Dr Rao',
                file_id: FILE_A,
                version: '0.1.0',
                recorded_by: 'user-1',
                recorded_by_name: 'Asha',
                recorded_at: '2026-12-24T14:00:00Z',
            },
        };
        serverStores(serializeSimulation(stored), 'UNSYNC');
        expect(screen.getByText(/simulation\.review\.recorded .*Asha/)).toBeTruthy();
        expect(screen.queryByText('status.unsaved')).toBeNull();

        // Edits made after the save still reach the draft the header sends.
        fireEvent.click(screen.getByLabelText(/simulation\.use\.mode\.ASSESSMENT/));
        expect(draft().mode).toBe('ASSESSMENT');
        expect(screen.getByText('status.unsaved')).toBeTruthy();
    });

    it('gives staff who cannot edit the results, and no way to change the slide', () => {
        const { container } = open(slideWith(serializeSimulation(withPage)), false);
        expect(screen.getByText('tabs.results')).toBeTruthy();
        expect(container.querySelector('input[type=file]')).toBeNull();
        expect(screen.queryByText(/simulation\.review\.record /)).toBeNull();
        expect(screen.queryByText('simulation.guide.heading')).toBeNull();
        expect(screen.getByText('simulation.preview.open')).toBeTruthy();
        fireEvent.mouseDown(screen.getByText('tabs.results'));
        expect(screen.getByText('record: read only')).toBeTruthy();
    });

    it('lets a teacher whose course is locked give an attempt back, and nothing else', () => {
        const { container } = open(slideWith(serializeSimulation(withPage)), false, true);
        expect(container.querySelector('input[type=file]')).toBeNull();
        expect(screen.queryByText(/simulation\.review\.record /)).toBeNull();
        fireEvent.mouseDown(screen.getByText('tabs.results'));
        expect(screen.getByText('record: can give back')).toBeTruthy();
    });

    it('does not put its own edits back over a restored version', () => {
        const first = serializeSimulation(withPage);
        const readAgain = () =>
            act(() => {
                const fresh = slideWith(first);
                useContentStore.setState({ items: [fresh], activeItem: fresh });
            });
        const { unmount } = open(slideWith(first));
        fireEvent.click(screen.getByLabelText(/simulation\.use\.mode\.ASSESSMENT/));
        expect(draft().mode).toBe('ASSESSMENT');

        // An ordinary re-read of the slide list keeps what the teacher has typed.
        readAgain();
        expect(draft().mode).toBe('ASSESSMENT');

        // Version History puts the first version back: the editor stands aside.
        noteVersionRestore('s1');
        readAgain();
        expect(draft().mode).toBe('PRACTICE');

        // The editor built from the restored version works as usual.
        unmount();
        open(slideWith(first));
        fireEvent.click(screen.getByLabelText(/simulation\.use\.mode\.ASSESSMENT/));
        expect(draft().mode).toBe('ASSESSMENT');
        readAgain();
        expect(draft().mode).toBe('ASSESSMENT');
    });

    it('does not attach a page that finishes uploading after the teacher left the slide', async () => {
        const warned = vi.spyOn(toast, 'warning').mockImplementation(() => '');
        let finish: (id: string) => void = () => undefined;
        mocks.upload.mockReturnValue(
            new Promise<string>((resolve) => {
                finish = resolve;
            })
        );
        const { container, unmount } = open(slideWith(serializeSimulation(withPage)));
        fireEvent.change(container.querySelector('input[type=file]')!, {
            target: { files: [new File(['<p>x</p>'], 'b.html')] },
        });
        await waitFor(() => expect(mocks.upload).toHaveBeenCalled());
        unmount();
        await act(async () => finish(FILE_B));
        await waitFor(() =>
            expect(warned).toHaveBeenCalledWith('simulation.package.leftDuringUpload')
        );
        expect(draft().package?.file_id).toBe(FILE_A);
        warned.mockRestore();
    });

    it('previews in the learner frame and listens to that frame only', async () => {
        open(slideWith(serializeSimulation(withPage)));
        fireEvent.click(screen.getByText('simulation.preview.open'));
        const frame = (await screen.findByTitle('Case A')) as HTMLIFrameElement;
        expect(frame.getAttribute('name')).toBe('vacademy-simulation');
        expect(frame.getAttribute('sandbox')).toBe(
            'allow-scripts allow-popups allow-popups-to-escape-sandbox'
        );
        expect(frame.getAttribute('allow')).toBe('autoplay; fullscreen');
        expect(frame.getAttribute('src')).toBe('https://cdn.example/page.html');

        const inside = { postMessage: vi.fn() };
        Object.defineProperty(frame, 'contentWindow', { value: inside });
        const post = (data: unknown, source: unknown) => {
            const event = new MessageEvent('message', { data });
            Object.defineProperty(event, 'source', { value: source });
            act(() => void window.dispatchEvent(event));
        };
        const step = {
            type: 'vacademy:sim',
            attempt: 'k3j9x2ab',
            events: [{ n: 1, action: 'looked' }],
        };
        post(step, window);
        expect(screen.getByText('simulation.preview.steps {"n":0}')).toBeTruthy();
        post(step, inside);
        post(step, inside);
        expect(screen.getByText('simulation.preview.steps {"n":1}')).toBeTruthy();

        post({ type: 'vacademy:sim:hello', format: 1 }, inside);
        expect(inside.postMessage).toHaveBeenCalledWith(
            {
                type: 'vacademy:sim:config',
                format: 1,
                preview: true,
                mode: 'PRACTICE',
                parts: { S01: { left: null } },
                left: null,
            },
            '*'
        );
        post({ type: 'vacademy:sim:exit' }, window);
        expect(screen.queryByTitle('Case A')).not.toBeNull();
        post({ type: 'vacademy:sim:exit' }, inside);
        expect(screen.queryByTitle('Case A')).toBeNull();
        expect(mocks.save).not.toHaveBeenCalled();
    });
});
