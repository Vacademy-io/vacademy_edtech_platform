import { describe, expect, it } from 'vitest';
import { CONTENT_SCOPE_OFF } from '@/lib/content-scope';
import type { ContentScope } from '@/lib/content-scope';
import {
    findLecturePlace,
    lastLectureKey,
    lectureDestinations,
    moduleLabel,
    offeredLastLecture,
    readLastLecture,
} from '../board-lectures';
import type { LectureTreeSubject } from '../board-lectures';

const chapter = (id: string, name: string, batches: string[], order = 0, status = 'ACTIVE') => ({
    chapter: { id, chapter_name: name, status, chapter_order: order },
    chapter_in_package_sessions: batches,
});

const subjects: LectureTreeSubject[] = [
    {
        id: 'sub-1',
        name: 'Mechanics',
        modules: [
            {
                module: { id: 'mod-1', module_name: 'Laws of motion', status: 'ACTIVE' },
                chapters: [
                    chapter('ch-shared', "Newton's laws", ['b1', 'b2', 'b3'], 1),
                    chapter('ch-own', 'North revision', ['b1'], 2),
                    chapter('ch-mine2', 'Friction practice', ['b1', 'b2'], 0),
                    chapter('ch-gone', 'Old', ['b1'], 3, 'DELETED'),
                ],
            },
            { module: { id: 'mod-x', module_name: 'Removed', status: 'DELETED' }, chapters: [] },
        ],
    },
    {
        id: 'sub-2',
        name: 'DEFAULT',
        modules: [
            { module: { id: 'mod-2', module_name: 'default', status: 'ACTIVE' }, chapters: [] },
        ],
    },
    { id: 'sub-3', name: 'Loading', modules: null },
];

const restricted: ContentScope = {
    enabled: true,
    restricted: true,
    batchIds: ['b1', 'b2'],
    sharedContent: false,
};
const unrestricted: ContentScope = {
    enabled: true,
    restricted: false,
    batchIds: [],
    sharedContent: false,
};
const base = { subjects, batchId: 'b1', courseBatchIds: ['b1', 'b2', 'b3'] };

describe('lecture destinations', () => {
    it('offers every lecture of the batch when branch lectures are off', () => {
        const result = lectureDestinations({ ...base, scope: CONTENT_SCOPE_OFF });
        expect(result.restricted).toBe(false);
        expect(result.canCreate).toBe(true);
        expect(result.newLectureBatchIds).toEqual(['b1']);
        expect(result.modules.map((m) => m.moduleId)).toEqual(['mod-1', 'mod-2']);
        // Lecture order, deleted ones dropped.
        expect(result.modules[0]?.lectures.map((l) => l.chapterId)).toEqual([
            'ch-mine2',
            'ch-shared',
            'ch-own',
        ]);
    });

    it('is the same for an unrestricted user with branch lectures on', () => {
        const result = lectureDestinations({ ...base, scope: unrestricted });
        expect(result.restricted).toBe(false);
        expect(result.modules[0]?.lectures).toHaveLength(3);
    });

    it('offers a restricted teacher only lectures that live entirely in their batches', () => {
        const result = lectureDestinations({ ...base, scope: restricted });
        expect(result.restricted).toBe(true);
        expect(result.modules[0]?.lectures.map((l) => l.chapterId)).toEqual(['ch-mine2', 'ch-own']);
        // A new lecture is for the batch that is open — never a batch outside the grants.
        expect(result.canCreate).toBe(true);
        expect(result.newLectureBatchIds).toEqual(['b1']);
        // Modules stay listed so a new lecture can go into any of them.
        expect(result.modules.map((m) => m.moduleId)).toEqual(['mod-1', 'mod-2']);
    });

    it('offers nothing to create in a batch that is not the restricted teacher’s', () => {
        const result = lectureDestinations({ ...base, batchId: 'b3', scope: restricted });
        expect(result.canCreate).toBe(false);
        expect(result.newLectureBatchIds).toEqual([]);
    });

    it('treats a lecture with unknown batches as not the teacher’s own', () => {
        const result = lectureDestinations({
            subjects: [
                {
                    id: 's',
                    name: 'S',
                    modules: [
                        {
                            module: { id: 'm', module_name: 'M' },
                            chapters: [{ chapter: { id: 'c', chapter_name: 'C' } }],
                        },
                    ],
                },
            ],
            batchId: 'b1',
            courseBatchIds: ['b1'],
            scope: restricted,
        });
        expect(result.modules[0]?.lectures).toEqual([]);
    });

    it('hides placeholder names', () => {
        const result = lectureDestinations({ ...base, scope: CONTENT_SCOPE_OFF });
        const first = result.modules[0];
        const second = result.modules[1];
        expect(first && moduleLabel(first, 'Module')).toBe('Mechanics · Laws of motion');
        expect(second && moduleLabel(second, 'Module')).toBe('Module');
    });
});

describe('finding a lecture in the course', () => {
    it('returns its subject and module', () => {
        expect(findLecturePlace(subjects, 'ch-own')).toEqual({
            subjectId: 'sub-1',
            moduleId: 'mod-1',
        });
    });
    it('returns null when it is not there', () => {
        expect(findLecturePlace(subjects, 'nope')).toBeNull();
        expect(findLecturePlace(subjects, null)).toBeNull();
    });
});

describe('the lecture last added to', () => {
    const modules = [
        {
            subjectId: 'sub1',
            subjectName: 'Physics',
            moduleId: 'm1',
            moduleName: 'Motion',
            lectures: [
                { chapterId: 'c1', name: 'Speed' },
                { chapterId: 'c2', name: 'Velocity (renamed)' },
            ],
        },
        {
            subjectId: 'sub1',
            subjectName: 'Physics',
            moduleId: 'm2',
            moduleName: 'Forces',
            lectures: [],
        },
    ];

    it('is kept per batch', () => {
        expect(lastLectureKey('b1')).not.toBe(lastLectureKey('b2'));
    });

    it('reads what was stored and drops anything malformed', () => {
        const stored = { chapterId: 'c2', moduleId: 'm1', subjectId: 'sub1', name: 'Velocity' };
        expect(readLastLecture(JSON.stringify(stored))).toEqual(stored);
        expect(readLastLecture(JSON.stringify({ chapterId: 'c2' }))).toBeNull();
        expect(readLastLecture('{oops')).toBeNull();
        expect(readLastLecture('"text"')).toBeNull();
        expect(readLastLecture(null)).toBeNull();
    });

    it('is offered only while the user may still write into it, under its current name', () => {
        const last = {
            chapterId: 'c2',
            moduleId: 'old-module',
            subjectId: 'old-subject',
            name: 'Velocity',
        };
        expect(offeredLastLecture(last, modules)).toEqual({
            chapterId: 'c2',
            moduleId: 'm1',
            subjectId: 'sub1',
            name: 'Velocity (renamed)',
        });
        // Deleted, or no longer one of a restricted teacher's own lectures: no shortcut.
        expect(offeredLastLecture({ ...last, chapterId: 'gone' }, modules)).toBeNull();
        expect(offeredLastLecture(last, [])).toBeNull();
        expect(offeredLastLecture(null, modules)).toBeNull();
    });
});
