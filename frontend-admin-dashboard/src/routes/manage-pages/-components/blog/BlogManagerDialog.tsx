import { useRef } from 'react';
import { Dialog, DialogContent, DialogTitle } from '@/components/ui/dialog';
import { useBlogManagerStore } from '../../-stores/blog-manager-store';
import { markTopicUsed } from '../../-services/blog-topics-api';
import { BlogPostsList } from './BlogPostsList';
import { BlogPostEditor } from './BlogPostEditor';
import { BlogTopicsPanel } from './BlogTopicsPanel';

/**
 * The Topics tab (suggested blog topics from the topic researcher) is built but
 * hidden until the feature launches: flip this to show it to everyone. To try
 * it before then, run localStorage.setItem('blogTopicsTab', '1') and reopen.
 */
export const BLOG_TOPICS_TAB_VISIBLE = false;

const topicsTabVisible = () => {
    if (BLOG_TOPICS_TAB_VISIBLE) return true;
    try {
        return window.localStorage.getItem('blogTopicsTab') === '1';
    } catch {
        return false;
    }
};

/**
 * The whole blog workflow — list, write, publish — inside the Website Builder.
 * Mounted by the sites list and by the site editor; opened from the toolbar
 * Blog button, from a Blog section's property panel, or by a deep link
 * (`/manage-pages?blog=<postId>`, what the MCP tools hand out).
 */
export const BlogManagerDialog = () => {
    const { isOpen, postId, view, prefill, open, showList, setView, close } = useBlogManagerStore();
    // Set by the editor; closing the dialog with unsaved changes asks first,
    // the same way the editor's own back button does.
    const dirtyRef = useRef(false);
    const showTopics = topicsTabVisible();

    const requestClose = () => {
        if (dirtyRef.current && !window.confirm('Discard unsaved changes?')) return;
        dirtyRef.current = false;
        close();
    };

    const onCreated = (id: string) => {
        // A draft written from a suggested topic: the topic leaves the suggestions.
        // Someone else taking it first (409) changes nothing for this draft.
        if (prefill?.topicId) markTopicUsed(prefill.topicId, id).catch(() => undefined);
        open(id);
    };

    return (
        <Dialog open={isOpen} onOpenChange={(o) => !o && requestClose()}>
            {/* The base DialogContent is a fixed 400px card; without the width override
                the editor's 340px meta rail lands on top of the title and body. */}
            <DialogContent
                className="flex h-[92vh] w-[96vw] max-w-screen-xl flex-col gap-0 overflow-hidden p-0"
                onInteractOutside={(e) => e.preventDefault()}
                aria-describedby={undefined}
            >
                <DialogTitle className="sr-only">Blog posts</DialogTitle>
                {!postId && showTopics && (
                    <div className="flex gap-1 border-b border-neutral-200 bg-white px-6 pt-3 lg:px-8">
                        {(
                            [
                                { key: 'posts', label: 'Posts' },
                                { key: 'topics', label: 'Topics' },
                            ] as const
                        ).map((t) => (
                            <button
                                key={t.key}
                                type="button"
                                onClick={() => setView(t.key)}
                                className={`-mb-px border-b-2 px-3 pb-2 text-sm font-medium transition ${
                                    view === t.key
                                        ? 'border-primary-500 text-primary-500'
                                        : 'border-transparent text-neutral-500 hover:text-neutral-700'
                                }`}
                            >
                                {t.label}
                            </button>
                        ))}
                    </div>
                )}
                <div className="min-h-0 flex-1 overflow-y-auto bg-neutral-50">
                    {postId ? (
                        <BlogPostEditor
                            key={postId}
                            postId={postId}
                            prefill={prefill}
                            onBack={showList}
                            onCreated={onCreated}
                            onDirtyChange={(d) => {
                                dirtyRef.current = d;
                            }}
                        />
                    ) : showTopics && view === 'topics' ? (
                        <BlogTopicsPanel onOpenPost={(id, p) => open(id, p)} />
                    ) : (
                        <BlogPostsList onOpenPost={open} />
                    )}
                </div>
            </DialogContent>
        </Dialog>
    );
};
