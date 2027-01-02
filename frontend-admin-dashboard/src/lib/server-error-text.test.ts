import { describe, expect, it } from 'vitest';

import { serverErrorText } from './server-error-text';

const failed = (status: number, data?: unknown) =>
    Object.assign(new Error(`Request failed with status code ${status}`), {
        response: { status, data },
    });

describe('serverErrorText', () => {
    it('gives the sentence the server put in ex', () => {
        expect(
            serverErrorText(
                failed(403, {
                    url: '/admin-core-service/institute/v1/add-user',
                    ex: 'Only staff of this institute can invite people.',
                    responseCode: '403 FORBIDDEN',
                    date: '2026-01-01T00:00:00.000+00:00',
                })
            )
        ).toBe('Only staff of this institute can invite people.');
    });

    it('prefers ex when the answer carries both', () => {
        expect(serverErrorText(failed(403, { ex: 'From ex.', message: 'From message.' }))).toBe(
            'From ex.'
        );
    });

    it('reads message when ex is missing, null or blank', () => {
        expect(serverErrorText(failed(403, { message: 'Not allowed here.' }))).toBe(
            'Not allowed here.'
        );
        expect(serverErrorText(failed(403, { ex: null, message: 'Not allowed here.' }))).toBe(
            'Not allowed here.'
        );
        expect(serverErrorText(failed(403, { ex: '   ', message: 'Not allowed here.' }))).toBe(
            'Not allowed here.'
        );
    });

    it('gives nothing when the answer has no sentence', () => {
        // A status code is not a sentence for a person, so it is never the text.
        expect(serverErrorText(failed(403, { ex: null, responseCode: '403 FORBIDDEN' }))).toBe(
            undefined
        );
        expect(serverErrorText(failed(403, {}))).toBe(undefined);
        expect(serverErrorText(failed(403))).toBe(undefined);
        expect(serverErrorText(failed(502, '<html>Bad gateway</html>'))).toBe(undefined);
        expect(serverErrorText(failed(403, { ex: { reason: 'x' }, message: 403 }))).toBe(undefined);
    });

    it('gives nothing for a failure that never reached the server', () => {
        expect(serverErrorText(new Error('Network Error'))).toBe(undefined);
        expect(serverErrorText(undefined)).toBe(undefined);
        expect(serverErrorText(null)).toBe(undefined);
        expect(serverErrorText('timeout')).toBe(undefined);
    });
});
