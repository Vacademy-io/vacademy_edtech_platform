import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ArrowSquareOut, PlayCircle } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { getTrainingTerminology } from '@/components/assist-dock/training/terminology';
import { cn } from '@/lib/utils';
import { safeLink } from '@/services/webinars';
import type { AssistantVideo } from './types';

/** Plain video files play over the chat; any other link (a hosted recording page) opens in a new tab. */
const VIDEO_FILE = /\.(mp4|webm|m4v|mov)(\?|#|$)/i;

const FOCUS_RING =
    'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300 focus-visible:ring-offset-1';

/**
 * Training videos and webinar recordings on an answer's topic, as cards under the answer. A card
 * plays its video in a dialog over the chat, so the conversation stays where it was. Training
 * titles read in the institute's own words (Naming Settings), as in the Training popup.
 */
export function RelatedVideos({ videos }: { videos: AssistantVideo[] }) {
    const { t } = useTranslation('dashboardIndex');
    const [playing, setPlaying] = useState<AssistantVideo | null>(null);
    if (!videos.length) return null;

    const { rename } = getTrainingTerminology();
    const titleOf = (video: AssistantVideo) =>
        video.kind === 'training' ? rename(video.title) : video.title;

    const open = (video: AssistantVideo) => {
        const href = safeLink(video.url);
        if (!href) return;
        if (VIDEO_FILE.test(href)) setPlaying(video);
        else window.open(href, '_blank', 'noopener,noreferrer');
    };

    return (
        <>
            <div
                role="group"
                aria-label={t('assistant.panel.videos.label')}
                className="flex flex-col gap-1.5"
            >
                <span className="px-1 text-2xs font-medium text-neutral-500">
                    {t('assistant.panel.videos.label')}
                </span>
                {videos.map((video) => {
                    const inApp = VIDEO_FILE.test(video.url);
                    const where =
                        video.kind === 'webinar'
                            ? t('assistant.panel.videos.webinarRecording')
                            : rename(video.section ?? '');
                    return (
                        <button
                            key={`${video.kind}:${video.id}`}
                            type="button"
                            onClick={() => open(video)}
                            title={inApp ? undefined : t('assistant.panel.videos.opensInNewTab')}
                            className={cn(
                                'flex w-full items-center gap-2 rounded-lg border border-neutral-200 bg-white p-2 text-start transition-colors hover:border-primary-300 hover:bg-primary-50 motion-reduce:transition-none',
                                FOCUS_RING
                            )}
                        >
                            <span
                                className="flex size-8 shrink-0 items-center justify-center rounded-md bg-primary-50 text-primary-500"
                                aria-hidden="true"
                            >
                                <PlayCircle size={18} weight="fill" />
                            </span>
                            <span className="flex min-w-0 flex-1 flex-col">
                                <span className="line-clamp-2 break-words text-caption font-medium text-neutral-800">
                                    {titleOf(video)}
                                </span>
                                {where && (
                                    <span className="truncate text-2xs text-neutral-500">
                                        {where}
                                    </span>
                                )}
                            </span>
                            <span className="flex shrink-0 items-center gap-1 text-2xs font-medium text-primary-500">
                                {t('assistant.panel.videos.watch')}
                                {!inApp && (
                                    <ArrowSquareOut
                                        size={12}
                                        className="rtl:-scale-x-100"
                                        aria-hidden="true"
                                    />
                                )}
                            </span>
                        </button>
                    );
                })}
            </div>

            <MyDialog
                heading={playing ? titleOf(playing) : t('assistant.panel.videos.label')}
                open={!!playing}
                onOpenChange={(value) => !value && setPlaying(null)}
                dialogWidth="max-w-4xl"
            >
                {playing ? (
                    <video
                        key={`${playing.kind}:${playing.id}`}
                        src={safeLink(playing.url) ?? undefined}
                        controls
                        autoPlay
                        playsInline
                        className="aspect-video w-full rounded-md bg-neutral-900"
                    />
                ) : null}
            </MyDialog>
        </>
    );
}
