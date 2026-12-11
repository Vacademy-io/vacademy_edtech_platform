/**
 * The batches to send when a chapter is edited without the batch picker.
 *
 * The server treats this list as the chapter's full set of batches in the course and takes it out of
 * every batch not listed, so a rename must send the batches the chapter is already in. The open batch
 * is only a fallback for when those are unknown.
 */
export const editChapterBatchIds = (
    currentBatchIds: string[] | null | undefined,
    openBatchId: string | null | undefined
): string[] => {
    const current = [...new Set((currentBatchIds ?? []).filter(Boolean))];
    if (current.length > 0) return current;
    return openBatchId ? [openBatchId] : [];
};
