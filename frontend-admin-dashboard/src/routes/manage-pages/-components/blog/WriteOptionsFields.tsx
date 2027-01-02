import { cn } from '@/lib/utils';
import type {
    ImageOptions,
    PostLength,
    WriteEstimate,
    WriteOptions,
} from '../../-services/blog-topics-api';

/**
 * The choices made before a post is written: its length and its images (a
 * cover, and up to two inside the article, from the institute's media library
 * or generated). Used by "Use this topic" (Find topics) and by the Blog engine,
 * so both offer exactly the same options.
 */

const LENGTHS: Array<{ key: PostLength | null; label: string }> = [
    { key: null, label: 'As the topic suggests' },
    { key: 'SHORT', label: 'Short (about 800 words)' },
    { key: 'STANDARD', label: 'Standard (about 1,500 words)' },
    { key: 'LONG', label: 'Long guide (2,500+ words)' },
];
const COVERS: Array<{ key: ImageOptions['cover']; label: string; hint: string }> = [
    { key: 'AI', label: 'AI image', hint: 'Made for this post, no text in it' },
    { key: 'LIBRARY', label: 'From your media library', hint: 'Only when a photo fits; free' },
    { key: 'NONE', label: 'No cover', hint: 'Add one yourself later' },
];
const SOURCES: Array<{ key: ImageOptions['source']; label: string }> = [
    { key: 'LIBRARY_FIRST', label: 'Your media library first, AI where nothing fits' },
    { key: 'AI', label: 'AI images only' },
    { key: 'LIBRARY', label: 'Your media library only (never generate)' },
];

const selectCls =
    'h-9 w-full rounded-md border border-neutral-200 bg-white px-2 text-sm disabled:opacity-60';

interface WriteOptionsFieldsProps {
    value: WriteOptions;
    onChange: (next: WriteOptions) => void;
    disabled?: boolean;
    /** id prefix, so two forms on one page keep unique ids. */
    idPrefix?: string;
}

export const WriteOptionsFields = ({
    value,
    onChange,
    disabled,
    idPrefix = 'write',
}: WriteOptionsFieldsProps) => {
    const setImages = (patch: Partial<ImageOptions>) =>
        onChange({ ...value, images: { ...value.images, ...patch } });
    return (
        <div className="space-y-4">
            <div className="space-y-1.5">
                <label
                    htmlFor={`${idPrefix}-length`}
                    className="text-body font-medium text-neutral-800"
                >
                    Length
                </label>
                <select
                    id={`${idPrefix}-length`}
                    className={selectCls}
                    value={value.length ?? ''}
                    disabled={disabled}
                    onChange={(e) =>
                        onChange({
                            ...value,
                            length: (e.target.value || null) as PostLength | null,
                        })
                    }
                >
                    {LENGTHS.map((l) => (
                        <option key={l.key ?? 'topic'} value={l.key ?? ''}>
                            {l.label}
                        </option>
                    ))}
                </select>
            </div>

            <div className="space-y-1.5">
                <span className="text-sm font-medium text-neutral-800">Cover image</span>
                <div
                    className="grid gap-2 sm:grid-cols-3"
                    role="radiogroup"
                    aria-label="Cover image"
                >
                    {COVERS.map((c) => (
                        <button
                            key={c.key}
                            type="button"
                            role="radio"
                            aria-checked={value.images.cover === c.key}
                            disabled={disabled}
                            onClick={() => setImages({ cover: c.key })}
                            className={cn(
                                'rounded-lg border p-2.5 text-left transition-colors disabled:opacity-60',
                                value.images.cover === c.key
                                    ? 'border-primary-400 bg-primary-50'
                                    : 'border-neutral-200 hover:bg-neutral-50'
                            )}
                        >
                            <span className="block text-sm font-medium text-neutral-800">
                                {c.label}
                            </span>
                            <span className="block text-xs text-neutral-500">{c.hint}</span>
                        </button>
                    ))}
                </div>
            </div>

            <div className="grid gap-3 sm:grid-cols-2">
                <div className="space-y-1.5">
                    <label
                        htmlFor={`${idPrefix}-inline`}
                        className="text-body font-medium text-neutral-800"
                    >
                        Images inside the article
                    </label>
                    <select
                        id={`${idPrefix}-inline`}
                        className={selectCls}
                        value={value.images.inline}
                        disabled={disabled}
                        onChange={(e) => setImages({ inline: Number(e.target.value) as 0 | 1 | 2 })}
                    >
                        <option value={0}>None</option>
                        <option value={1}>1 image</option>
                        <option value={2}>2 images</option>
                    </select>
                </div>
                {value.images.inline > 0 && (
                    <div className="space-y-1.5">
                        <label
                            htmlFor={`${idPrefix}-source`}
                            className="text-body font-medium text-neutral-800"
                        >
                            Where they come from
                        </label>
                        <select
                            id={`${idPrefix}-source`}
                            className={selectCls}
                            value={value.images.source}
                            disabled={disabled}
                            onChange={(e) =>
                                setImages({ source: e.target.value as ImageOptions['source'] })
                            }
                        >
                            {SOURCES.map((s) => (
                                <option key={s.key} value={s.key}>
                                    {s.label}
                                </option>
                            ))}
                        </select>
                    </div>
                )}
            </div>
        </div>
    );
};

/** "About 18 AI credits: 8 for the text + up to 2 images × 5." */
export const EstimateLine = ({
    estimate,
    loading,
}: {
    estimate?: WriteEstimate | null;
    loading?: boolean;
}) => {
    if (loading && !estimate)
        return <p className="text-sm text-neutral-500">Working out the cost…</p>;
    if (!estimate) return null;
    const low = estimate.balance != null && estimate.balance < estimate.total_credits;
    return (
        <div
            className={cn(
                'rounded-lg p-3 text-sm',
                low ? 'bg-rose-50 text-rose-800' : 'bg-neutral-50 text-neutral-700'
            )}
        >
            <p>
                <span className="font-semibold">About {estimate.total_credits} AI credits</span>:{' '}
                {estimate.text_credits} for the text
                {estimate.max_generated_images > 0 &&
                    ` + up to ${estimate.max_generated_images} AI image${estimate.max_generated_images > 1 ? 's' : ''} × ${estimate.credits_per_image}`}
                .
            </p>
            {estimate.balance != null && (
                <p className="mt-0.5 text-xs">
                    {low
                        ? `You have ${estimate.balance} credits. Add credits or choose fewer AI images.`
                        : `You have ${estimate.balance} credits.`}
                    {estimate.max_generated_images > 0 && ' Images from your library are free.'}
                </p>
            )}
        </div>
    );
};
