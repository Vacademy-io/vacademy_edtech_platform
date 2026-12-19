import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { GET_VIDEO_URLS } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { AIContentPlayer } from '@/components/ai-video-player/AIContentPlayer';
import type { AiVideoEmbedData } from '@/components/common/class-board/board-scene';
import { useBoardRuntime } from '../board-context';
import { EmbedFailed, EmbedLoading } from './embed-states';

/**
 * An AI-made video (or AI slides / storybook) on the board, in the app's own
 * player for them. The player has its own buttons: "Use it" on the strip lets
 * the teacher tap them. Nothing about its position is saved.
 */
export function AiVideoEmbed({ id, data }: { id: string; data: AiVideoEmbedData }) {
    const { t } = useTranslation('classBoard');
    const runtime = useBoardRuntime();
    const videoId = data.source.video_id;
    const [urls, setUrls] = useState<{ timeline: string; audio?: string } | null>(null);
    const [failed, setFailed] = useState(false);

    useEffect(() => {
        let cancelled = false;
        setUrls(null);
        setFailed(false);
        authenticatedAxiosInstance.get(GET_VIDEO_URLS(videoId)).then(
            (response) => {
                if (cancelled) return;
                const body = response.data as { html_url?: string; audio_url?: string | null };
                if (body?.html_url) {
                    setUrls({ timeline: body.html_url, audio: body.audio_url || undefined });
                } else {
                    // Still being made, or it has no player file.
                    setFailed(true);
                }
            },
            () => {
                if (!cancelled) setFailed(true);
            }
        );
        return () => {
            cancelled = true;
        };
    }, [videoId]);

    useEffect(() => {
        if (!urls) return undefined;
        runtime.setControls(id, { step: () => undefined });
        runtime.publish(
            id,
            {
                kind: 'ai_video',
                ready: true,
                failed: false,
                current: 0,
                total: 0,
                atStart: true,
                atEnd: true,
                playing: false,
                time: 0,
                duration: 0,
            },
            data,
            false
        );
        return () => runtime.setControls(id, null);
        // The reference only changes with the video id (the item is re-keyed then).
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [id, runtime, urls]);

    if (failed) return <EmbedFailed message={t('embed.aiVideoFailed')} title={data.title} />;
    if (!urls) return <EmbedLoading />;
    return (
        <div className="size-full overflow-auto bg-neutral-900">
            <AIContentPlayer timelineUrl={urls.timeline} audioUrl={urls.audio} className="w-full" />
        </div>
    );
}
