import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CursorClick, FilePdf, VideoCamera } from '@phosphor-icons/react';
import { Checkbox } from '@/components/ui/checkbox';
import type { LibraryMaterial } from '../../-services/content-library-services';

const ICONS = { VIDEO: VideoCamera, PDF: FilePdf, INTERACTIVE: CursorClick } as const;

/** One video, PDF or interactive page: its picture opens it, the rest ticks it. */
export const MaterialCard = ({
    material,
    checked,
    onToggle,
    onPreview,
    place,
}: {
    material: LibraryMaterial;
    checked: boolean;
    onToggle: () => void;
    onPreview: () => void;
    /** Search results only: the topic it sits in. */
    place?: string;
}) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const [broken, setBroken] = useState(false);
    const Icon = ICONS[material.kind];
    return (
        <article className="flex items-start gap-3 rounded-lg border border-neutral-200 bg-white p-3 shadow-sm">
            <button
                type="button"
                onClick={onPreview}
                aria-label={`${t('materials.list.preview')}: ${material.title}`}
                className="flex aspect-video w-24 shrink-0 items-center justify-center overflow-hidden rounded-md bg-primary-50 text-primary-500 hover:bg-primary-100"
            >
                {material.thumbnail_url && !broken ? (
                    <img
                        src={material.thumbnail_url}
                        alt=""
                        loading="lazy"
                        onError={() => setBroken(true)}
                        className="size-full object-contain"
                    />
                ) : (
                    <Icon size={24} />
                )}
            </button>
            <label className="flex min-w-0 flex-1 cursor-pointer items-start gap-2">
                <Checkbox
                    checked={checked}
                    onCheckedChange={onToggle}
                    aria-label={t('materials.list.select', { title: material.title })}
                    className="mt-0.5"
                />
                <span className="flex min-w-0 flex-1 flex-col gap-1">
                    <span className="line-clamp-2 break-words text-body text-neutral-700">
                        {material.title}
                    </span>
                    {place && (
                        <span className="line-clamp-2 text-caption text-neutral-600">{place}</span>
                    )}
                    <span className="truncate text-caption text-neutral-500">
                        {[material.language, material.credit].filter(Boolean).join(' · ')}
                    </span>
                </span>
            </label>
        </article>
    );
};
