import { useEffect, useMemo, useRef } from 'react';
import { useQuery } from '@tanstack/react-query';
import { renderHtmlSection } from '../../-utils/catalogue-html';
import { mountCardSearch, type SearchablePage } from '../../-utils/card-search';
import {
    applyLiveCourseNames,
    courseNameMap,
    hasCourseNameHooks,
    type CourseNameRow,
} from '../../-utils/live-course-names';
import {
    catalogueCourseRowsKey,
    fetchCatalogueCourseRows,
} from '../../-services/catalogue-course-rows-service';

/**
 * Renders an htmlBlock (custom HTML/CSS section) inside a shadow root via the
 * shared catalogue-html safety layer: DOMPurify-sanitized markup, scrubbed
 * scoped CSS, and a contained host so the section can style itself freely
 * with theme CSS variables without being able to touch the rest of the page.
 *
 * A block may ask for a search box over its cards (see card-search.ts); the
 * input is created here, after sanitizing, never taken from the markup.
 *
 * Course names it marks (see live-course-names.ts) show the course's current
 * name, read from the site's course list — the same request as the header
 * search, made only when the block marks a name.
 */
export const HtmlBlockSection = ({
    html,
    css,
    sitePages,
    instituteId,
}: {
    html?: string;
    css?: string;
    sitePages?: SearchablePage[];
    instituteId?: string;
}) => {
    const hostRef = useRef<HTMLDivElement>(null);

    const wantsNames = !!instituteId && hasCourseNameHooks(html);
    const courseRows = useQuery({
        queryKey: catalogueCourseRowsKey(instituteId),
        queryFn: () => fetchCatalogueCourseRows<CourseNameRow>(instituteId!),
        enabled: wantsNames,
        staleTime: 5 * 60_000,
        retry: 1,
    });
    const names = useMemo(
        () => (wantsNames && courseRows.data ? courseNameMap(courseRows.data) : null),
        [wantsNames, courseRows.data]
    );
    // Read by the search at search time, so names that load later still count.
    const namesRef = useRef(names);
    namesRef.current = names;

    useEffect(() => {
        const host = hostRef.current;
        if (!host) return;
        renderHtmlSection(host, html || '', css || '');
        return mountCardSearch(host, sitePages || [], (card) =>
            applyLiveCourseNames(card, namesRef.current)
        );
    }, [html, css, sitePages]);

    useEffect(() => {
        const root = hostRef.current?.shadowRoot;
        if (root && names) applyLiveCourseNames(root, names);
    }, [names, html, css, sitePages]);

    return <div ref={hostRef} className="catalogue-html-section" />;
};

export default HtmlBlockSection;
