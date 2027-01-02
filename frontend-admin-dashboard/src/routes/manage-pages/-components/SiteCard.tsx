import { useMemo, useState } from 'react';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { ArrowSquareOut, DotsThreeVertical, Trash } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { StatusPill } from '@/components/design-system/status-chips';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { UtmLinkMenuItem } from '@/components/common/utm/utm-link-menu-item';
import { codeToWords, formatDate } from '@/lib/formatters';
import { siteFace, type SiteFace } from '../-utils/site-face';

/** The top of the site in small: its own picture, or its headline on its own colour. */
function SitePicture({ face, name }: { face: SiteFace; name: string }) {
    const [broken, setBroken] = useState(false);
    const showImage = face.image && !broken;
    return (
        <div className="relative aspect-video overflow-hidden rounded-t-xl border-b border-neutral-200 bg-neutral-50">
            {showImage ? (
                <img
                    src={face.image}
                    alt=""
                    loading="lazy"
                    onError={() => setBroken(true)}
                    className="size-full object-cover object-top"
                />
            ) : (
                <div className="flex size-full flex-col justify-between p-4">
                    {/* design-lint-ignore: the site's own colour */}
                    <span
                        aria-hidden
                        className="absolute inset-0 opacity-15"
                        style={{ backgroundColor: face.color }}
                    />
                    {face.logo ? (
                        <img
                            src={face.logo}
                            alt=""
                            loading="lazy"
                            className="relative h-6 w-fit max-w-full object-contain"
                        />
                    ) : (
                        <span
                            aria-hidden
                            className="relative h-6 w-1.5 -skew-x-12 rounded-full"
                            style={{
                                backgroundColor:
                                    face.color /* design-lint-ignore: the site's own colour */,
                            }}
                        />
                    )}
                    <p className="relative line-clamp-2 text-balance text-title text-neutral-900">
                        {face.headline ?? name}
                    </p>
                </div>
            )}
        </div>
    );
}

interface SiteCardProps {
    name: string;
    status: string;
    lastModified?: string;
    catalogueJson?: string;
    url: string;
    canDelete: boolean;
    deleting: boolean;
    onDelete: () => void;
    onUtmLink: () => void;
}

export function SiteCard({
    name,
    status,
    lastModified,
    catalogueJson,
    url,
    canDelete,
    deleting,
    onDelete,
    onUtmLink,
}: SiteCardProps) {
    const { t } = useTranslation('managePagesSiteList');
    const face = useMemo(() => siteFace(catalogueJson), [catalogueJson]);
    const facts = [
        face.pages > 0 && t('pages', { count: face.pages }),
        lastModified ? t('edited', { date: formatDate(lastModified) }) : t('neverEdited'),
    ].filter(Boolean);

    return (
        <div className="flex min-w-0 flex-col rounded-xl border border-neutral-200 bg-card">
            <SitePicture face={face} name={name} />
            <div className="flex flex-1 flex-col gap-4 p-4">
                <div className="min-w-0">
                    <div className="flex items-start justify-between gap-3">
                        <h2 className="min-w-0 truncate text-title text-neutral-900">{name}</h2>
                        <StatusPill
                            tone={status === 'ACTIVE' ? 'success' : 'neutral'}
                            className="mt-0.5 shrink-0"
                        >
                            {status === 'ACTIVE'
                                ? t('live')
                                : status === 'DRAFT'
                                  ? t('draft')
                                  : codeToWords(status)}
                        </StatusPill>
                    </div>
                    <p className="truncate text-caption text-neutral-600">
                        {url.replace(/^https?:\/\//, '')}
                    </p>
                    <p className="mt-1 text-caption text-neutral-600">{facts.join(' · ')}</p>
                </div>
                <div className="mt-auto flex items-center gap-2">
                    <MyButton asChild buttonType="secondary" scale="medium">
                        <Link to="/manage-pages/editor/$tagName" params={{ tagName: name }}>
                            {t('edit')}
                        </Link>
                    </MyButton>
                    <MyButton asChild buttonType="secondary" scale="medium">
                        <a href={url} target="_blank" rel="noopener noreferrer">
                            {t('view')}
                            <ArrowSquareOut size={16} />
                        </a>
                    </MyButton>
                    <DropdownMenu>
                        <DropdownMenuTrigger asChild>
                            <MyButton
                                buttonType="secondary"
                                scale="medium"
                                layoutVariant="icon"
                                className="ms-auto"
                                aria-label={t('more')}
                                disable={deleting}
                            >
                                <DotsThreeVertical size={18} />
                            </MyButton>
                        </DropdownMenuTrigger>
                        <DropdownMenuContent align="end">
                            <UtmLinkMenuItem onSelect={onUtmLink} />
                            <DropdownMenuItem
                                disabled={!canDelete}
                                onClick={onDelete}
                                className="cursor-pointer text-danger-600 focus:text-danger-700"
                            >
                                <Trash className="size-4" />
                                {t('delete')}
                            </DropdownMenuItem>
                        </DropdownMenuContent>
                    </DropdownMenu>
                </div>
            </div>
        </div>
    );
}
