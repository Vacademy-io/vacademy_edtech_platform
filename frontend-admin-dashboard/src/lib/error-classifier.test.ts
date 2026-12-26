import { afterEach, describe, expect, it, vi } from 'vitest';
import { classifyError } from './error-classifier';

const typeError = (message: string) => new TypeError(message);

describe('classifyError', () => {
    afterEach(() => {
        vi.restoreAllMocks();
    });

    it.each([
        ['Chrome/Edge', typeError('Failed to fetch')],
        ['Firefox', typeError('NetworkError when attempting to fetch resource.')],
        ['Safari', typeError('Load failed')],
        ['axios', new Error('Network Error')],
        ['axios timeout', new Error('timeout of 10000ms exceeded')],
    ])('treats a %s connection failure as network', (_, error) => {
        expect(classifyError(error)).toBe('network');
    });

    it.each([
        "Cannot read properties of undefined (reading 'refetch')",
        'query.prefetchQuery is not a function',
        "Failed to execute 'fetch' on 'Window': Invalid name",
    ])('keeps a crash in our own code as runtime: %s', (message) => {
        expect(classifyError(typeError(message))).toBe('runtime');
    });

    it('still sends a failed lazy chunk to the reload path', () => {
        expect(
            classifyError(typeError('Failed to fetch dynamically imported module: /assets/x.js'))
        ).toBe('chunk');
    });

    it('reports offline first when the browser has no connection', () => {
        vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false);
        expect(classifyError(typeError('Failed to fetch'))).toBe('offline');
    });
});
