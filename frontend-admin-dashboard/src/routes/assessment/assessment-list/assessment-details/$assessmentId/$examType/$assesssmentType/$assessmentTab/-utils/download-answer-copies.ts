import { BlobReader, BlobWriter, TextReader, ZipWriter } from '@zip.js/zip.js';
import i18next from 'i18next';
import { toast } from 'sonner';
import { getPublicUrl } from '@/services/upload_file';
import { saveBlob } from '@/lib/save-blob';
import type { AnswerCopyItem } from '../-services/assessment-details-services';

/** Which copies go in the zip. */
export type AnswerCopyChoice = 'original' | 'checked' | 'both';

type CopyKind = 'original' | 'checked';

export interface AnswerCopyEntry {
    item: AnswerCopyItem;
    kind: CopyKind;
    fileId: string;
    /** File name without extension; the extension comes from the fetched file. */
    base: string;
}

/** Copies fetched at once. Small on purpose: these are multi-MB scans. */
const PARALLEL = 3;

const NS = 'assessmentSubmissionsTab';

const safePart = (value: string) =>
    value
        .replace(/[\\/:*?"<>|]+/g, ' ')
        .replace(/\s+/g, ' ')
        .trim()
        .slice(0, 80);

const kindsFor = (choice: AnswerCopyChoice): CopyKind[] =>
    choice === 'both' ? ['original', 'checked'] : [choice];

const fileIdOf = (item: AnswerCopyItem, kind: CopyKind) =>
    kind === 'original' ? item.original_file_id : item.checked_file_id;

/**
 * The files to fetch, in the tab's order, and the submissions that have none of the
 * chosen copies. Names put the student first so the zip sorts by student:
 * "Asha Verma - asha12 - original".
 */
export const planAnswerCopies = (items: AnswerCopyItem[], choice: AnswerCopyChoice) => {
    const entries: AnswerCopyEntry[] = [];
    const withoutCopy: AnswerCopyItem[] = [];
    for (const item of items) {
        let found = false;
        for (const kind of kindsFor(choice)) {
            const fileId = fileIdOf(item, kind);
            if (!fileId) continue;
            found = true;
            const who = safePart(item.student_name || '') || 'Student';
            const handle = safePart(item.username || '');
            entries.push({
                item,
                kind,
                fileId,
                base: [who, handle, choice === 'both' ? kind : ''].filter(Boolean).join(' - '),
            });
        }
        if (!found) withoutCopy.push(item);
    }
    return { entries, withoutCopy };
};

const EXT_BY_TYPE: Record<string, string> = {
    'application/pdf': 'pdf',
    'image/jpeg': 'jpg',
    'image/jpg': 'jpg',
    'image/png': 'png',
    'image/webp': 'webp',
    'image/heic': 'heic',
};

/** The extension from the response type, else from the URL path, else pdf. */
export const extensionFor = (contentType: string | null, url: string) => {
    const type = (contentType || '').split(';')[0]!.trim().toLowerCase();
    if (EXT_BY_TYPE[type]) return EXT_BY_TYPE[type]!;
    try {
        const match = /\.([a-z0-9]{2,5})$/i.exec(new URL(url).pathname);
        if (match) return match[1]!.toLowerCase();
    } catch {
        // not a parseable URL: fall through
    }
    return 'pdf';
};

const csvCell = (value: string) =>
    /[",\r\n]/.test(value) ? `"${value.replace(/"/g, '""')}"` : value;

/** copies-list.csv: who is in the zip under which file, and who is not (and why). */
export const buildCopiesListCsv = (
    items: AnswerCopyItem[],
    choice: AnswerCopyChoice,
    fileNames: Map<string, string>,
    failed: Set<string>
) => {
    const kinds = kindsFor(choice);
    const header = [
        'Name',
        'Username',
        'Email',
        ...kinds.map((k) => (k === 'original' ? 'Original copy' : 'Checked copy')),
    ];
    const rows = items.map((item) => [
        item.student_name || '',
        item.username || '',
        item.email || '',
        ...kinds.map((kind) => {
            const key = `${item.attempt_id}:${kind}`;
            if (fileNames.has(key)) return fileNames.get(key)!;
            if (failed.has(key)) return 'Could not download';
            return 'Not uploaded';
        }),
    ]);
    // BOM so Excel reads names in Hindi / Arabic correctly.
    return '﻿' + [header, ...rows].map((r) => r.map(csvCell).join(',')).join('\r\n');
};

export interface AnswerCopiesZipResult {
    added: number;
    failed: number;
}

/**
 * Fetch every planned copy (public URL, the same one "Open" uses on the submission
 * page) and zip them in the browser, with copies-list.csv. A copy that cannot be
 * fetched is left out and counted, never fails the rest. Nothing is zipped on the server.
 */
export const zipAnswerCopies = async (
    items: AnswerCopyItem[],
    choice: AnswerCopyChoice,
    entries: AnswerCopyEntry[],
    zipName: string,
    onProgress: (done: number, total: number) => void
): Promise<AnswerCopiesZipResult> => {
    // Stored, not deflated: scans are already compressed, and no worker is needed to store bytes.
    const writer = new ZipWriter(new BlobWriter('application/zip'), {
        level: 0,
        useWebWorkers: false,
    });
    const taken = new Set<string>(['copies-list.csv']);
    const fileNames = new Map<string, string>();
    const failed = new Set<string>();
    let done = 0;
    let next = 0;

    const work = async () => {
        while (next < entries.length) {
            const entry = entries[next++]!;
            const key = `${entry.item.attempt_id}:${entry.kind}`;
            try {
                const url = await getPublicUrl(entry.fileId);
                if (!url) throw new Error('no url');
                const response = await fetch(url);
                if (!response.ok) throw new Error(`HTTP ${response.status}`);
                const blob = await response.blob();
                const ext = extensionFor(response.headers.get('content-type') || blob.type, url);
                // Pick the name with no await in between, so parallel workers can't take the same one.
                let name = `${entry.base}.${ext}`;
                for (let n = 2; taken.has(name.toLowerCase()); n++)
                    name = `${entry.base} (${n}).${ext}`;
                taken.add(name.toLowerCase());
                await writer.add(name, new BlobReader(blob));
                fileNames.set(key, name);
            } catch (e) {
                failed.add(key);
                console.warn('[answer-copies] left out', entry.item.attempt_id, entry.kind, e);
            }
            onProgress(++done, entries.length);
        }
    };
    await Promise.all(Array.from({ length: Math.min(PARALLEL, entries.length) }, work));

    const added = fileNames.size;
    if (added > 0) {
        await writer.add(
            'copies-list.csv',
            new TextReader(buildCopiesListCsv(items, choice, fileNames, failed))
        );
    }
    const zip = await writer.close();
    // Browser download on the web; share sheet in the native apps (a WebView can't download).
    if (added > 0) await saveBlob(zip, zipName);
    return { added, failed: entries.length - added };
};

// Module scope, so the download keeps going when the admin closes the dialog or moves
// to another page, and a second click can't start a parallel run.
let running = false;

export const isAnswerCopiesDownloadRunning = () => running;

/**
 * Zip the chosen copies with one in-place progress toast. Returns false when nothing
 * was started (already running, or no copies to download).
 */
export const runAnswerCopiesDownload = async ({
    items,
    choice,
    zipName,
}: {
    items: AnswerCopyItem[];
    choice: AnswerCopyChoice;
    zipName: string;
}): Promise<boolean> => {
    const t = (key: string, options?: Record<string, unknown>) =>
        i18next.t(`${NS}:answerCopies.${key}`, options);
    if (running) {
        toast.info(t('toasts.alreadyRunning'));
        return false;
    }
    const { entries, withoutCopy } = planAnswerCopies(items, choice);
    if (entries.length === 0) {
        toast.info(t('toasts.noneFound', { count: items.length }));
        return false;
    }

    running = true;
    const toastId = toast.loading(t('toasts.progress', { done: 0, total: entries.length }));
    try {
        const result = await zipAnswerCopies(items, choice, entries, zipName, (done, total) =>
            toast.loading(t('toasts.progress', { done, total }), { id: toastId })
        );
        if (result.added === 0) {
            toast.error(t('toasts.allFailed'), { id: toastId });
            return true;
        }
        const notes = [
            withoutCopy.length > 0 ? t('toasts.withoutCopy', { count: withoutCopy.length }) : '',
            result.failed > 0 ? t('toasts.someFailed', { count: result.failed }) : '',
        ].filter(Boolean);
        toast.success(t('toasts.done', { count: result.added }), {
            id: toastId,
            description: notes.length ? notes.join(' ') : undefined,
            duration: notes.length ? 10000 : 5000,
        });
    } catch (e) {
        console.error('[answer-copies] zip failed', e);
        toast.error(t('toasts.zipFailed'), { id: toastId });
    } finally {
        running = false;
    }
    return true;
};
