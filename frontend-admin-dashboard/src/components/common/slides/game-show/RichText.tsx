/**
 * Question / option rich text on the stage: sanitised HTML whose sizes and colours follow
 * the stage (see .gs-rich in game-show.css).
 */
import { useMemo } from 'react';
import { sanitizeContentHtml } from '@/lib/sanitize-content-html';

export function RichText({ html, className }: { html: string; className?: string }) {
    const clean = useMemo(() => sanitizeContentHtml(html || ''), [html]);
    return (
        <div
            className={['gs-rich', className ?? ''].filter(Boolean).join(' ')}
            dangerouslySetInnerHTML={{ __html: clean }}
        />
    );
}
