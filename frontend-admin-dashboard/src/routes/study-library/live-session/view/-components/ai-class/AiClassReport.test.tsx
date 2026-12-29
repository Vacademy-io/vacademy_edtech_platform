import type { ReactNode } from 'react';
import { render, screen, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import i18next from 'i18next';
import { I18nextProvider, initReactI18next } from 'react-i18next';
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

const { get } = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: { get } }));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/services/upload_file', () => ({ getPublicUrl: vi.fn(async () => '') }));
// The shared table mounts the student-list dialogs; none of them matters here.
vi.mock(
    '@/components/design-system/table-components/student-menu-options/change-batch-dialog',
    () => ({ ChangeBatchDialog: () => null })
);
vi.mock(
    '@/components/design-system/table-components/student-menu-options/extend-session-dialog',
    () => ({ ExtendSessionDialog: () => null })
);
vi.mock(
    '@/components/design-system/table-components/student-menu-options/re-register-dialog',
    () => ({ ReRegisterDialog: () => null })
);
vi.mock(
    '@/components/design-system/table-components/student-menu-options/terminate-registration-dialog',
    () => ({
        TerminateRegistrationDialog: () => null,
    })
);
vi.mock(
    '@/components/design-system/table-components/student-menu-options/delete-student-dialog',
    () => ({ DeleteStudentDialog: () => null })
);
vi.mock(
    '@/routes/manage-students/students-list/-components/students-list/bulk-extend-access-dialog',
    () => ({ BulkExtendAccessDialog: () => null })
);
vi.mock('@/routes/manage-students/students-list/-hooks/useDialogStore', () => ({
    useDialogStore: () => ({ closeAllDialogs: () => undefined }),
}));
vi.mock('@/components/core/dashboard-loader', () => ({ DashboardLoader: () => null }));

import english from '../../../../../../../public/locales/en/studyLibraryAiClass.json';
import samples from '../../../-utils/__fixtures__/ai-class-http.json';
import type { AiClassGivenReport, AiClassReport as Report } from '../../../-services/ai-class';
import { AiClassReportView } from './AiClassReport';
import { AiClassSection } from './AiClassSection';

const i18n = i18next.createInstance();
beforeAll(async () => {
    await i18n.use(initReactI18next).init({
        lng: 'en',
        resources: { en: { studyLibraryAiClass: english } },
        interpolation: { escapeValue: false },
    });
});
beforeEach(() => vi.clearAllMocks());

const Wrapper = ({ children }: { children: ReactNode }) => (
    <I18nextProvider i18n={i18n}>
        <QueryClientProvider
            client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
        >
            {children}
        </QueryClientProvider>
    </I18nextProvider>
);
const ended = samples.report_staff_after_the_class.body as unknown as AiClassGivenReport;
const show = (report: Report, now = 0) =>
    render(
        <AiClassReportView
            report={report}
            now={now}
            timezone="Asia/Kolkata"
            creditsPerMinute={10}
        />,
        { wrapper: Wrapper }
    );
const text = () => document.body.textContent ?? '';

describe('AiClassReportView', () => {
    it('a class that has ended: what happened, in the class timezone', () => {
        show(ended);
        // 06:45:44 UTC is 12:15 in India.
        expect(text()).toMatch(/Dec 25, 2026, 12:15\sPM/);
        expect(text()).toContain('5 minutes');
        expect(text()).toContain('4 minutes, 40 credits');
        expect(text()).toContain('3 learners');
        expect(text()).toContain('Completed');
        expect(text()).toContain(english.report.endReason.completed);
        expect(text()).toContain('3,715 points');
        // No key was left without its words.
        expect(text()).not.toMatch(/report\.|\{\{/);
    });

    it('shows each question with its tally and the right answer', () => {
        show(ended);
        for (const round of ended.rounds) expect(text()).toContain(round.prompt);
        expect(screen.getAllByText('67% right')).toHaveLength(3);
        expect(screen.getAllByText(english.report.rightAnswer)).toHaveLength(2);
        expect(text()).toContain('Right answer: 5');
        expect(text()).toContain('2 of 3 answered');
    });

    it('marks a poll as not marked, with no right answer', () => {
        const poll = {
            ...ended.rounds[0]!,
            number: 0,
            kind: 'poll' as const,
            graded: false,
            correct_index: null,
            correct_text: null,
        };
        show({ ...ended, rounds: [poll] });
        expect(text()).toContain('Quick guess');
        expect(text()).toContain('Not marked');
        expect(text()).not.toContain('% right');
        expect(text()).not.toContain('Right answer');
    });

    it('lists learners with what to go over, and those without a result', () => {
        show({
            ...ended,
            learners: [
                { user_id: 'dev', name: 'Dev Mehta', joined_at: null, result: null },
                ...ended.learners,
            ],
        });
        const rows = screen.getAllByRole('row').map((row) => row.textContent ?? '');
        expect(rows[1]).toContain('Amit Shah');
        expect(rows[1]).toContain('4 of 4');
        expect(rows[1]).toContain('Nothing to go over');
        // Three right, one left unanswered: out of what was asked, not out of what was answered.
        expect(rows[2]).toContain('3 of 4 (answered 3)');
        expect(rows[2]).toContain('Planning a journey');
        expect(rows[4]).toContain('Dev Mehta');
        expect(rows[4]).toContain('Joined, no result');
    });

    it('puts the doubt nobody answered first and says so', () => {
        show(ended);
        const doubts = screen
            .getAllByRole('listitem')
            .filter((item) => (item.textContent ?? '').includes('Asked by'));
        expect(doubts).toHaveLength(3);
        expect(within(doubts[0]!).getByText('Needs your answer')).toBeTruthy();
        expect(doubts[0]!.textContent).toContain('Who will win the cricket match today?');
        expect(within(doubts[1]!).getByText('Answered in class')).toBeTruthy();
    });

    it('shows a doubt the check held back as held back, and one nobody could check as to be answered', () => {
        const first = ended.doubts[0]!;
        show({
            ...ended,
            doubts: [
                { ...first, id: 'h', text: 'Something rude', answered: false, held: true, votes: 5 },
                { ...first, id: 'w', text: 'Why is the sky blue?', answered: false, waiting: true },
            ],
        });
        const doubts = screen
            .getAllByRole('listitem')
            .filter((item) => (item.textContent ?? '').includes('Asked by'));
        expect(doubts).toHaveLength(2);
        expect(doubts[0]!.textContent).toContain('Why is the sky blue?');
        expect(within(doubts[0]!).getByText('Needs your answer')).toBeTruthy();
        expect(doubts[0]!.textContent).toContain(english.report.notChecked);
        expect(doubts[1]!.textContent).toContain('Something rude');
        expect(within(doubts[1]!).getByText(english.report.heldBack)).toBeTruthy();
        expect(doubts[1]!.textContent).toContain(english.report.heldBackHint);
        expect(within(doubts[1]!).queryByText('Needs your answer')).toBeNull();
    });

    it('says what was answered in writing, by whom, and what was still not clear', () => {
        const first = ended.doubts[0]!;
        show({
            ...ended,
            chat: 2,
            doubts: [
                {
                    ...first,
                    id: 'a',
                    text: 'What is a force?',
                    votes: 4,
                    answered: true,
                    answer: 'A push or a pull.',
                    answer_by: 'ai',
                },
                {
                    ...first,
                    id: 'b',
                    text: 'Is weight a force?',
                    votes: 3,
                    answered: true,
                    answer: 'Yes: the pull of the earth.',
                    answer_by: 'staff',
                    answer_name: 'Asha Rao',
                    corrected: true,
                },
                {
                    ...first,
                    id: 'c',
                    text: 'Why do things fall?',
                    votes: 0,
                    answered: false,
                    held: true,
                    again: 2,
                    answer: 'Gravity pulls them.',
                    answer_by: 'ai',
                },
            ],
        });
        const [unclear, byAi, byStaff] = screen
            .getAllByRole('listitem')
            .filter((item) => (item.textContent ?? '').includes('Asked by'));
        // Held back from the class, but it needs a person: not among what the check kept away.
        expect(within(unclear!).getByText('Needs your answer')).toBeTruthy();
        expect(unclear!.textContent).toContain('Gravity pulls them.');
        expect(within(unclear!).getByText(english.report.stillNotClear)).toBeTruthy();
        expect(within(byAi!).getByText('Answered in writing')).toBeTruthy();
        expect(within(byAi!).getByText('The AI teacher answered')).toBeTruthy();
        expect(byAi!.textContent).not.toContain(english.report.stillNotClear);
        expect(within(byStaff!).getByText('Corrected by Asha Rao')).toBeTruthy();
        expect(text()).toContain('2 short messages (greetings and thanks) needed no answer.');
        expect(text()).not.toMatch(/report\.\w|\{\{/);
    });

    it('puts a private message before everything else, in words only for those who may read it', () => {
        const message = {
            id: 'p1',
            text: 'I am scared to go home',
            by_name: 'Amit',
            answer: null,
            answer_name: null,
            care_by: null,
        };
        const { unmount } = show({
            ...ended,
            private: {
                n: 2,
                items: [message, { ...message, id: 'p2', care_by: 'Asha Rao' }],
            },
        });
        const words = text();
        expect(words.indexOf('2 private messages from learners')).toBeGreaterThanOrEqual(0);
        expect(words.indexOf('I am scared to go home')).toBeLessThan(words.indexOf('Podium'));
        const [open, seenTo] = screen
            .getAllByRole('listitem')
            .filter((item) => (item.textContent ?? '').includes('I am scared'));
        expect(within(open!).getByText(english.report.private.open)).toBeTruthy();
        expect(within(seenTo!).getByText('Asha Rao is taking care of it.')).toBeTruthy();
        unmount();

        show({ ...ended, private: { n: 1, items: null } });
        expect(text()).toContain('A private message from a learner');
        expect(text()).toContain(english.report.private.hidden);
    });

    it('shows a private message while the class is still open or running', () => {
        const open = samples.report_staff_while_open.body as unknown as AiClassGivenReport;
        const message = {
            id: 'p1',
            text: 'I am scared to go home',
            by_name: 'Amit',
            answer: 'I am with you.',
            answer_name: 'Asha Rao',
            care_by: 'Asha Rao',
        };
        for (const state of ['open', 'live'] as const) {
            const { unmount } = show({
                ...open,
                state,
                started_at_ms: state === 'live' ? 1_000_000 : null,
                private: { n: 1, items: [message] },
            });
            expect(text()).toContain('I am scared to go home');
            expect(text()).toContain('Asha Rao replied: I am with you.');
            expect(text()).not.toContain(english.report.private.open);
            unmount();
        }
    });

    it('says in words how a class was called off, moved, or could not be paid for', () => {
        for (const reason of ['cancelled', 'rescheduled', 'credits'] as const) {
            const { unmount } = show({ ...ended, completed: false, end_reason: reason });
            expect(text()).toContain(english.report.endReason[reason]);
            expect(text()).not.toContain(english.report.endReason.unknown);
            unmount();
        }
    });

    it('a class nobody came to is not an error', () => {
        show({
            ...ended,
            started_at_ms: null,
            end_reason: 'nobody_came',
            minutes_charged: 0,
            completed: false,
            progress: null,
            podium: [],
            doubts: [],
            learners: [],
            rounds: [],
        });
        for (const key of ['podiumNone', 'questionsNone', 'learnersNone', 'doubtsNone'] as const) {
            expect(text()).toContain(english.report[key]);
        }
        expect(text()).toContain(english.report.endReason.nobody_came);
        expect(text()).toContain('Not taught');
    });

    it('says where a class stopped when it did not finish', () => {
        show({
            ...ended,
            completed: false,
            end_reason: 'ended_by_staff',
            progress: { ...ended.progress!, percent: 50, topic_title: 'Speed' },
        });
        expect(text()).toContain('50% taught, up to Speed');
    });

    it('a class that has not been given says when it starts', () => {
        const report = samples.report_staff_not_given.body as Report & { starts_at_ms: number };
        const { unmount } = show(report, report.starts_at_ms - 1000);
        expect(text()).toContain('This class has not been given yet');
        expect(text()).toContain('It starts on Dec 25, 2026');
        unmount();
        show(report, report.starts_at_ms + 1000);
        expect(text()).toContain('It was planned for Dec 25, 2026');
    });

    it('open, then running', () => {
        const open = samples.report_staff_while_open.body as unknown as AiClassGivenReport;
        const { unmount } = show(open);
        expect(text()).toContain('1 learner is waiting.');
        unmount();
        show({ ...open, state: 'live', started_at_ms: 1_000_000 }, 1_000_000 + 7 * 60_000);
        expect(text()).toContain('In progress');
        expect(text()).toContain('Teaching for 7 minutes so far.');
    });
});

describe('AiClassSection', () => {
    const section = (
        <AiClassSection sessionId="live-1" timezone="Asia/Kolkata" scheduleIds={['s-1']} />
    );

    it('shows what the class teaches, then how it went', async () => {
        get.mockImplementation(async (url: string) => ({
            data: url.endsWith('/report') ? ended : samples.setup_get.body,
        }));
        render(section, { wrapper: Wrapper });
        expect(await screen.findByText(english.view.teaches)).toBeTruthy();
        for (const lesson of samples.setup_get.body.lessons) {
            expect(text()).toContain(lesson.title);
        }
        expect(await screen.findByText('Podium')).toBeTruthy();
        expect(text()).not.toMatch(/(view|estimate|report)\.\w|\{\{/);
    });

    it('says so when nothing was picked, and offers a retry when the report fails', async () => {
        get.mockImplementation(async (url: string) => {
            if (url.endsWith('/availability')) return { data: { enabled: true } };
            throw { response: { status: url.endsWith('/report') ? 500 : 404 } };
        });
        render(section, { wrapper: Wrapper });
        expect(await screen.findByText(english.view.notSetUp)).toBeTruthy();
        expect(await screen.findByText(english.report.loadFailed)).toBeTruthy();
        expect(screen.getByRole('button', { name: english.retry })).toBeTruthy();
    });
});
