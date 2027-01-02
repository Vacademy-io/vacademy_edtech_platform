import { createContext, useContext, useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { RouteMatcher } from "../../-services/route-matcher";
import { useNavigate } from '@tanstack/react-router';
import {
    collectVideoMounts,
    renderHtmlPage,
    type HtmlAction,
    type HtmlVideoMount,
} from '../../-utils/catalogue-html';
import { addRouteLinkHrefs } from '../../-utils/html-route-links';
import { runHtmlPageEffects, type HtmlPageEffect } from '../../-utils/html-page-effects';
import { PLAIN_VIDEO_PLAYER_CSS, PlainVideoPlayer } from './PlainVideoPlayer';
import { getPublicUrlWithoutLogin } from '@/services/upload_file';
import {
    applyCourseTokens,
    buildCourseTokens,
    courseTokenMediaKeys,
    type CourseTokenSource,
} from '../../-utils/course-html-tokens';
import { instructorPhotoIds, usesInstructorsToken } from '../../-utils/course-template-content';
import { embedUrlOf, previewVideoOf } from '../../$courseId/-utils/course-page-content';

/** Fired for data-vacademy="enrol" on a course page; CourseDetailsPage opens its enrolment flow. */
export const OPEN_COURSE_ENROLLMENT_EVENT = 'openCourseEnrollment';

/**
 * True where the page is shown to a learner who is already enrolled (the course
 * template shown inside the enrolled course page): its data-vacademy="enrol"
 * buttons would offer to buy what they own, so they are hidden.
 */
export const HideEnrolButtonsContext = createContext(false);

/**
 * A whole page pasted from elsewhere — ChatGPT/Claude, an agency, an old site.
 *
 * Rendered through renderHtmlPage: page-level size caps, SVG allowed, the site
 * stylesheet injected ahead of the page's own, and the action hooks bound.
 * Still a shadow root and still no scripts, so the page stays indexable and
 * keeps the site's header and footer — the reason this is not an iframe.
 *
 * The hooks are what make a pasted page part of the site rather than a
 * screenshot of one: a plain <a href> would escape the router, and `#anchor`
 * cannot work at all because fragment navigation does not see into a shadow
 * root. bindHtmlActions turns both into real navigation, and gives pasted
 * markup a way to reach lead capture and enrolment.
 *
 * Video: `<video>` is stripped by the sanitizer, so a page marks a spot with
 * `<div data-vacademy="video" data-src="…" data-poster="…" data-aspect="9:16">`
 * and the site's own play/pause-only player is portalled into it — the same
 * PlainVideoPlayer the typed videoEmbed block uses, so an HTML page never
 * exposes the browser's download menu either. Its stylesheet is injected
 * with the site CSS because utility classes do not reach into a shadow root.
 *
 * Course pages: when rendered inside CourseDetailsPage (courseData present),
 * `{{course.title}}`, `{{course.price}}`, `{{course.image}}` … are filled in
 * first, so ONE designed html `details` page serves every course. Image tokens
 * are media ids and go through media-service like the typed hero's do.
 * `{{course.video_html}}` leaves a placeholder for the course's preview video;
 * a course without a playable one renders neither it nor its
 * `{{#course.video_html}}` section.
 */
type CourseVideoSource = { kind: 'file' | 'embed'; src: string };
type CourseVideoMount = CourseVideoSource & { el: HTMLElement };

const usesVideoToken = (html: string): boolean => /\{\{\s*course\.video_html\s*\}\}/.test(html);

export const HtmlPageSection = ({
    html,
    css,
    siteCss,
    tagName,
    courseData,
    effects,
}: {
    html?: string;
    css?: string;
    siteCss?: string;
    tagName: string;
    courseData?: CourseTokenSource | null;
    /** Motion effects the page opted into, from the fixed list in html-page-effects.ts. Empty = none. */
    effects?: HtmlPageEffect[];
}) => {
    const hostRef = useRef<HTMLDivElement>(null);
    const hideEnrol = useContext(HideEnrolButtonsContext);
    const navigate = useNavigate();
    // Read through a ref so the render effect depends on the page CONTENT only:
    // it now sets state (video mounts), and an unstable `navigate` identity in
    // the dependency list would re-render the page — and re-set state — on every
    // commit, i.e. an infinite loop.
    const navigateRef = useRef(navigate);
    navigateRef.current = navigate;
    // A stable string, so a new array with the same names does not re-render the page.
    const effectsKey = (effects ?? []).join(',');
    const [videoMounts, setVideoMounts] = useState<HtmlVideoMount[]>([]);
    const [courseVideo, setCourseVideo] = useState<CourseVideoMount | null>(null);
    // Course tokens are filled from a snapshot; the effect keys on the course id
    // + html so a course switch re-renders without depending on object identity.
    const courseRef = useRef(courseData);
    courseRef.current = courseData;
    const courseId = courseData?.courseId || '';
    // Only a page that lists instructors re-fills when the list changes (the
    // "Show All Teachers" setting can land after the course); every other page
    // keeps '' here and so renders exactly as before.
    const instructorsKey = usesInstructorsToken(html || '')
        ? (courseData?.instructors ?? []).map((i) => `${i.name}:${i.profilePicId ?? ''}`).join('|')
        : '';

    // Only a page that tests {{#course.has_free_lessons}} re-fills when they load (they arrive after the course).
    const freeLessonsKey = (html || '').includes('has_free_lessons') ? String(!!courseData?.hasFreeLessons) : '';

    // Only a page with a video spot re-fills when the course's video changes.
    const videoKey = usesVideoToken(html || '') ? courseData?.courseMediaRaw || '' : '';

    useEffect(() => {
        const host = hostRef.current;
        if (!host) return;
        let cancelled = false;
        let teardown: (() => void) | undefined;
        let effectsOff: (() => void) | undefined;
        const onAction = (action: HtmlAction) => {
            switch (action.kind) {
                case 'route': {
                    // Routes are page slugs within THIS site; '' is the home
                    // page. Going through the router keeps it a client-side
                    // navigation and keeps the tag scope. A query string is
                    // allowed ("<courseId>?enrollInviteId=…") — course pages read
                    // their pricing/enrolment context from search params.
                    const [path, query] = action.route.split('?');
                    const search = query ? Object.fromEntries(new URLSearchParams(query)) : undefined;
                    navigateRef.current({
                        to: RouteMatcher.pagePath(tagName, path),
                        ...(search ? { search } : {}),
                    } as never);
                    break;
                }
                case 'lead-form':
                    window.dispatchEvent(
                        new CustomEvent('openAudienceForm', {
                            detail: { audienceId: action.audienceId },
                        })
                    );
                    break;
                case 'enrol': {
                    // On the course's own page open the enrolment flow; anywhere
                    // else go to that course's page (/{tag}/{courseId}).
                    const current = courseRef.current?.courseId;
                    if (current && (!action.courseId || action.courseId === current)) {
                        window.dispatchEvent(new CustomEvent(OPEN_COURSE_ENROLLMENT_EVENT, { detail: { courseId: current } }));
                    } else if (action.courseId) {
                        navigateRef.current({ to: RouteMatcher.pagePath(tagName, action.courseId) });
                    }
                    break;
                }
                case 'link':
                    window.open(action.href, '_blank', 'noopener,noreferrer');
                    break;
                default:
                    break; // 'scroll' is handled inside the shadow root
            }
        };
        const render = (markup: string, videoSrc?: CourseVideoSource | null) => {
            if (cancelled) return;
            // Returns a teardown that removes the delegated listener — without it,
            // every re-render would stack another one on the same root.
            teardown = renderHtmlPage(host, markup, css || '', {
                siteCss: `${PLAIN_VIDEO_PLAYER_CSS}\n${siteCss || ''}`,
                onAction,
            });
            // The page's own motion effects (if it opted in), bound to what was just rendered.
            effectsOff?.();
            effectsOff = effectsKey ? runHtmlPageEffects(host, effectsKey.split(',') as HtmlPageEffect[]) : undefined;
            if (hideEnrol && host.shadowRoot) {
                const hide = document.createElement('style');
                hide.textContent = '[data-vacademy="enrol"]{display:none !important}';
                host.shadowRoot.appendChild(hide);
            }
            // Route links get the address their click goes to, so crawlers can follow them.
            if (host.shadowRoot) {
                addRouteLinkHrefs(host.shadowRoot, (route) => RouteMatcher.pagePath(tagName, route));
            }
            // Placeholders keep whatever the author put inside (a poster <img> is
            // the editor preview); the real player replaces it here.
            const mounts = host.shadowRoot ? collectVideoMounts(host.shadowRoot) : [];
            mounts.forEach((m) => m.el.replaceChildren());
            setVideoMounts(mounts);
            const spot = host.shadowRoot?.querySelector<HTMLElement>('[data-vacademy="course-video"]');
            if (spot && videoSrc) {
                spot.replaceChildren();
                setCourseVideo({ ...videoSrc, el: spot });
            } else {
                setCourseVideo(null);
            }
        };
        const course = courseRef.current;
        const source = html || '';
        if (!course) {
            render(source);
        } else {
            const rawTokens = buildCourseTokens(course);
            const mediaKeys = courseTokenMediaKeys(source).filter((k) => rawTokens[k]);
            const photoIds = instructorPhotoIds(source, course.instructors);
            const video = usesVideoToken(source) ? previewVideoOf(course.courseMediaRaw) : null;
            const embed = video ? embedUrlOf(video, false) : null;
            const readyVideo: CourseVideoSource | null = embed
                ? { kind: 'embed', src: embed }
                : video?.kind === 'url'
                  ? { kind: 'file', src: video.url }
                  : null;
            const videoFileId = video?.kind === 'file' ? video.id : '';
            if (mediaKeys.length === 0 && photoIds.length === 0 && !videoFileId) {
                render(applyCourseTokens(source, rawTokens), readyVideo);
            } else {
                // Media ids → public URLs (direct URLs pass through unchanged).
                const resolve = (id: string) => getPublicUrlWithoutLogin(id).catch(() => '');
                Promise.all([
                    Promise.all(mediaKeys.map((k) => resolve(rawTokens[k]))),
                    Promise.all(photoIds.map(resolve)),
                    videoFileId ? resolve(videoFileId) : Promise.resolve(''),
                ]).then(([urls, photoUrls, videoUrl]) => {
                    const photos = Object.fromEntries(photoIds.map((id, i) => [id, photoUrls[i] || '']));
                    const tokens = buildCourseTokens(course, photos);
                    courseTokenMediaKeys(source).forEach((k) => {
                        const at = mediaKeys.indexOf(k);
                        tokens[k] = at >= 0 ? urls[at] || '' : '';
                    });
                    const videoSrc: CourseVideoSource | null = videoUrl
                        ? { kind: 'file', src: videoUrl }
                        : readyVideo;
                    // An uploaded video whose address cannot be fetched hides the section.
                    if (!videoSrc) tokens.video_html = '';
                    render(applyCourseTokens(source, tokens), videoSrc);
                });
            }
        }
        return () => {
            cancelled = true;
            effectsOff?.();
            teardown?.();
            setVideoMounts([]);
            setCourseVideo(null);
        };
    }, [html, css, siteCss, tagName, courseId, instructorsKey, videoKey, freeLessonsKey, hideEnrol, effectsKey]);

    return (
        <>
            <div ref={hostRef} className="catalogue-html-section" />
            {videoMounts.map((m, i) =>
                createPortal(
                    <PlainVideoPlayer src={m.src} poster={m.poster} title={m.title} paddingBottom={m.paddingBottom} />,
                    m.el,
                    `${i}-${m.src}`,
                ),
            )}
            {courseVideo &&
                createPortal(
                    courseVideo.kind === 'file' ? (
                        <PlainVideoPlayer src={courseVideo.src} title={courseData?.title} paddingBottom="56.25%" />
                    ) : (
                        <div className="course-video-embed">
                            <iframe
                                src={courseVideo.src}
                                title={courseData?.title}
                                loading="lazy"
                                allow="encrypted-media; picture-in-picture; fullscreen"
                                allowFullScreen
                            />
                        </div>
                    ),
                    courseVideo.el,
                    courseVideo.src,
                )}
        </>
    );
};

export default HtmlPageSection;
