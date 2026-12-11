import { describe, expect, it } from 'vitest';
import { editChapterBatchIds } from './edit-chapter-batch-ids';

describe('editChapterBatchIds', () => {
    it('keeps the batch the chapter is in, not the batch the page resolved', () => {
        expect(editChapterBatchIds(['own-batch'], 'other-batch')).toEqual(['own-batch']);
    });
    it('keeps every batch of a shared chapter, once each', () => {
        expect(editChapterBatchIds(['a', 'b', 'a'], 'b')).toEqual(['a', 'b']);
    });
    it('uses the open batch only when the chapter batches are unknown', () => {
        expect(editChapterBatchIds([], 'open')).toEqual(['open']);
        expect(editChapterBatchIds(undefined, 'open')).toEqual(['open']);
        expect(editChapterBatchIds(undefined, '')).toEqual([]);
    });
});
