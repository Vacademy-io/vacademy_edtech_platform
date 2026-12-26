import { useEffect, useRef } from 'react';
import type { Slide } from '../../-hooks/use-slides';
import { useContentStore } from '../../-stores/chapter-sidebar-store';

/** Draft JSON of a JSON-backed document slide: the draft column, else the live copy. */
export function storedActivityJson(slide: Slide | null | undefined): string {
    return slide?.document_slide?.data || slide?.document_slide?.published_data || '';
}

const sameText = (json: string) => json;

/** How many versions have been restored into each slide since the page loaded. */
const restores = new Map<string, number>();
const restoreCount = (slideId: string) => restores.get(slideId) ?? 0;

/**
 * A version from the slide's history has just been restored on the server. The editor that
 * is open for the slide must not put its own edits back over it: it is about to be rebuilt
 * from the restored version. Call this before the slide list is read again.
 */
export function noteVersionRestore(slideId: string) {
    restores.set(slideId, restoreCount(slideId) + 1);
}

/**
 * Keeps the editor's latest JSON in `activeItem.document_slide.data`, which the slide
 * header's Save Draft and Publish send to the server (same contract as the Discussion
 * editor). A refetch that replaces activeItem with a value this editor wrote or started
 * from gets the local edits put back; any other value is left alone. After a version
 * restore (noteVersionRestore) this editor writes nothing more, whatever the restored value
 * is: it may be one this editor held earlier, and the restore remounts the editor with it.
 *
 * `editKey` is for a kind whose JSON the server rewrites on save: two values with the same
 * key are the same edit, so the server's copy is still recognised as this editor's own.
 * Pass a function that does not change between renders.
 */
export function useSyncActivityDraft(
    slideId: string,
    json: string,
    userEdited: boolean,
    initial: string,
    editKey: (json: string) => string = sameText
) {
    const storeActive = useContentStore((s) => s.activeItem);
    const setActiveItem = useContentStore((s) => s.setActiveItem);
    const ownValues = useRef<Set<string>>(new Set([editKey(initial)]));
    const restoresAtMount = useRef(restoreCount(slideId));

    useEffect(() => {
        if (!userEdited) return;
        if (restoreCount(slideId) !== restoresAtMount.current) return;
        if (!storeActive || storeActive.id !== slideId || !storeActive.document_slide) return;
        const current = storeActive.document_slide.data ?? '';
        const key = editKey(json);
        if (current === json || editKey(current) === key) return;
        if (!ownValues.current.has(editKey(current)) && current !== '') return;
        ownValues.current.add(key);
        setActiveItem({
            ...storeActive,
            document_slide: { ...storeActive.document_slide, data: json },
        });
    }, [json, userEdited, slideId, storeActive, setActiveItem, editKey]);
}
