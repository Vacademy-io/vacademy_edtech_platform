import { describe, expect, it } from 'vitest';
import {
    CONTENT_SCOPE_OFF,
    applyLectureAccess,
    keepLectureBatchIds,
    lectureBatchOptions,
    lectureScopeTag,
    normalizeContentScope,
    resolveLectureAccess,
} from './content-scope';
import type { ContentScope, LectureFlags } from './content-scope';

const restricted: ContentScope = {
    enabled: true,
    restricted: true,
    batchIds: ['b1', 'b2'],
    sharedContent: false,
};
const admin: ContentScope = { enabled: true, restricted: false, batchIds: [], sharedContent: false };
const sharedEditor: ContentScope = { ...restricted, sharedContent: true };

const teacherFlags: LectureFlags = {
    readOnly: true,
    canEditStructure: false,
    canEditAllowed: false,
    canDeleteAllowed: false,
    showAddSlide: true,
    canReorder: false,
};

describe('normalizeContentScope (the gate)', () => {
    it('is off for anything but an explicit enabled:true', () => {
        for (const raw of [
            undefined,
            null,
            '',
            'enabled',
            [],
            {},
            { enabled: 'true', restricted: true, batch_ids: ['b1'] },
            { enabled: false, restricted: true, batch_ids: ['b1'] },
            { restricted: true, batch_ids: ['b1'] },
        ]) {
            expect(normalizeContentScope(raw)).toBe(CONTENT_SCOPE_OFF);
        }
    });

    it('reads a restricted user and drops junk ids', () => {
        expect(
            normalizeContentScope({
                enabled: true,
                restricted: true,
                batch_ids: ['b1', 7, '', null],
            })
        ).toEqual({ enabled: true, restricted: true, batchIds: ['b1'], sharedContent: false });
    });

    it('ignores batch ids for an unrestricted user', () => {
        expect(
            normalizeContentScope({ enabled: true, restricted: false, batch_ids: ['b1'] })
        ).toEqual({ enabled: true, restricted: false, batchIds: [], sharedContent: false });
        expect(normalizeContentScope({ enabled: true })).toEqual(admin);
    });
});

describe('resolveLectureAccess', () => {
    it('is "default" when the setting is off or the user is not restricted', () => {
        expect(resolveLectureAccess(CONTENT_SCOPE_OFF, ['zz'])).toBe('default');
        expect(resolveLectureAccess(admin, ['zz'])).toBe('default');
        expect(resolveLectureAccess(admin, undefined)).toBe('default');
    });

    it('is "own" only when every batch of the lecture is granted', () => {
        expect(resolveLectureAccess(restricted, ['b1'])).toBe('own');
        expect(resolveLectureAccess(restricted, ['b2', 'b1'])).toBe('own');
        expect(resolveLectureAccess(restricted, ['b1', 'head-office'])).toBe('shared');
        expect(resolveLectureAccess(restricted, ['head-office'])).toBe('shared');
    });

    it('treats an unknown or empty batch list as shared', () => {
        expect(resolveLectureAccess(restricted, undefined)).toBe('shared');
        expect(resolveLectureAccess(restricted, null)).toBe('shared');
        expect(resolveLectureAccess(restricted, [])).toBe('shared');
        expect(resolveLectureAccess({ ...restricted, batchIds: [] }, ['b1'])).toBe('shared');
    });
});

describe('applyLectureAccess', () => {
    it('returns the very same flags for "default"', () => {
        expect(applyLectureAccess(teacherFlags, 'default')).toBe(teacherFlags);
    });

    it('opens an own lecture, keeping the role\'s "hide Add Slide" switch', () => {
        expect(applyLectureAccess(teacherFlags, 'own')).toEqual({
            readOnly: false,
            canEditStructure: true,
            canEditAllowed: true,
            canDeleteAllowed: true,
            showAddSlide: true,
            canReorder: false,
        });
        expect(
            applyLectureAccess({ ...teacherFlags, showAddSlide: false }, 'own').showAddSlide
        ).toBe(false);
    });

    it('closes a shared lecture even for a role with every edit switch on', () => {
        const generous: LectureFlags = {
            readOnly: false,
            canEditStructure: true,
            canEditAllowed: true,
            canDeleteAllowed: true,
            showAddSlide: true,
            canReorder: true,
        };
        expect(applyLectureAccess(generous, 'shared')).toEqual({
            readOnly: true,
            canEditStructure: false,
            canEditAllowed: false,
            canDeleteAllowed: false,
            showAddSlide: false,
            canReorder: false,
        });
    });
});

describe('lectureScopeTag', () => {
    const course = ['b1', 'b2', 'b3'];
    const tag = (
        scope: ContentScope,
        lectureBatchIds: string[] | undefined,
        courseBatchIds = course
    ) => lectureScopeTag({ scope, lectureBatchIds, currentBatchId: 'b1', courseBatchIds });

    it('shows nothing when the setting is off', () => {
        expect(tag(CONTENT_SCOPE_OFF, ['b1'])).toBeNull();
        expect(tag(CONTENT_SCOPE_OFF, ['b1', 'b2', 'b3'])).toBeNull();
    });

    it('shows nothing when the batches are unknown', () => {
        expect(tag(admin, undefined)).toBeNull();
        expect(tag(restricted, [])).toBeNull();
    });

    it('restricted viewer: shared vs own', () => {
        expect(tag(restricted, ['b1', 'head-office'])).toEqual({ kind: 'shared' });
        expect(tag(restricted, ['b1'])).toEqual({ kind: 'only-this-batch' });
        expect(tag(restricted, ['b1', 'b2'])).toEqual({ kind: 'only-batches', count: 2 });
        // Their two batches are all they can see of the course — still their own.
        expect(tag(restricted, ['b1', 'b2'], ['b1', 'b2'])).toEqual({
            kind: 'only-batches',
            count: 2,
        });
    });

    it('unrestricted viewer: compares with every batch of the course', () => {
        expect(tag(admin, ['b1'])).toEqual({ kind: 'only-this-batch' });
        expect(tag(admin, ['b1', 'b2'])).toEqual({ kind: 'only-batches', count: 2 });
        expect(tag(admin, ['b1', 'b2', 'b3'])).toEqual({ kind: 'shared' });
        expect(tag(admin, ['b1', 'b2', 'b3', 'other-course'])).toEqual({ kind: 'shared' });
        expect(tag(admin, ['b1', 'b1', 'b2'])).toEqual({ kind: 'only-batches', count: 2 });
    });

    it('unrestricted viewer: no tag when the course has just this one batch', () => {
        expect(tag(admin, ['b1'], ['b1'])).toBeNull();
        expect(tag(admin, ['b1', 'other-course'], ['b1'])).toEqual({ kind: 'shared' });
    });
});

describe('lectureBatchOptions', () => {
    const options = (scope: ContentScope, currentBatchId: string | undefined, course: string[]) =>
        lectureBatchOptions({ scope, currentBatchId, courseBatchIds: course });

    it('is null (usual dialog) when the setting is off or the user is not restricted', () => {
        expect(options(CONTENT_SCOPE_OFF, 'b1', ['b1', 'b2'])).toBeNull();
        expect(options(admin, 'b1', ['b1', 'b2'])).toBeNull();
    });

    it('defaults to the open batch and offers "All my batches" only with more than one', () => {
        expect(options(restricted, 'b1', ['b1', 'b2', 'b3'])).toEqual({
            canAdd: true,
            currentBatchId: 'b1',
            allMyBatchIds: ['b1', 'b2'],
        });
        expect(options(restricted, 'b1', ['b1', 'b3'])).toEqual({
            canAdd: true,
            currentBatchId: 'b1',
            allMyBatchIds: null,
        });
    });

    it('never offers a batch outside the grants', () => {
        const result = options(restricted, 'b2', ['b1', 'b2', 'b3', 'b4']);
        expect(result?.allMyBatchIds).toEqual(['b1', 'b2']);
        // A granted batch of ANOTHER course is not offered either.
        expect(options(restricted, 'b1', ['b1', 'x'])?.allMyBatchIds).toBeNull();
    });

    it("blocks adding when the open batch is not one of the user's", () => {
        expect(options(restricted, 'b3', ['b1', 'b2', 'b3'])).toEqual({
            canAdd: false,
            currentBatchId: 'b3',
            allMyBatchIds: null,
        });
        expect(options(restricted, undefined, ['b1'])?.canAdd).toBe(false);
    });
});

describe('keepLectureBatchIds', () => {
    it('keeps an own lecture where it is, and never sends an ungranted batch', () => {
        expect(keepLectureBatchIds(restricted, ['b2', 'b1'], 'b1')).toEqual(['b2', 'b1']);
        expect(keepLectureBatchIds(restricted, ['b1', 'head-office'], 'b1')).toEqual(['b1']);
        expect(keepLectureBatchIds(restricted, [], 'b1')).toEqual(['b1']);
        expect(keepLectureBatchIds(restricted, undefined, 'b9')).toEqual([]);
    });

    it('a shared-content user keeps every batch of a lecture their batches use', () => {
        expect(keepLectureBatchIds(sharedEditor, ['b1', 'head-office'], 'b1')).toEqual([
            'b1',
            'head-office',
        ]);
        expect(keepLectureBatchIds(sharedEditor, ['b2', 'b1'], 'b1')).toEqual(['b2', 'b1']);
        // Not one of their batches: nothing ungranted is sent.
        expect(keepLectureBatchIds(sharedEditor, ['head-office'], 'b9')).toEqual([]);
        expect(keepLectureBatchIds(sharedEditor, [], 'b1')).toEqual(['b1']);
    });
});

describe('shared content role', () => {
    it('reads shared_content only for a restricted user', () => {
        expect(
            normalizeContentScope({
                enabled: true,
                restricted: true,
                batch_ids: ['b1'],
                shared_content: true,
            }).sharedContent
        ).toBe(true);
        expect(
            normalizeContentScope({ enabled: true, restricted: false, shared_content: true })
                .sharedContent
        ).toBe(false);
        expect(
            normalizeContentScope({
                enabled: true,
                restricted: true,
                batch_ids: ['b1'],
                shared_content: 'true',
            }).sharedContent
        ).toBe(false);
        expect(CONTENT_SCOPE_OFF.sharedContent).toBe(false);
    });

    it('opens a lecture any of their batches uses; one only other batches use stays shared', () => {
        expect(resolveLectureAccess(sharedEditor, ['b1', 'head-office'])).toBe('own');
        expect(resolveLectureAccess(sharedEditor, ['b2'])).toBe('own');
        expect(resolveLectureAccess(sharedEditor, ['head-office', 'b9'])).toBe('shared');
        expect(resolveLectureAccess(sharedEditor, [])).toBe('shared');
        expect(resolveLectureAccess(restricted, ['b1', 'head-office'])).toBe('shared');
    });

    it('still tags a lecture other batches use as shared', () => {
        expect(
            lectureScopeTag({
                scope: sharedEditor,
                lectureBatchIds: ['b1', 'head-office'],
                currentBatchId: 'b1',
                courseBatchIds: ['b1'],
            })
        ).toEqual({ kind: 'shared' });
    });
});
