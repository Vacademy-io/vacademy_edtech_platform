import { describe, expect, it } from 'vitest';
import type { MetaTemplateComponent, MetaWhatsAppTemplate } from '@/types/message-template-types';
import { bodyTokens, guessField, isUsableTemplate } from './notification-template';

const template = (
    components: MetaTemplateComponent[],
    status: MetaWhatsAppTemplate['status'] = 'APPROVED'
): MetaWhatsAppTemplate => ({
    id: '1',
    name: 'lead_alert',
    language: 'en',
    status,
    category: 'UTILITY',
    components,
    createdAt: '',
    updatedAt: '',
});

describe('pool notification templates', () => {
    it('lists each body blank once, in order', () => {
        const t = template([{ type: 'BODY', text: 'Hi {{2}}, {{ 1 }} from {{2}}' }]);
        expect(bodyTokens(t)).toEqual(['2', '1']);
        expect(bodyTokens(undefined)).toEqual([]);
    });

    it('refuses templates that need more than body text', () => {
        const body: MetaTemplateComponent = { type: 'BODY', text: 'Hi {{1}}' };
        expect(isUsableTemplate(template([body]))).toBe(true);
        expect(isUsableTemplate(template([body], 'PENDING'))).toBe(false);
        expect(isUsableTemplate(template([body, { type: 'HEADER', format: 'IMAGE' }]))).toBe(false);
        expect(
            isUsableTemplate(template([body, { type: 'HEADER', format: 'TEXT', text: '{{1}}' }]))
        ).toBe(false);
        const link = (url: string): MetaTemplateComponent => ({
            type: 'BUTTONS',
            buttons: [{ type: 'URL', text: 'Open', url }],
        });
        expect(isUsableTemplate(template([body, link('https://x.com/{{1}}')]))).toBe(false);
        expect(isUsableTemplate(template([body, link('https://x.com')]))).toBe(true);
    });

    it('guesses named blanks only', () => {
        expect(guessField('Lead_Name')).toBe('lead_name');
        expect(guessField('counselor_name')).toBe('counsellor_name');
        expect(guessField('1')).toBeUndefined();
    });
});
