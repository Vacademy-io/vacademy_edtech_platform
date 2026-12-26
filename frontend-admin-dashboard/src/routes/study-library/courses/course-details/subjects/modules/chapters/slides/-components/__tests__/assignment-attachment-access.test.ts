import { describe, expect, it } from 'vitest';
import {
    LEARNER_ROLE_KEY,
    SLIDE_TYPE_OPTIONS,
    canRoleDownloadInAdmin,
    defaultDownloadFor,
    type SlideDownloadPermissionData,
} from '@/constants/slide-download-permission';
import { isPdfAttachment } from '../assignment-attachment-access';

const teacherCells = (cells: Record<string, boolean>): SlideDownloadPermissionData => ({
    version: 1,
    slideTypes: Object.fromEntries(
        Object.entries(cells).map(([k, v]) => [k, { roles: { TEACHER: v } }])
    ),
});

describe('Assignment PDF switch', () => {
    it('shows as on, and is on, until an admin switches it off', () => {
        expect(defaultDownloadFor('TEACHER', 'ASSIGNMENT_PDF')).toBe(true);
        expect(defaultDownloadFor('ADMIN', 'ASSIGNMENT_PDF')).toBe(true);
        expect(canRoleDownloadInAdmin(null, 'ASSIGNMENT_PDF', ['TEACHER'])).toBe(true);
    });

    it('stays on for a teacher whose PDF slides and Assignment rows are off', () => {
        const saved = teacherCells({ DOCUMENT_PDF: false, ASSIGNMENT: false });
        expect(canRoleDownloadInAdmin(saved, 'ASSIGNMENT_PDF', ['TEACHER'])).toBe(true);
    });

    it('blocks the teacher, not an admin who also teaches, once switched off', () => {
        const saved = teacherCells({ ASSIGNMENT_PDF: false });
        expect(canRoleDownloadInAdmin(saved, 'ASSIGNMENT_PDF', ['TEACHER'])).toBe(false);
        expect(canRoleDownloadInAdmin(saved, 'ASSIGNMENT_PDF', ['TEACHER', 'ADMIN'])).toBe(true);
    });

    it('is not offered for learners, where it would do nothing', () => {
        const row = SLIDE_TYPE_OPTIONS.find((o) => o.key === 'ASSIGNMENT_PDF');
        expect(row?.hiddenFor).toContain(LEARNER_ROLE_KEY);
    });
});

describe('isPdfAttachment', () => {
    it('recognises new attachments and older ones saved as a plain link', () => {
        expect(isPdfAttachment({ href: 'https://cdn.example/f/abc', name: 'Homework 4.pdf' })).toBe(
            true
        );
        expect(isPdfAttachment({ href: 'https://s3.example/x/hw.pdf?sig=1', name: 'hw' })).toBe(
            true
        );
        expect(
            isPdfAttachment({
                href: 'https://cdn.example/f/1',
                name: 'hw',
                mimeType: 'application/pdf',
            })
        ).toBe(true);
    });

    it('leaves other links alone', () => {
        expect(isPdfAttachment({ href: 'https://example.com/lesson', name: 'Read this' })).toBe(
            false
        );
        expect(isPdfAttachment({ href: 'https://cdn.example/f/notes.docx', name: 'Notes' })).toBe(
            false
        );
    });
});
