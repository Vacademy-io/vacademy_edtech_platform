import { cn } from '@/lib/utils';

const TITLE = /^(dr|prof|mr|mrs|ms|miss|shri|smt|er|ca|adv)\.?$/i;

/** "Dr. Meera Deshpande (Mathematics)" is MD, not D(. */
export const initialsOf = (name: string | null | undefined): string => {
    const words = (name ?? '')
        .replace(/\([^)]*\)/g, ' ')
        .split(/[\s._@-]+/)
        .filter((word) => /[\p{L}\p{N}]/u.test(word) && !TITLE.test(word));
    const letter = (word: string | undefined) => word?.match(/[\p{L}\p{N}]/u)?.[0] ?? '';
    if (words.length === 0) return '?';
    return (
        letter(words[0]) + (words.length > 1 ? letter(words[words.length - 1]) : '')
    ).toUpperCase();
};

/**
 * A person without a photo. Always grey: a colour per person says nothing and makes every list
 * look like a bag of sweets. Colour is for status and for what to press.
 */
export const INITIALS_LOOK = 'bg-neutral-100 text-neutral-700';

export function Initials({
    name,
    className,
}: {
    name: string | null | undefined;
    /** The size, `size-9` when left out. */
    className?: string;
}) {
    return (
        <span
            aria-hidden
            className={cn(
                'flex size-9 shrink-0 select-none items-center justify-center rounded-full text-caption font-semibold',
                INITIALS_LOOK,
                className
            )}
        >
            {initialsOf(name)}
        </span>
    );
}
