import { useEffect, useRef } from 'react';
import { renderHtmlSection } from '../../-utils/catalogue-html';
import { mountCardSearch, type SearchablePage } from '../../-utils/card-search';

/**
 * Renders an htmlBlock (custom HTML/CSS section) inside a shadow root via the
 * shared catalogue-html safety layer: DOMPurify-sanitized markup, scrubbed
 * scoped CSS, and a contained host so the section can style itself freely
 * with theme CSS variables without being able to touch the rest of the page.
 *
 * A block may ask for a search box over its cards (see card-search.ts); the
 * input is created here, after sanitizing, never taken from the markup.
 */
export const HtmlBlockSection = ({
    html,
    css,
    sitePages,
}: {
    html?: string;
    css?: string;
    sitePages?: SearchablePage[];
}) => {
    const hostRef = useRef<HTMLDivElement>(null);

    useEffect(() => {
        const host = hostRef.current;
        if (!host) return;
        renderHtmlSection(host, html || '', css || '');
        return mountCardSearch(host, sitePages || []);
    }, [html, css, sitePages]);

    return <div ref={hostRef} className="catalogue-html-section" />;
};

export default HtmlBlockSection;
