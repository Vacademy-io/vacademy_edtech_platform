import { describe, expect, it } from 'vitest';

import { createCourseErrorMessage } from './create-course-error';

const fallback = 'Failed to create Course';

describe('createCourseErrorMessage', () => {
    it("shows the server's reason for a conflict", () => {
        const error = {
            response: { status: 409, data: { ex: 'A course named "X" already exists.' } },
        };

        expect(createCourseErrorMessage(error, fallback)).toBe(
            'A course named "X" already exists.'
        );
    });

    it('keeps the generic message for other failures', () => {
        const serverError = {
            response: { status: 511, data: { ex: 'could not execute statement' } },
        };

        expect(createCourseErrorMessage(serverError, fallback)).toBe(fallback);
        expect(createCourseErrorMessage(new Error('Network Error'), fallback)).toBe(fallback);
        expect(createCourseErrorMessage(null, fallback)).toBe(fallback);
    });

    it('keeps the generic message when a conflict has no reason', () => {
        expect(createCourseErrorMessage({ response: { status: 409, data: {} } }, fallback)).toBe(
            fallback
        );
    });
});
