import { readdirSync, readFileSync } from 'node:fs';
import { join, relative, resolve } from 'node:path';
import type { ReactNode } from 'react';
import Cookies from 'js-cookie';
import { act, renderHook } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { beforeEach, describe, expect, it, vi } from 'vitest';

// A storage that is there before the modules below load (Node's global one is unconfigured here).
const stored = vi.hoisted(() => {
    const values = new Map<string, string>();
    vi.stubGlobal('localStorage', {
        getItem: (key: string) => values.get(key) ?? null,
        setItem: (key: string, value: string) => void values.set(key, String(value)),
        removeItem: (key: string) => void values.delete(key),
        clear: () => values.clear(),
    });
    return values;
});

vi.mock('@/lib/auth/axiosInstance', () => ({
    default: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
}));
// The slides hook takes one function from this module, for reading slides; the saves do not use it.
vi.mock(
    '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-helper/helper',
    () => ({ cleanVideoQuestions: (questions: unknown) => questions })
);
// The enrolment services look up the institute's custom fields in a cache; none is cached here.
vi.mock('@/services/custom-field-settings', () => ({
    getCustomFieldSettingsFromCache: () => null,
}));

import { TokenKey } from '@/constants/auth/tokens';
import {
    DELETE_PAYMENT_OPTION_URL,
    ENROLL_STUDENT_MANUALLY,
    GET_BATCH_LIST,
    GET_INVITE_BY_PAYMENT_OPTION_ID_URL,
    GET_PAYMENT_OPTIONS,
    GET_SESSION_DETAILS,
    GET_USER_PLANS,
    INIT_COURSE_STUDY_LIBRARY,
    INIT_STUDY_LIBRARY,
    SAVE_PAYMENT_OPTION,
    UPDATE_INVITE_PAYMENT_OPTION_URL,
} from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { fetchBatches } from '@/routes/manage-institute/batches/-services/get-batches';
import {
    fetchCourseStudyLibraryDetails,
    fetchStudyLibraryDetails,
} from '@/routes/study-library/courses/-services/getStudyLibraryDetails';
import { useSlidesMutations } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-hooks/use-slides';
import {
    deletePaymentOption,
    getInvitesByPaymentOptionId,
    getPaymentOptions,
    savePaymentOption,
    updateInvitePaymentOption,
} from '@/services/payment-options';
import { enrollStudent } from '@/services/student-list-section/enroll-manually';
import { reEnrollStudent } from '@/services/student-list-section/re-enrollmanully';
import { getSessionData } from '@/services/study-library/session-management/getSessionData';
import { getUserPlans } from '@/services/user-plan';

const api = vi.mocked(authenticatedAxiosInstance);

// The token lists three institutes: the person only learns in the first one, teaches in the
// second one, and works in (has selected) the third one.
const FIRST = 'inst-first';
const SECOND = 'inst-second';
const SELECTED = 'inst-selected';
const THREE_INSTITUTES = { [FIRST]: ['STUDENT'], [SECOND]: ['TEACHER'], [SELECTED]: ['ADMIN'] };

const b64 = (value: object) => btoa(JSON.stringify(value)).replace(/=+$/, '');

function signIn(rolesByInstitute: Record<string, string[]>, selected?: string) {
    const authorities = Object.fromEntries(
        Object.entries(rolesByInstitute).map(([id, roles]) => [id, { roles, permissions: [] }])
    );
    Cookies.set(TokenKey.accessToken, `${b64({ alg: 'none' })}.${b64({ authorities })}.sig`);
    if (selected) localStorage.setItem('selectedInstituteId', selected);
}

// Every save of the slides hook that carries the institute in its address.
const SLIDE_SAVES = [
    'addUpdateVideoSlide',
    'addUpdateDocumentSlide',
    'addUpdateQuizSlide',
    'addUpdateAssignmentSlide',
    'addUpdateAudioSlide',
    'addUpdateScormSlide',
    'addUpdateAssessmentSlide',
    'addUpdateHtmlVideoSlide',
    'updateQuestionOrder',
    'updateAssignmentOrder',
] as const;
const SLIDE = { id: 'slide-1', new_slide: false } as never;

// An enrolment form with nothing filled in: the services add the institute themselves.
const ENROLMENT = {
    formData: {
        stepOneData: null,
        stepTwoData: null,
        stepThreeData: null,
        stepFourData: null,
        stepFiveData: null,
    },
    packageSessionId: 'batch-1',
};

function renderSlideSaves() {
    const client = new QueryClient();
    const wrapper = ({ children }: { children: ReactNode }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
    );
    return renderHook(() => useSlidesMutations('chapter-1', 'module-1', 'subject-1', 'batch-1'), {
        wrapper,
    });
}

/** The institute in the address of the only request that went out. */
function instituteInTheAddress() {
    expect(api.post).toHaveBeenCalledTimes(1);
    const address = new URL(String(api.post.mock.calls[0]?.[0]), 'https://dash.example');
    return address.searchParams.get('instituteId');
}

beforeEach(() => {
    stored.clear();
    Cookies.remove(TokenKey.accessToken);
    api.get.mockReset().mockResolvedValue({ data: [] });
    api.post.mockReset().mockResolvedValue({ data: 'saved' });
    api.put.mockReset().mockResolvedValue({ data: 'saved' });
    api.delete.mockReset().mockResolvedValue({ data: 'saved' });
});

describe('a person who works in an institute that is not the first one of the token', () => {
    beforeEach(() => signIn(THREE_INSTITUTES, SELECTED));

    it('is in the selected institute', () => {
        expect(getCurrentInstituteId()).toBe(SELECTED);
    });

    it.each(SLIDE_SAVES)('saving a slide (%s) names the selected institute', async (save) => {
        const { result } = renderSlideSaves();

        await act(async () => {
            await result.current[save](SLIDE);
        });

        expect(instituteInTheAddress()).toBe(SELECTED);
    });

    it('every payment option request names the selected institute', async () => {
        const inSelected = { params: { instituteId: SELECTED } };
        const option = { name: 'Monthly' } as never;
        const filter = { types: ['SUBSCRIPTION'], source: 'INSTITUTE', source_id: SELECTED };

        await savePaymentOption(option);
        await getPaymentOptions(filter);
        await getInvitesByPaymentOptionId(['option-1']);
        await updateInvitePaymentOption([]);
        await deletePaymentOption(['option-1']);

        expect(api.post.mock.calls).toEqual([
            [SAVE_PAYMENT_OPTION, option, inSelected],
            [GET_PAYMENT_OPTIONS, filter, inSelected],
            [GET_INVITE_BY_PAYMENT_OPTION_ID_URL, ['option-1'], inSelected],
        ]);
        expect(api.put.mock.calls).toEqual([[UPDATE_INVITE_PAYMENT_OPTION_URL, [], inSelected]]);
        expect(api.delete.mock.calls).toEqual([
            [DELETE_PAYMENT_OPTION_URL, { data: ['option-1'], ...inSelected }],
        ]);
    });

    it('courses, sessions and batches are read from the selected institute', async () => {
        await fetchStudyLibraryDetails();
        await fetchCourseStudyLibraryDetails('course-1');
        await getSessionData();
        await fetchBatches({ sessionId: 'session-1' });

        expect(api.get.mock.calls).toEqual([
            [INIT_STUDY_LIBRARY, { params: { instituteId: SELECTED } }],
            [
                INIT_COURSE_STUDY_LIBRARY,
                { params: { courseId: 'course-1', instituteId: SELECTED } },
            ],
            [GET_SESSION_DETAILS, { params: { instituteId: SELECTED } }],
            [GET_BATCH_LIST, { params: { sessionId: 'session-1', instituteId: SELECTED } }],
        ]);
    });

    it('a learner is enrolled, and enrolled again, in the selected institute', async () => {
        const inSelected = expect.objectContaining({ institute_id: SELECTED });

        await enrollStudent(ENROLMENT);
        await reEnrollStudent(ENROLMENT);

        expect(api.post.mock.calls).toEqual([
            [ENROLL_STUDENT_MANUALLY, inSelected],
            [ENROLL_STUDENT_MANUALLY, inSelected],
        ]);
    });

    it('the plans of a learner are read from the selected institute', async () => {
        await getUserPlans(1, 10, ['ACTIVE'], 'user-1');

        expect(api.post.mock.calls).toEqual([
            [
                GET_USER_PLANS,
                expect.objectContaining({ user_id: 'user-1', institute_id: SELECTED }),
                { params: { pageNo: 0, pageSize: 10 } },
            ],
        ]);
    });
});

describe('a person who has selected no institute', () => {
    beforeEach(() => signIn(THREE_INSTITUTES));

    it('reads courses from the first institute where they are not a learner', async () => {
        await fetchStudyLibraryDetails();
        await fetchCourseStudyLibraryDetails('course-1');

        expect(api.get.mock.calls).toEqual([
            [INIT_STUDY_LIBRARY, { params: { instituteId: SECOND } }],
            [INIT_COURSE_STUDY_LIBRARY, { params: { courseId: 'course-1', instituteId: SECOND } }],
        ]);
    });

    it('reads courses from the first institute when they are a learner in each', async () => {
        signIn({ [FIRST]: ['STUDENT'], [SECOND]: ['STUDENT'] });

        await fetchStudyLibraryDetails();

        expect(api.get.mock.calls).toEqual([
            [INIT_STUDY_LIBRARY, { params: { instituteId: FIRST } }],
        ]);
    });

    it('is in the first institute of the token everywhere else', async () => {
        expect(getCurrentInstituteId()).toBe(FIRST);

        await getSessionData();

        expect(api.get.mock.calls).toEqual([
            [GET_SESSION_DETAILS, { params: { instituteId: FIRST } }],
        ]);
    });
});

describe('a person with one institute', () => {
    const ONLY = 'inst-only';

    it.each([
        ['with nothing selected', undefined],
        ['with that institute selected', ONLY],
    ])('names that institute %s', async (_case, selected) => {
        signIn({ [ONLY]: ['ADMIN'] }, selected);
        expect(getCurrentInstituteId()).toBe(ONLY);

        const { result } = renderSlideSaves();
        await act(async () => {
            await result.current.addUpdateDocumentSlide(SLIDE);
        });
        expect(instituteInTheAddress()).toBe(ONLY);

        await deletePaymentOption(['option-1']);
        expect(api.delete).toHaveBeenCalledWith(DELETE_PAYMENT_OPTION_URL, {
            data: ['option-1'],
            params: { instituteId: ONLY },
        });
    });
});

describe('the code of the dashboard', () => {
    const SRC = resolve(process.cwd(), 'src');
    // The first institute of the token, read straight from the token.
    const FIRST_OF_TOKEN = /Object\.keys\([^)]*authorities[^)]*\)\s*\[0\]/;
    const VENDORED = join(SRC, 'components', 'common', 'excalidraw');

    function filesReadingTheFirstInstitute(folder: string, found: string[] = []): string[] {
        for (const entry of readdirSync(folder, { withFileTypes: true })) {
            const path = join(folder, entry.name);
            if (entry.isDirectory()) {
                if (path !== VENDORED) filesReadingTheFirstInstitute(path, found);
            } else if (/\.(ts|tsx|js|jsx)$/.test(entry.name) && !/test\.tsx?$/.test(entry.name)) {
                const code = readFileSync(path, 'utf8');
                if (code.includes('authorities') && FIRST_OF_TOKEN.test(code)) {
                    found.push(relative(SRC, path).split('\\').join('/'));
                }
            }
        }
        return found;
    }

    // Reads every source file once, hence the longer time allowed.
    it('reads the first institute of the token only where nothing is selected', () => {
        // Everything else asks getCurrentInstituteId() (or getInstituteId() of constants/helper).
        expect(filesReadingTheFirstInstitute(SRC)).toEqual(['lib/auth/instituteUtils.ts']);
    }, 60_000);
});
