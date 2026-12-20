import { describe, expect, it } from 'vitest';
import {
    canRoleDownloadInAdmin,
    type SlideDownloadPermissionData,
} from '@/constants/slide-download-permission';
import { attachmentActionFor } from '../assignment-attachment-access';

const PDF = { href: 'https://cdn.example/f/abc', name: 'Homework 4.pdf', isAttachment: true };
const DOCX = { href: 'https://cdn.example/f/abc.docx', name: 'Notes', isAttachment: true };
const SITE = { href: 'https://example.com/lesson', name: 'Read this', isAttachment: false };

const roleWith = (cells: Record<string, boolean>, roles = ['TEACHER']) => {
    const data: SlideDownloadPermissionData = {
        version: 1,
        slideTypes: Object.fromEntries(
            Object.entries(cells).map(([k, v]) => [k, { roles: { TEACHER: v } }])
        ),
    };
    return (typeKey: string) => canRoleDownloadInAdmin(data, typeKey, roles);
};

describe('attachmentActionFor', () => {
    it('opens every link when nothing is configured', () => {
        const open = roleWith({});
        for (const link of [PDF, DOCX, SITE]) expect(attachmentActionFor(link, open)).toBe('allow');
    });

    it('shows a PDF in the app when PDF downloads are off, even if Assignment is on', () => {
        const teacher = roleWith({ DOCUMENT_PDF: false, ASSIGNMENT: true });
        expect(attachmentActionFor(PDF, teacher)).toBe('preview');
        expect(attachmentActionFor(DOCX, teacher)).toBe('allow');
    });

    it('holds back every file when Assignment downloads are off', () => {
        const teacher = roleWith({ ASSIGNMENT: false });
        expect(attachmentActionFor(PDF, teacher)).toBe('preview');
        expect(attachmentActionFor(DOCX, teacher)).toBe('block');
    });

    it('recognises an older attachment saved as a plain link', () => {
        const teacher = roleWith({ DOCUMENT_PDF: false });
        const legacy = {
            href: 'https://s3.example/x/hw.pdf?sig=1',
            name: 'hw',
            isAttachment: false,
        };
        expect(attachmentActionFor(legacy, teacher)).toBe('preview');
    });

    it('never touches ordinary links or an admin who also teaches', () => {
        const off = { DOCUMENT_PDF: false, ASSIGNMENT: false };
        expect(attachmentActionFor(SITE, roleWith(off))).toBe('allow');
        expect(attachmentActionFor(PDF, roleWith(off, ['TEACHER', 'ADMIN']))).toBe('allow');
    });
});
