import { useEffect, useMemo, useRef } from 'react';
import { useQuery } from '@tanstack/react-query';
import { renderHtmlSection } from '../../-utils/catalogue-html';
import { mountCardSearch, type SearchablePage } from '../../-utils/card-search';
import {
    applyLiveCourseImages,
    applyLiveCourseNames,
    courseImageMap,
    courseNameMap,
    hasCourseImageHooks,
    hasCourseNameHooks,
    type CourseNameRow,
} from '../../-utils/live-course-names';
import { getPublicUrlWithoutLogin } from '@/services/upload_file';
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
 * search, made only when the block marks a name. Marked course images likewise
 * show the course's current preview image.
 */

/** File id → its public URL, one request per file per visit. */
const mediaUrls = new Map<string, Promise<string>>();
const resolveMediaUrl = (fileId: string): Promise<string> => {
    let url = mediaUrls.get(fileId);
    if (!url) {
        url = getPublicUrlWithoutLogin(fileId)
            .then((u) => (typeof u === 'string' && /^https?:\/\//.test(u.trim()) ? u.trim() : ''))
            .catch(() => {
                mediaUrls.delete(fileId);
                return '';
            });
        mediaUrls.set(fileId, url);
    }
    return url;
};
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
    const wantsImages = !!instituteId && hasCourseImageHooks(html);
    const courseRows = useQuery({
        queryKey: catalogueCourseRowsKey(instituteId),
        queryFn: () => fetchCatalogueCourseRows<CourseNameRow>(instituteId!),
        enabled: wantsNames || wantsImages,
        staleTime: 5 * 60_000,
        retry: 1,
    });
    const names = useMemo(
        () => (wantsNames && courseRows.data ? courseNameMap(courseRows.data) : null),
        [wantsNames, courseRows.data]
    );
    const images = useMemo(
        () => (wantsImages && courseRows.data ? courseImageMap(courseRows.data) : null),
        [wantsImages, courseRows.data]
    );
    // Read by the search at search time, so names that load later still count.
    const namesRef = useRef(names);
    namesRef.current = names;
    const imagesRef = useRef(images);
    imagesRef.current = images;

    useEffect(() => {
        const host = hostRef.current;
        if (!host) return;
        renderHtmlSection(host, html || '', css || '');
        return mountCardSearch(host, sitePages || [], (card) => {
            applyLiveCourseNames(card, namesRef.current);
            if (host.shadowRoot)
                applyLiveCourseImages(card, imagesRef.current, resolveMediaUrl, host.shadowRoot);
        });
    }, [html, css, sitePages]);

    useEffect(() => {
        const root = hostRef.current?.shadowRoot;
        if (root && names) applyLiveCourseNames(root, names);
        if (root && images) applyLiveCourseImages(root, images, resolveMediaUrl);
    }, [names, images, html, css, sitePages]);

    return <div ref={hostRef} className="catalogue-html-section" />;
};

export default HtmlBlockSection;
