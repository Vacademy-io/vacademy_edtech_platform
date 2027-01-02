import { useRef } from 'react';
import { X } from '@phosphor-icons/react';
import { Dialog, DialogClose, DialogContent, DialogTitle } from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
import { useBlogManagerStore } from '../../-stores/blog-manager-store';
import { BlogPostsList } from './BlogPostsList';
import { BlogPostEditor } from './BlogPostEditor';

/**
 * The whole blog workflow — list, write, publish — inside the Website Builder.
 * Mounted by the sites list and by the site editor; opened from the toolbar
 * Blog button, from a Blog section's property panel, or by a deep link
 * (`/manage-pages?blog=<postId>`, what the MCP tools hand out).
 */
export const BlogManagerDialog = () => {
    const { isOpen, postId, open, showList, close } = useBlogManagerStore();
    // Set by the editor; closing the dialog with unsaved changes asks first,
    // the same way the editor's own back button does.
    const dirtyRef = useRef(false);

    const requestClose = () => {
        if (dirtyRef.current && !window.confirm('Discard unsaved changes?')) return;
        dirtyRef.current = false;
        close();
    };

    return (
        <Dialog open={isOpen} onOpenChange={(o) => !o && requestClose()}>
            {/* The base DialogContent is a fixed 400px card; without the width override
                the editor's 340px meta rail lands on top of the title and body. */}
            {/* dialog-no-close-icon: the base close button has no z-index, so the post
                editor's sticky top bar (z-20) painted over it and there was no way to close.
                This one sits above that bar; it goes through onOpenChange, so unsaved
                changes still ask first. */}
            <DialogContent
                className="dialog-no-close-icon flex h-[92vh] w-[96vw] max-w-screen-xl flex-col gap-0 overflow-hidden p-0" // design-lint-ignore: viewport-sized workspace dialog
                onInteractOutside={(e) => e.preventDefault()}
                aria-describedby={undefined}
            >
                <DialogTitle className="sr-only">Blog posts</DialogTitle>
                <DialogClose asChild>
                    <MyButton
                        type="button"
                        buttonType="text"
                        layoutVariant="icon"
                        scale="medium"
                        aria-label="Close"
                        title="Close"
                        className="absolute end-2 top-2 z-30 !text-neutral-500 hover:!text-neutral-900"
                    >
                        <X className="size-5" />
                    </MyButton>
                </DialogClose>
                <div className="min-h-0 flex-1 overflow-y-auto bg-neutral-50">
                    {postId ? (
                        <BlogPostEditor
                            key={postId}
                            postId={postId}
                            onBack={showList}
                            onCreated={(id) => open(id)}
                            onDirtyChange={(d) => {
                                dirtyRef.current = d;
                            }}
                        />
                    ) : (
                        <BlogPostsList onOpenPost={open} />
                    )}
                </div>
            </DialogContent>
        </Dialog>
    );
};
