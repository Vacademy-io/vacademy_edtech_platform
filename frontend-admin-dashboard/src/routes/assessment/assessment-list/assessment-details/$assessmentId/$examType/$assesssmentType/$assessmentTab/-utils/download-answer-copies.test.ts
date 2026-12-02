import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { AnswerCopyItem } from '../-services/assessment-details-services';

// zip.js itself runs in the browser; happy-dom's streams cannot drive it, so the
// writer is a recorder and these tests cover what this module decides: which
// copies go in, under what names, the copies list, and what is saved.
const zip: { entries: string[]; texts: Record<string, string>; options: unknown } = {
    entries: [],
    texts: {},
    options: null,
};
vi.mock('@zip.js/zip.js', () => ({
    BlobWriter: class {},
    BlobReader: class {
        constructor(public blob: Blob) {}
    },
    TextReader: class {
        constructor(public text: string) {}
    },
    ZipWriter: class {
        constructor(_writer: unknown, options: unknown) {
            zip.options = options;
        }
        async add(name: string, reader: { text?: string }) {
            zip.entries.push(name);
            if (reader?.text !== undefined) zip.texts[name] = reader.text;
        }
        async close() {
            return new Blob(['zip']);
        }
    },
}));

const saved: { blob: Blob | null; name: string | null } = { blob: null, name: null };
vi.mock('file-saver', () => ({
    saveAs: (blob: Blob, name: string) => {
        saved.blob = blob;
        saved.name = name;
    },
}));

vi.mock('@/services/upload_file', () => ({
    // getPublicUrl swallows errors and returns '' — 'missing' stands for that.
    getPublicUrl: vi.fn(async (id: string) =>
        id === 'missing' ? '' : `https://cdn.test/files/${id}`
    ),
}));

import {
    buildCopiesListCsv,
    extensionFor,
    planAnswerCopies,
    zipAnswerCopies,
} from './download-answer-copies';

const item = (
    id: string,
    name: string | null,
    original: string | null,
    checked: string | null,
    username: string | null = null
): AnswerCopyItem => ({
    attempt_id: id,
    student_name: name,
    username,
    email: `${id}@x.in`,
    original_file_id: original,
    checked_file_id: checked,
});

describe('planAnswerCopies', () => {
    const items = [
        item('a1', 'Asha Verma', 'o1', 'c1', 'asha12'),
        item('a2', 'Ravi', 'o2', null),
        item('a3', 'Online Only', null, null),
    ];

    it('both: one entry per existing copy, suffixed, student first', () => {
        const { entries, withoutCopy } = planAnswerCopies(items, 'both');
        expect(entries.map((e) => e.base)).toEqual([
            'Asha Verma - asha12 - original',
            'Asha Verma - asha12 - checked',
            'Ravi - original',
        ]);
        expect(withoutCopy.map((i) => i.attempt_id)).toEqual(['a3']);
    });

    it('checked only: a submission without a checked copy counts as without copy', () => {
        const { entries, withoutCopy } = planAnswerCopies(items, 'checked');
        expect(entries.map((e) => [e.fileId, e.base])).toEqual([['c1', 'Asha Verma - asha12']]);
        expect(withoutCopy.map((i) => i.attempt_id)).toEqual(['a2', 'a3']);
    });

    it('keeps names file-system safe and falls back to Student', () => {
        const { entries } = planAnswerCopies(
            [item('x', 'A/B: C?', 'o', null), item('y', null, 'p', null)],
            'original'
        );
        expect(entries.map((e) => e.base)).toEqual(['A B C', 'Student']);
    });
});

describe('extensionFor', () => {
    it('uses the content type, then the URL, then pdf', () => {
        expect(extensionFor('image/jpeg', 'https://cdn.test/f')).toBe('jpg');
        expect(extensionFor('application/pdf; charset=binary', 'https://cdn.test/f.png')).toBe(
            'pdf'
        );
        expect(extensionFor('application/octet-stream', 'https://cdn.test/a/scan.PNG?sig=1')).toBe(
            'png'
        );
        expect(extensionFor(null, 'https://cdn.test/no-ext')).toBe('pdf');
    });
});

describe('buildCopiesListCsv', () => {
    it('lists every submission with its file, or why it is missing', () => {
        const csv = buildCopiesListCsv(
            [item('a1', 'Asha, V', 'o1', 'c1'), item('a2', 'Ravi', 'o2', null)],
            'both',
            new Map([['a1:original', 'Asha, V - original.pdf']]),
            new Set(['a1:checked'])
        );
        expect(csv.startsWith('﻿')).toBe(true);
        expect(csv.slice(1).split('\r\n')).toEqual([
            'Name,Username,Email,Original copy,Checked copy',
            '"Asha, V",,a1@x.in,"Asha, V - original.pdf",Could not download',
            'Ravi,,a2@x.in,Not uploaded,Not uploaded',
        ]);
    });
});

describe('zipAnswerCopies', () => {
    beforeEach(() => {
        zip.entries = [];
        zip.texts = {};
        zip.options = null;
        saved.blob = null;
        saved.name = null;
        vi.spyOn(console, 'warn').mockImplementation(() => undefined);
        vi.stubGlobal(
            'fetch',
            vi.fn(async (url: string) => ({
                ok: !url.endsWith('/broken'),
                status: url.endsWith('/broken') ? 403 : 200,
                headers: { get: () => (url.endsWith('/img') ? 'image/jpeg' : 'application/pdf') },
                blob: async () => new Blob([`bytes ${url}`]),
            }))
        );
    });

    it('zips the planned copies with a copies list and saves one file', async () => {
        const items = [item('a1', 'Asha', 'o1', 'img'), item('a2', 'Ravi', null, null)];
        const { entries } = planAnswerCopies(items, 'both');
        const progress: number[] = [];

        const result = await zipAnswerCopies(items, 'both', entries, 'answer-copies.zip', (d) =>
            progress.push(d)
        );

        expect(result).toEqual({ added: 2, failed: 0 });
        expect(zip.entries.sort()).toEqual([
            'Asha - checked.jpg',
            'Asha - original.pdf',
            'copies-list.csv',
        ]);
        expect(zip.texts['copies-list.csv']).toContain('Ravi,,a2@x.in,Not uploaded,Not uploaded');
        expect(saved.name).toBe('answer-copies.zip');
        expect(progress.sort()).toEqual([1, 2]);
        expect(zip.options).toEqual({ level: 0, useWebWorkers: false });
    });

    it('leaves out copies that cannot be fetched, and never repeats a name', async () => {
        const items = [
            item('a1', 'Asha', 'o1', null),
            item('a2', 'Asha', 'o2', null),
            item('a3', 'Ravi', 'broken', null),
            item('a4', 'Meera', 'missing', null),
        ];
        const { entries } = planAnswerCopies(items, 'original');

        const result = await zipAnswerCopies(items, 'original', entries, 'x.zip', () => undefined);

        expect(result).toEqual({ added: 2, failed: 2 });
        expect(zip.entries.sort()).toEqual(['Asha (2).pdf', 'Asha.pdf', 'copies-list.csv']);
        expect(zip.texts['copies-list.csv']).toContain('Ravi,,a3@x.in,Could not download');
    });

    it('saves nothing when no copy could be fetched', async () => {
        const items = [item('a1', 'Ravi', 'broken', null)];
        const { entries } = planAnswerCopies(items, 'original');

        const result = await zipAnswerCopies(items, 'original', entries, 'x.zip', () => undefined);

        expect(result).toEqual({ added: 0, failed: 1 });
        expect(saved.blob).toBeNull();
    });
});
