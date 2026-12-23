import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn() } }));

import { toast } from 'sonner';
import { createAutosaveFailureNotice } from '../autosave-failure-notice';

const REFUSED = 'You can edit only the slides of your own batches.';

beforeEach(() => {
    vi.mocked(toast.error).mockClear();
});

describe('autosave failure notice', () => {
    it('shows the sentence once, however often the autosave fails again', () => {
        const notice = createAutosaveFailureNotice();
        notice.failed('slide-1', REFUSED);
        notice.failed('slide-1', REFUSED);
        notice.failed('slide-1', REFUSED);
        expect(toast.error).toHaveBeenCalledTimes(1);
        expect(toast.error).toHaveBeenCalledWith(REFUSED);
    });

    it('shows a failure again after a save of the slide went through', () => {
        const notice = createAutosaveFailureNotice();
        notice.failed('slide-1', REFUSED);
        notice.saved('slide-1');
        notice.failed('slide-1', REFUSED);
        expect(toast.error).toHaveBeenCalledTimes(2);
    });

    it('shows a different sentence for the same slide', () => {
        const notice = createAutosaveFailureNotice();
        notice.failed('slide-1', 'Failed to auto-save changes');
        notice.failed('slide-1', REFUSED);
        notice.failed('slide-1', REFUSED);
        expect(vi.mocked(toast.error).mock.calls).toEqual([
            ['Failed to auto-save changes'],
            [REFUSED],
        ]);
    });

    it('keeps slides apart', () => {
        const notice = createAutosaveFailureNotice();
        notice.failed('slide-1', REFUSED);
        notice.failed('slide-2', REFUSED);
        notice.saved('slide-2');
        notice.failed('slide-1', REFUSED);
        expect(toast.error).toHaveBeenCalledTimes(2);
    });
});
