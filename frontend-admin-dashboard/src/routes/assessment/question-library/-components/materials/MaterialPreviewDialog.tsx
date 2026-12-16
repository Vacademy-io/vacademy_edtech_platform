import { useTranslation } from 'react-i18next';
import { ArrowSquareOut } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import type { LibraryMaterial } from '../../-services/content-library-services';

const youTubeId = (url: string) =>
    /(?:youtu\.be\/|[?&]v=|\/embed\/|\/shorts\/)([\w-]{11})/.exec(url)?.[1] ?? null;

/** Plays an item from its own site, so looking at it never copies anything. */
export const MaterialPreviewDialog = ({
    material,
    onClose,
}: {
    material: LibraryMaterial | null;
    onClose: () => void;
}) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const videoId = material?.delivery === 'YOUTUBE' ? youTubeId(material.content_url) : null;
    return (
        <MyDialog
            heading={material?.title ?? ''}
            open={!!material}
            onOpenChange={(value) => !value && onClose()}
            dialogWidth="max-w-3xl"
        >
            {material && (
                <div className="flex flex-col gap-3">
                    {videoId ? (
                        <iframe
                            title={material.title}
                            src={`https://www.youtube-nocookie.com/embed/${videoId}`}
                            className="aspect-video w-full rounded-md"
                            allowFullScreen
                        />
                    ) : material.kind === 'VIDEO' && material.delivery === 'FILE' ? (
                        <video
                            controls
                            preload="metadata"
                            src={material.content_url}
                            className="aspect-video w-full rounded-md bg-black"
                        />
                    ) : (
                        <p className="text-body text-neutral-600">
                            {t('materials.preview.noPlay')}
                        </p>
                    )}
                    <p className="text-caption text-neutral-500">
                        {material.credit}, {material.licence}
                    </p>
                    <div className="flex flex-wrap gap-4 text-body">
                        <a
                            href={material.content_url}
                            target="_blank"
                            rel="noreferrer noopener"
                            className="flex items-center gap-1 text-primary-500 hover:underline"
                        >
                            <ArrowSquareOut size={16} /> {t('materials.preview.open')}
                        </a>
                        {material.source_page_url && (
                            <a
                                href={material.source_page_url}
                                target="_blank"
                                rel="noreferrer noopener"
                                className="text-primary-500 hover:underline"
                            >
                                {t('materials.preview.source')}
                            </a>
                        )}
                    </div>
                </div>
            )}
        </MyDialog>
    );
};
